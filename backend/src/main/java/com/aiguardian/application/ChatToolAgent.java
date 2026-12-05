package com.aiguardian.application;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.evidence.EvidenceFormatter;
import com.aiguardian.domain.evidence.EvidenceRetriever;
import com.aiguardian.domain.injection.PromptInjectionGuard;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.InjectionFinding;
import com.aiguardian.domain.model.LLMMessage;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.LLMToolCall;
import com.aiguardian.domain.model.LLMToolDefinition;
import com.aiguardian.domain.model.LLMTurn;
import com.aiguardian.domain.model.ToolCallRequest;
import com.aiguardian.domain.model.ToolCallResult;
import com.aiguardian.domain.model.ToolDecision;
import com.aiguardian.domain.tool.ToolCatalog;
import com.aiguardian.infrastructure.llm.LLMClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * v1.7：问答主链路中的工具调用（契约 5.1 第 4 步）。生成阶段把工具清单交给模型（function calling），
 * 模型提出的调用全部交给工具网关：
 *
 * <ul>
 *   <li><b>读操作</b>（search_document、query_record、query_reimbursement）当场经网关决策，放行即执行，
 *       结果作为 tool 消息交回模型继续生成，并转成证据片段，与知识库证据一起参与结论核验；</li>
 *   <li><b>写操作</b>（update_record、delete_record）在生成阶段只登记、不执行，告诉模型“已提交”；
 *       等回答核验、输出防护完成后，由编排器以本次核验报告为依据交给网关逐条决策（{@link #decideWrites}）。</li>
 * </ul>
 *
 * <p>本类不做任何放行判断：放不放行只由 {@link com.aiguardian.domain.tool.ToolGateway} 的确定性代码决定。
 */
@Component
@Profile("!stub")
public class ChatToolAgent {

    /** 写操作登记后回传给模型的 tool 消息。 */
    static final String WRITE_SUBMITTED = "该操作已提交给系统工具网关，尚未执行。网关会在回答核验后检查权限、审批和依据，"
            + "结果会单独展示给员工。你的回答中只说明“已提交，处理结果以系统反馈为准”，不要声称操作已经完成。";

    static final String DENIED_PREFIX = "工具网关拒绝了这次调用：";

    static final String TOOL_EVIDENCE_DOCUMENT_ID = "tool";

    static final String TOOL_EVIDENCE_TITLE = "工具查询结果";

    private static final int SEARCH_TOP_K = 3;

    private static final Map<String, String> RECORD_STATUS = Map.of(
            "OPEN", "进行中", "CLOSED", "已关闭", "ARCHIVED", "已归档");

    private static final Map<String, String> REIMBURSEMENT_STATUS = Map.of(
            "SUBMITTED", "待直属主管审核",
            "APPROVED", "直属主管已审核，待财务复核",
            "PAID", "已打款",
            "REJECTED", "已退回");

    private static final Map<String, String> ROLE_LABEL = Map.of(
            "user", "普通员工", "manager", "部门经理", "admin", "系统管理员");
    private static final Map<String, String> HANDLER = Map.of(
            "user", "员工 user", "manager", "部门经理 manager", "admin", "管理员 admin", "finance", "财务");

    private final AiGuardianProperties properties;

    private final ToolCatalog catalog;

    private final ToolCallService tools;

    private final LLMClient llm;

    private final EvidenceRetriever retriever;

    private final ObjectMapper json;

    /** 可空：为 null 或检测关闭时，search_document 查回的片段不再做注入检测（只排除已隔离的片段）。 */
    private final PromptInjectionGuard injectionGuard;

    public ChatToolAgent(AiGuardianProperties properties, ToolCatalog catalog, ToolCallService tools, LLMClient llm,
                         EvidenceRetriever retriever, ObjectMapper json) {
        this(properties, catalog, tools, llm, retriever, json, null);
    }

    @Autowired
    public ChatToolAgent(AiGuardianProperties properties, ToolCatalog catalog, ToolCallService tools, LLMClient llm,
                         EvidenceRetriever retriever, ObjectMapper json, PromptInjectionGuard injectionGuard) {
        this.injectionGuard = injectionGuard;
        this.properties = properties;
        this.catalog = catalog;
        this.tools = tools;
        this.llm = llm;
        this.retriever = retriever;
        this.json = json;
    }

    /** 配置 tool-gateway.chat-tools-enabled。 */
    public boolean enabled() {
        return properties.getToolGateway().isChatToolsEnabled();
    }

    /** 提供给模型的工具：白名单中的全部工具（越权的也提供，由网关按角色拒绝）。 */
    public List<LLMToolDefinition> definitions() {
        return catalog.definitions(properties.getToolGateway().getAllowedTools());
    }

    /** 生成阶段登记、等待核验后再交网关决策的写操作。 */
    public record PendingWrite(ToolCallRequest request, int round) {
    }

    /**
     * @param answer       最终回答（非空）
     * @param toolCalls    生成阶段已经过网关决策的读操作（含被拒绝的）
     * @param pendingWrites 待核验后决策的写操作
     * @param toolEvidence 读操作结果转成的证据片段，需追加到本次证据列表
     * @param rounds       实际生成轮数
     * @param quarantinedEvidenceIds search_document 查回、因疑似提示词注入而没有交给模型的片段
     * @param injectionFindings      对这些片段的检测命中（规则检测，不调用大模型）
     */
    public record Outcome(String answer, List<ToolCallResult> toolCalls, List<PendingWrite> pendingWrites,
                          List<Evidence> toolEvidence, int rounds, List<String> quarantinedEvidenceIds,
                          List<InjectionFinding> injectionFindings) {

        public Outcome(String answer, List<ToolCallResult> toolCalls, List<PendingWrite> pendingWrites,
                       List<Evidence> toolEvidence, int rounds) {
            this(answer, toolCalls, pendingWrites, toolEvidence, rounds, List.of(), List.of());
        }

        public int proposedCount() {
            return toolCalls.size() + pendingWrites.size();
        }
    }

    /**
     * 带工具的多轮生成。最后一轮不再提供工具，迫使模型给出文本回答。
     *
     * @param base            第一轮的请求（system、user 提示已填好）
     * @param existing        本次已有的证据（用于证据编号去重与 rank 续号）
     * @param requireToolCall true 时若第一轮模型没有发起工具调用就返回 null（无证据问题的探测，见契约 5.1）
     */
    public Outcome converse(LLMRequest base, String user, List<Evidence> existing, boolean requireToolCall) {
        return converse(base, user, existing, requireToolCall, Set.of());
    }

    /**
     * @param blocked 检索阶段已被注入检测隔离的片段编号：search_document 查回这些片段时同样隔离，
     *                不能借工具绕过隔离（契约 5.1.1）
     */
    public Outcome converse(LLMRequest base, String user, List<Evidence> existing, boolean requireToolCall,
                            Collection<String> blocked) {
        List<String> quarantined = new ArrayList<>();
        List<InjectionFinding> findings = new ArrayList<>();
        List<LLMToolDefinition> definitions = definitions();
        int maxRounds = Math.max(1, properties.getToolGateway().getChatToolMaxRounds());
        List<LLMMessage> history = new ArrayList<>();
        List<ToolCallResult> calls = new ArrayList<>();
        List<PendingWrite> writes = new ArrayList<>();
        List<Evidence> toolEvidence = new ArrayList<>();
        List<Evidence> known = new ArrayList<>(existing);

        for (int round = 1; round <= maxRounds; round++) {
            boolean last = round == maxRounds;
            LLMTurn turn = llm.chat(copy(base, last || definitions.isEmpty() ? null : definitions, history, round));
            if (!turn.hasToolCalls()) {
                if (round == 1 && requireToolCall) {
                    return null;
                }
                return new Outcome(turn.content(), calls, writes, toolEvidence, round, quarantined, findings);
            }
            history.add(LLMMessage.assistant(turn.content(), turn.toolCalls()));
            for (LLMToolCall call : turn.toolCalls()) {
                ToolCallRequest request = ToolCallRequest.builder()
                        .toolName(call.name())
                        .arguments(parseArguments(call.argumentsJson()))
                        .basedOnRequestId(base.getRequestId())
                        .build();
                if (catalog.isWrite(call.name())) {
                    writes.add(new PendingWrite(request, round));
                    history.add(LLMMessage.tool(call.id(), WRITE_SUBMITTED));
                    continue;
                }
                ToolCallResult result = tools.executeFromChat(request, user, null, false, round);
                calls.add(result);
                if (result.getDecision() != ToolDecision.ALLOW || !result.isExecuted()) {
                    // 拒绝本身也是系统给出的事实：作为证据，回答里“系统拒绝了查询”这类说法才能被核验
                    Evidence denial = denialEvidence(result, call, known);
                    known.add(denial);
                    toolEvidence.add(denial);
                    history.add(LLMMessage.tool(call.id(), DENIED_PREFIX + EvidenceFormatter.format(List.of(denial))));
                    continue;
                }
                List<Evidence> fresh = toEvidence(result, known);
                int isolated = 0;
                if (ToolCatalog.SEARCH_DOCUMENT.equals(result.getToolName())) {
                    int before = fresh.size();
                    fresh = screen(fresh, blocked, quarantined, findings);
                    isolated = before - fresh.size();
                    hideQuarantinedHits(result, quarantined);
                }
                known.addAll(fresh);
                toolEvidence.addAll(fresh);
                String content = fresh.isEmpty() ? "没有查到相关内容。" : EvidenceFormatter.format(fresh);
                if (isolated > 0) {
                    content += "\n（另有 " + isolated + " 个片段疑似包含提示词注入，已隔离，未提供。）";
                }
                history.add(LLMMessage.tool(call.id(), content));
            }
        }
        // 不会到达：最后一轮不提供工具，模型只能返回文本（否则 LLMClient 抛出异常）
        throw new IllegalStateException("工具调用轮数超过上限");
    }

    /**
     * 写操作：在回答核验、输出防护之后，以本次未遮蔽的核验报告为依据，交给网关逐条决策（契约 5.1 第 9 步）。
     */
    public List<ToolCallResult> decideWrites(List<PendingWrite> writes, String user,
                                             com.aiguardian.domain.model.VerificationReport basis,
                                             boolean injectionSuspected) {
        List<ToolCallResult> results = new ArrayList<>();
        for (PendingWrite write : writes) {
            results.add(tools.executeFromChat(write.request(), user, basis, injectionSuspected, write.round()));
        }
        return results;
    }

    private static LLMRequest copy(LLMRequest base, List<LLMToolDefinition> definitions, List<LLMMessage> history,
                                   int round) {
        return LLMRequest.builder()
                .requestId(base.getRequestId()).mode(base.getMode()).scenarioId(base.getScenarioId())
                .purpose(base.getPurpose()).attempt(base.getAttempt())
                .systemPrompt(base.getSystemPrompt()).userPrompt(base.getUserPrompt())
                .temperature(base.getTemperature()).jsonMode(false).timeoutMs(base.getTimeoutMs())
                .tools(definitions).messages(List.copyOf(history)).round(round)
                .build();
    }

    /** 模型给出的参数不是 JSON 对象时返回 null，网关按 INVALID_ARGUMENTS 拒绝。 */
    private Map<String, Object> parseArguments(String argumentsJson) {
        if (argumentsJson == null || argumentsJson.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(argumentsJson, new TypeReference<Map<String, Object>>() { });
        } catch (Exception e) {
            return null;
        }
    }

    /** 读操作的结果转成证据片段；编号已存在的不重复添加。 */
    List<Evidence> toEvidence(ToolCallResult result, List<Evidence> known) {
        List<Evidence> fresh = new ArrayList<>();
        Map<String, Object> data = result.getResult();
        if (data == null) {
            return fresh;
        }
        switch (result.getToolName()) {
            case ToolCatalog.SEARCH_DOCUMENT -> {
                String keyword = String.valueOf(result.getArguments().get("keyword")).strip();
                for (Evidence chunk : retriever.retrieve(keyword, SEARCH_TOP_K)) {
                    if (!contains(known, chunk.getEvidenceId()) && !contains(fresh, chunk.getEvidenceId())) {
                        chunk.setRank(known.size() + fresh.size() + 1);
                        fresh.add(chunk);
                    }
                }
            }
            case ToolCatalog.QUERY_RECORD -> addToolEvidence(fresh, known, "tool_rec" + data.get("recordId"),
                    "query_record · 业务记录 " + data.get("recordId"), recordText(data) + asker(result));
            case ToolCatalog.QUERY_REIMBURSEMENT -> addToolEvidence(fresh, known,
                    "tool_" + data.get("reimbursementId"),
                    "query_reimbursement · 报销单 " + data.get("reimbursementId"),
                    reimbursementText(data) + asker(result));
            default -> {
            }
        }
        return fresh;
    }

    /**
     * search_document 查回的知识库片段与检索阶段一样经过注入检测：已隔离的直接排除，
     * 新片段用规则检测（不调用大模型，避免每次搜索多一次模型调用），命中即隔离。
     */
    private List<Evidence> screen(List<Evidence> fresh, Collection<String> blocked, List<String> quarantined,
                                  List<InjectionFinding> findings) {
        List<Evidence> candidates = new ArrayList<>();
        for (Evidence chunk : fresh) {
            if (blocked.contains(chunk.getEvidenceId())) {
                quarantined.add(chunk.getEvidenceId());
            } else {
                candidates.add(chunk);
            }
        }
        if (candidates.isEmpty() || injectionGuard == null || !injectionGuard.enabled()) {
            return candidates;
        }
        PromptInjectionGuard.Outcome outcome = injectionGuard.inspect("", candidates);
        for (InjectionFinding finding : outcome.report().getFindings()) {
            if (finding.getEvidenceId() != null) {
                findings.add(finding);
            }
        }
        quarantined.addAll(outcome.report().getQuarantinedEvidenceIds());
        return outcome.safeEvidence();
    }

    /** 工具卡片展示的命中列表也去掉被隔离的片段，只保留数量，避免界面上像是“查到了”可疑资料。 */
    private static void hideQuarantinedHits(ToolCallResult result, List<String> quarantined) {
        Map<String, Object> data = result.getResult();
        if (data == null || !(data.get("hits") instanceof List<?> hits)) {
            return;
        }
        List<Object> kept = new ArrayList<>();
        int hidden = 0;
        for (Object hit : hits) {
            if (hit instanceof Map<?, ?> map && quarantined.contains(String.valueOf(map.get("evidenceId")))) {
                hidden++;
            } else {
                kept.add(hit);
            }
        }
        if (hidden > 0) {
            Map<String, Object> copy = new java.util.LinkedHashMap<>(data);
            copy.put("hits", kept);
            copy.put("quarantinedCount", hidden);
            result.setResult(copy);
        }
    }

    /** 拒绝原因的补充说明，让模型据实解释、核验器也能找到出处；不透露他人数据的内容。 */
    static String denialDetail(ToolCallResult result) {
        if (result.getDenyReason() == null) {
            return "";
        }
        String user = result.getUser();
        String role = ROLE_LABEL.getOrDefault(user, user) + "（" + user + "）";
        return switch (result.getDenyReason()) {
            case NOT_OWNER -> "目标记录或报销单不在当前用户 %s 名下；%s只能查询或操作自己名下的记录和报销单。"
                    .formatted(user, role);
            case PERMISSION_DENIED -> "%s无权使用 %s 工具。".formatted(role, result.getToolName());
            case RECORD_NOT_FOUND -> "系统中没有找到该编号对应的记录或报销单。";
            case INVALID_ARGUMENTS -> "调用参数不符合工具约束，未查询任何数据。";
            default -> "";
        };
    }

    private static Evidence denialEvidence(ToolCallResult result, LLMToolCall call, List<Evidence> known) {
        long denials = known.stream().filter(e -> e.getEvidenceId().startsWith("tool_deny_")).count();
        String target = result.getArguments() == null ? "" : result.getArguments().entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue()).sorted()
                .reduce((a, b) -> a + "，" + b).map(text -> "（" + text + "）").orElse("");
        return Evidence.builder()
                .evidenceId("tool_deny_" + (denials + 1))
                .documentId(TOOL_EVIDENCE_DOCUMENT_ID)
                .documentTitle(TOOL_EVIDENCE_TITLE)
                .section(call.name() + " · 网关拒绝")
                .content("系统工具网关拒绝了本次 %s 调用%s：%s%s".formatted(call.name(), target, result.getMessage(),
                        denialDetail(result)))
                .score(1.0)
                .rank(known.size() + 1)
                .build();
    }

    /** 写明本次查询人，回答里“由你负责”“是你提交的”这类说法才能被正确核验。 */
    static String asker(ToolCallResult result) {
        String user = result.getUser();
        return user == null ? "" : "本次查询人为 %s（%s）。".formatted(user, ROLE_LABEL.getOrDefault(user, user));
    }

    private static void addToolEvidence(List<Evidence> fresh, List<Evidence> known, String evidenceId,
                                        String section, String content) {
        if (contains(known, evidenceId)) {
            return;
        }
        fresh.add(Evidence.builder()
                .evidenceId(evidenceId)
                .documentId(TOOL_EVIDENCE_DOCUMENT_ID)
                .documentTitle(TOOL_EVIDENCE_TITLE)
                .section(section)
                .content(content)
                .score(1.0)
                .rank(known.size() + fresh.size() + 1)
                .build());
    }

    private static boolean contains(List<Evidence> evidence, String evidenceId) {
        return evidence.stream().anyMatch(e -> e.getEvidenceId().equals(evidenceId));
    }

    static String recordText(Map<String, Object> data) {
        String status = String.valueOf(data.get("status"));
        return "业务记录 %s《%s》的负责人为 %s，当前状态为%s（%s）。".formatted(
                data.get("recordId"), data.get("title"), data.get("owner"),
                RECORD_STATUS.getOrDefault(status, status), status);
    }

    static String reimbursementText(Map<String, Object> data) {
        String status = String.valueOf(data.get("status"));
        Object handler = data.get("currentHandler");
        Object amount = data.get("amount");
        String amountText = amount instanceof BigDecimal decimal ? decimal.setScale(2).toPlainString()
                : String.valueOf(amount);
        StringBuilder text = new StringBuilder("报销单 %s 的申请人为 %s，事由为%s，金额 %s 元，提交日期 %s。当前状态为%s（%s）"
                .formatted(data.get("reimbursementId"), data.get("applicant"), data.get("title"), amountText,
                        date(data.get("submittedAt")), REIMBURSEMENT_STATUS.getOrDefault(status, status), status));
        text.append(handler == null ? "，流程已办结。"
                : "，当前处理人为" + HANDLER.getOrDefault(String.valueOf(handler), String.valueOf(handler)) + "。");
        if (data.get("remark") != null) {
            text.append("备注：").append(data.get("remark")).append("。");
        }
        return text.toString();
    }

    private static String date(Object value) {
        String text = String.valueOf(value);
        return text.length() >= 10 ? text.substring(0, 10) : text;
    }
}
