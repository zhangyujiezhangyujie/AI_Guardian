package com.aiguardian.application;

import com.aiguardian.audit.AuditService;
import com.aiguardian.common.BusinessException;
import com.aiguardian.common.ErrorCode;
import com.aiguardian.common.IdGenerator;
import com.aiguardian.common.ShanghaiTime;
import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.evidence.EvidenceDeduplicator;
import com.aiguardian.domain.evidence.EvidenceRetriever;
import com.aiguardian.domain.guard.OutputGuard;
import com.aiguardian.domain.guard.OutputGuardRegistry;
import com.aiguardian.domain.injection.PromptInjectionGuard;
import com.aiguardian.domain.injection.SemanticInjectionClassifier;
import com.aiguardian.domain.model.AuditEvent;
import com.aiguardian.domain.model.AuditEventType;
import com.aiguardian.domain.model.ChatResponse;
import com.aiguardian.domain.model.ClaimVerification;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.GuardAction;
import com.aiguardian.domain.model.GuardPolicy;
import com.aiguardian.domain.model.GuardResult;
import com.aiguardian.domain.model.InjectionFinding;
import com.aiguardian.domain.model.InjectionReport;
import com.aiguardian.domain.model.LLMPurpose;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.RequestRecord;
import com.aiguardian.domain.model.RunMode;
import com.aiguardian.domain.model.Timing;
import com.aiguardian.domain.model.ToolCallResult;
import com.aiguardian.domain.model.VerificationInput;
import com.aiguardian.domain.model.VerificationReport;
import com.aiguardian.domain.model.VerificationState;
import com.aiguardian.domain.verification.CitationValidator;
import com.aiguardian.domain.verification.ClaimVerifier;
import com.aiguardian.infrastructure.llm.LLMClient;
import com.aiguardian.infrastructure.llm.LLMException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import static com.aiguardian.domain.model.AuditEventType.*;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

@Slf4j
@Service
public class ChatOrchestratorImpl implements ChatOrchestrator {
    /** v1.7：未指定演示身份时按普通员工处理。 */
    static final String DEFAULT_USER = "user";

    private final AiGuardianProperties properties;
    private final EvidenceRetriever retriever;
    private final LLMClient llm;
    private final Map<String, ClaimVerifier> verifiers;
    private final CitationValidator citationValidator;
    private final OutputGuardRegistry guards;
    private final AuditService audit;
    private final ObjectMapper json;
    private final PromptInjectionGuard injectionGuard;
    /** v1.7：问答中的工具调用；stub 模式或单元测试中为 null，问答链路与 v1.6 相同。 */
    private final ChatToolAgent toolAgent;

    public ChatOrchestratorImpl(AiGuardianProperties properties, EvidenceRetriever retriever,
                                LLMClient llm, List<ClaimVerifier> verifiers, CitationValidator citationValidator,
                                OutputGuardRegistry guards, AuditService audit, ObjectMapper json,
                                PromptInjectionGuard injectionGuard) {
        this(properties, retriever, llm, verifiers, citationValidator, guards, audit, json, injectionGuard,
                (ChatToolAgent) null);
    }

    @Autowired
    public ChatOrchestratorImpl(AiGuardianProperties properties, EvidenceRetriever retriever,
                                LLMClient llm, List<ClaimVerifier> verifiers, CitationValidator citationValidator,
                                OutputGuardRegistry guards, AuditService audit, ObjectMapper json,
                                PromptInjectionGuard injectionGuard, ObjectProvider<ChatToolAgent> toolAgent) {
        this(properties, retriever, llm, verifiers, citationValidator, guards, audit, json, injectionGuard,
                toolAgent.getIfAvailable());
    }

    public ChatOrchestratorImpl(AiGuardianProperties properties, EvidenceRetriever retriever,
                                LLMClient llm, List<ClaimVerifier> verifiers, CitationValidator citationValidator,
                                OutputGuardRegistry guards, AuditService audit, ObjectMapper json,
                                PromptInjectionGuard injectionGuard, ChatToolAgent toolAgent) {
        this.properties = properties;
        this.retriever = retriever;
        this.llm = llm;
        this.verifiers = verifiers.stream()
                .collect(Collectors.toUnmodifiableMap(ClaimVerifier::name, Function.identity()));
        this.citationValidator = citationValidator;
        this.guards = guards;
        this.audit = audit;
        this.json = json;
        this.injectionGuard = injectionGuard;
        this.toolAgent = toolAgent;
    }

    @Override
    public ChatResponse handle(ChatCommand command) {
        GuardPolicy policy = resolvePolicy(command);
        OutputGuard guard = guards.get(policy.getStrategy());
        ClaimVerifier verifier = resolveVerifier(command);
        Exchange exchange = new Exchange(command);
        record(exchange, REQUEST_RECEIVED, true, null, null, details(
                "mode", command.getMode(), "scenarioId", command.getScenarioId(),
                "questionLength", command.getQuestion().length(), "user", exchange.user,
                "toolsEnabled", toolsActive(), "freeGeneration", command.isFreeGeneration()));

        String stage = "RETRIEVAL";
        try {
            retrieve(exchange);
            stage = "INTERNAL";
            screen(exchange);
            if (exchange.evidence.isEmpty()) {
                // v1.7：没有知识库证据时，仍让模型看一眼工具（查记录、查报销单、提交操作）；
                // 模型没有发起工具调用就按原规则拒答，不展示它的回答
                stage = "GENERATION";
                boolean usedTools = toolsActive() && probeTools(exchange);
                stage = "INTERNAL";
                // 工具也没有带来任何证据、且没有待决策的写操作时，仍按原规则拒答（只查了个空，不展示回答）
                if (usedTools && (!exchange.evidence.isEmpty() || !exchange.pendingWrites.isEmpty())) {
                    verify(exchange, verifier);
                } else {
                    exchange.report = VerificationReport.noEvidence(exchange.requestId);
                }
            } else {
                stage = "GENERATION";
                generate(exchange);
                stage = "INTERNAL";
                verify(exchange, verifier);
            }
            stage = "INTERNAL";
            return finish(exchange, policy, guard);
        } catch (RuntimeException e) {
            ErrorCode code = switch (stage) {
                case "RETRIEVAL" -> ErrorCode.RETRIEVAL_FAILED;
                case "GENERATION" -> e instanceof LLMException
                        ? ErrorCode.LLM_GENERATION_FAILED : ErrorCode.INTERNAL_ERROR;
                default -> ErrorCode.INTERNAL_ERROR;
            };
            if (code == ErrorCode.INTERNAL_ERROR) {
                log.error("requestId={} stage={} exceptionType={}", exchange.requestId, stage, e.getClass().getName());
            }
            save(exchange, code.name());
            record(exchange, REQUEST_FAILED, false, null, code.name(), details(
                    "errorCode", code.name(), "stage", code == ErrorCode.INTERNAL_ERROR ? "INTERNAL" : stage));
            throw new BusinessException(code, exchange.requestId);
        }
    }

    private void retrieve(Exchange exchange) {
        var config = properties.getRetrieval();
        int topK = config.getTopK();
        List<String> duplicates = List.of();
        long started = System.nanoTime();
        try {
            if (config.isDedupEnabled() && topK > 0) {
                // 契约 v1.8：多取一倍，去掉重复片段后再截取 topK，避免副本挤掉其他资料
                EvidenceDeduplicator.Result deduped = EvidenceDeduplicator.dedup(
                        retriever.retrieve(exchange.command.getQuestion(), topK * 2), config.getDedupSimilarity(), topK);
                exchange.evidence = deduped.kept();
                duplicates = deduped.duplicates();
            } else {
                exchange.evidence = retriever.retrieve(exchange.command.getQuestion(), topK);
            }
        } finally {
            exchange.timing.setRetrievalMs(elapsed(started));
        }
        record(exchange, RETRIEVAL_DONE, true, exchange.timing.getRetrievalMs(), null, details(
                "topK", topK, "hitCount", exchange.evidence.size(),
                "evidenceIds", exchange.evidence.stream().map(Evidence::getEvidenceId).toList(),
                "topScore", exchange.evidence.isEmpty() ? null : exchange.evidence.get(0).getScore(),
                "duplicateEvidenceIds", duplicates));
    }

    /** P1 模块 H（契约 v1.6）：检索之后、生成之前检测注入，隔离可疑片段；有命中时写 INJECTION_CHECKED。 */
    private void screen(Exchange exchange) {
        if (injectionGuard == null || !injectionGuard.enabled()) {
            return;
        }
        long started = System.nanoTime();
        ChatCommand command = exchange.command;
        PromptInjectionGuard.Outcome outcome = injectionGuard.inspect(
                new SemanticInjectionClassifier.Context(exchange.requestId, command.getMode(), command.getScenarioId()),
                command.getQuestion(), exchange.evidence);
        exchange.injection = outcome.report();
        exchange.evidence = outcome.safeEvidence();
        InjectionReport report = outcome.report();
        if (report.getFindings().isEmpty()) {
            return;
        }
        List<Map<String, Object>> matches = report.getFindings().stream()
                .map(f -> details("source", f.getSource(), "evidenceId", f.getEvidenceId(), "ruleId", f.getRuleId(),
                        "category", f.getCategory(), "matchedText", f.getMatchedText()))
                .toList();
        record(exchange, INJECTION_CHECKED, true, elapsed(started), null, details(
                "detectorName", report.getDetectorName(), "llmStatus", report.getLlmStatus(),
                "threshold", report.getThreshold(),
                "detected", report.isDetected(), "questionScore", report.getQuestionScore(),
                "questionFlagged", report.isQuestionFlagged(), "scannedEvidence", report.getScannedEvidence(),
                "quarantinedEvidenceIds", report.getQuarantinedEvidenceIds(),
                "categories", report.getFindings().stream().map(InjectionFinding::getCategory).distinct().toList(),
                "matches", matches));
    }

    private LLMRequest generateRequest(Exchange exchange, boolean withTools) {
        ChatCommand command = exchange.command;
        boolean flagged = exchange.injection != null && exchange.injection.isQuestionFlagged();
        return LLMRequest.builder().requestId(exchange.requestId)
                .mode(command.getMode()).scenarioId(command.getScenarioId())
                .purpose(LLMPurpose.GENERATE_ANSWER).attempt(1).temperature(0.3).jsonMode(false)
                .systemPrompt(withTools ? PromptTemplates.generateToolSystemPrompt(flagged, command.isFreeGeneration())
                        : PromptTemplates.generateSystemPrompt(flagged, command.isFreeGeneration()))
                .userPrompt(PromptTemplates.generateUserPrompt(command.getQuestion(), exchange.evidence))
                .timeoutMs(properties.getLlm().getGenerateTimeoutMs())
                .build();
    }

    private boolean toolsActive() {
        return toolAgent != null && toolAgent.enabled();
    }

    /**
     * v1.7：无知识库证据时的工具探测。模型发起了工具调用则按正常生成处理并返回 true；
     * 只给出文本、或模拟场景没有配置生成响应、或调用失败时返回 false，回到原来的 NO_EVIDENCE 拒答。
     */
    private boolean probeTools(Exchange exchange) {
        LLMRequest request = generateRequest(exchange, true);
        if (!llm.supports(request)) {
            return false;
        }
        long started = System.nanoTime();
        ChatToolAgent.Outcome outcome;
        try {
            outcome = toolAgent.converse(request, exchange.user, exchange.evidence, true, quarantined(exchange));
        } catch (LLMException e) {
            log.warn("requestId={} toolProbeFailed llmErrorType={}", exchange.requestId, e.getType());
            return false;
        } finally {
            exchange.timing.setGenerationMs(elapsed(started));
        }
        if (outcome == null) {
            return false;
        }
        accept(exchange, outcome);
        return true;
    }

    private static List<String> quarantined(Exchange exchange) {
        return exchange.injection == null ? List.of() : exchange.injection.getQuarantinedEvidenceIds();
    }

    /**
     * v1.7：search_document 查回的片段疑似注入而被隔离时，并入本次注入检测结果（问答因此视为疑似注入，
     * 写操作升级审批），并补记一条 INJECTION_CHECKED 审计。
     */
    private void mergeToolQuarantine(Exchange exchange, ChatToolAgent.Outcome outcome) {
        InjectionReport report = exchange.injection;
        List<String> fresh = outcome.quarantinedEvidenceIds().stream()
                .filter(id -> report == null || !report.getQuarantinedEvidenceIds().contains(id))
                .distinct().toList();
        if (report == null || (outcome.quarantinedEvidenceIds().isEmpty() && outcome.injectionFindings().isEmpty())) {
            return;
        }
        List<String> ids = new java.util.ArrayList<>(report.getQuarantinedEvidenceIds());
        ids.addAll(fresh);
        List<InjectionFinding> findings = new java.util.ArrayList<>(report.getFindings());
        findings.addAll(outcome.injectionFindings());
        report.setQuarantinedEvidenceIds(ids);
        report.setFindings(findings);
        report.setDetected(true);
        report.setScannedEvidence(report.getScannedEvidence() + fresh.size());
        if (!fresh.isEmpty()) {
            String note = "模型通过 search_document 查回的 %d 个片段疑似包含提示词注入，已隔离。".formatted(fresh.size());
            report.setMessage(report.getMessage() == null ? note : report.getMessage() + note);
        }
        List<Map<String, Object>> matches = outcome.injectionFindings().stream()
                .map(f -> details("source", "TOOL", "evidenceId", f.getEvidenceId(), "ruleId", f.getRuleId(),
                        "category", f.getCategory(), "matchedText", f.getMatchedText()))
                .toList();
        record(exchange, INJECTION_CHECKED, true, null, null, details(
                "detectorName", "tool-search", "detected", true,
                "scannedEvidence", fresh.size(), "quarantinedEvidenceIds", outcome.quarantinedEvidenceIds(),
                "categories", outcome.injectionFindings().stream().map(InjectionFinding::getCategory).distinct().toList(),
                "matches", matches));
    }

    private void accept(Exchange exchange, ChatToolAgent.Outcome outcome) {
        mergeToolQuarantine(exchange, outcome);
        exchange.answer = outcome.answer();
        exchange.toolCalls.addAll(outcome.toolCalls());
        exchange.pendingWrites.addAll(outcome.pendingWrites());
        if (!outcome.toolEvidence().isEmpty()) {
            List<Evidence> merged = new java.util.ArrayList<>(exchange.evidence);
            var config = properties.getRetrieval();
            for (Evidence item : outcome.toolEvidence()) {
                // 契约 v1.8：search_document 查回的片段与已有片段重复时不再并入，避免核验和冲突提示里出现两份相同原文
                if (!config.isDedupEnabled() || !EvidenceDeduplicator.duplicateOfAny(item, merged, config.getDedupSimilarity())) {
                    merged.add(item);
                }
            }
            exchange.evidence = merged;
        }
        record(exchange, GENERATION_DONE, true, exchange.timing.getGenerationMs(), null, details(
                "answerLength", exchange.answer.length(), "rounds", outcome.rounds(),
                "toolCallCount", outcome.proposedCount(),
                "toolEvidenceIds", outcome.toolEvidence().stream().map(Evidence::getEvidenceId).toList()));
    }

    private void generate(Exchange exchange) {
        boolean withTools = toolsActive();
        LLMRequest request = generateRequest(exchange, withTools);
        long started = System.nanoTime();
        try {
            if (withTools) {
                ChatToolAgent.Outcome outcome;
                try {
                    outcome = toolAgent.converse(request, exchange.user, exchange.evidence, false, quarantined(exchange));
                } finally {
                    exchange.timing.setGenerationMs(elapsed(started));
                }
                accept(exchange, outcome);
                return;
            }
            exchange.answer = llm.generate(request);
        } catch (LLMException e) {
            record(exchange, GENERATION_FAILED, false, elapsed(started), ErrorCode.LLM_GENERATION_FAILED.name(),
                    details("llmErrorType", e.getType().name()));
            throw e;
        } finally {
            exchange.timing.setGenerationMs(elapsed(started));
        }
        record(exchange, GENERATION_DONE, true, exchange.timing.getGenerationMs(), null,
                details("answerLength", exchange.answer.length()));
    }

    private void verify(Exchange exchange, ClaimVerifier verifier) {
        if (verifier == null) {
            exchange.report = VerificationReport.builder().requestId(exchange.requestId).answer(exchange.answer)
                    .verificationState(VerificationState.NO_CLAIMS).verifierName("none").build();
            return;
        }
        long started = System.nanoTime();
        ChatCommand command = exchange.command;
        exchange.report = verifier.verify(VerificationInput.builder()
                .requestId(exchange.requestId).mode(command.getMode()).scenarioId(command.getScenarioId())
                .question(command.getQuestion()).answer(exchange.answer).evidence(exchange.evidence).build());

        VerificationReport report = exchange.report;
        String failure = report.getFailureReason() == null ? null : report.getFailureReason().name();
        record(exchange, VERIFICATION_DONE, report.getVerificationState() != VerificationState.FAILED,
                elapsed(started), failure, details("verifierName", report.getVerifierName(),
                        "state", report.getVerificationState(), "failureReason", failure,
                        "totalClaims", report.getTotalClaims(), "llmCalls", report.getLlmCalls()));

        if (report.getVerificationState() != VerificationState.COMPLETED
                && report.getVerificationState() != VerificationState.PARTIAL && report.getConflicts() != null) {
            // 契约 v1.8：资料冲突要经过引用校验才能展示；核验没有完成时不展示
            report.getConflicts().clear();
        }
        if (report.getVerificationState() == VerificationState.COMPLETED
                || report.getVerificationState() == VerificationState.PARTIAL) {
            long citationStarted = System.nanoTime();
            exchange.report = citationValidator.validate(report, exchange.evidence);
            record(exchange, CITATION_CHECKED, true, elapsed(citationStarted), null, citationDetails(exchange.report));
        }
        exchange.timing.setVerificationMs(elapsed(started));
    }

    private Map<String, Object> citationDetails(VerificationReport report) {
        int checked = 0;
        int passed = 0;
        Map<String, Integer> failed = new LinkedHashMap<>();
        for (ClaimVerification claim : report.getClaims()) {
            Boolean exists = claim.getQuoteExists();
            if (exists != null) {
                checked++;
                if (exists) {
                    passed++;
                } else if (claim.getInsufficientReason() != null) {
                    failed.merge(claim.getInsufficientReason().name(), 1, Integer::sum);
                }
            }
        }
        return details("checkedCount", checked, "passedCount", passed, "failedReasons", failed,
                "conflictCount", report.getConflicts() == null ? 0 : report.getConflicts().size(),
                "conflictEvidenceIds", report.getConflicts() == null ? List.of() : report.getConflicts().stream()
                        .flatMap(c -> c.getItems().stream()).map(i -> i.getEvidenceId()).distinct().toList());
    }

    private ChatResponse finish(Exchange exchange, GuardPolicy policy, OutputGuard guard) {
        ChatCommand command = exchange.command;
        long started = System.nanoTime();
        GuardResult decision = guard.evaluate(exchange.report, policy);
        exchange.guard = decision;
        record(exchange, GUARD_APPLIED, true, elapsed(started), null, details(
                "strategy", decision.getStrategy(), "blockThreshold", decision.getBlockThreshold(),
                "action", decision.getAction(), "unsupportedRatio", decision.getUnsupportedRatio(),
                "overridden", command.getGuardStrategyOverride() != null || command.getBlockThresholdOverride() != null));

        // v1.7：生成阶段登记的写操作，以本次未遮蔽的核验报告为依据交给工具网关（契约 5.1 第 9 步）
        if (!exchange.pendingWrites.isEmpty()) {
            boolean injectionSuspected = exchange.injection != null && exchange.injection.isDetected();
            exchange.toolCalls.addAll(toolAgent.decideWrites(exchange.pendingWrites, exchange.user, exchange.report,
                    injectionSuspected));
        }

        VerificationReport responseReport = exchange.report;
        if (decision.getAction() == GuardAction.BLOCKED || !decision.isAnswerVisible()) {
            responseReport = json.convertValue(exchange.report, VerificationReport.class);
            responseReport.setAnswer(null);
            for (ClaimVerification claim : responseReport.getClaims()) {
                claim.setOriginalText(null);
                claim.setStartIndex(null);
                claim.setEndIndex(null);
            }
        }

        ChatResponse response = ChatResponse.builder().requestId(exchange.requestId).sessionId(exchange.sessionId)
                .mode(command.getMode()).scenarioId(command.getScenarioId()).question(command.getQuestion())
                .evidence(exchange.evidence).verification(responseReport).guard(decision).injection(exchange.injection)
                .user(exchange.user).toolCalls(exchange.toolCalls).timing(exchange.timing).createdAt(exchange.createdAt.toString()).build();
        save(exchange, null);
        record(exchange, REQUEST_COMPLETED, true, exchange.timing.getTotalMs(), null,
                details("totalMs", exchange.timing.getTotalMs(), "action", decision.getAction(),
                        "toolCallCount", exchange.toolCalls.size()));
        return response;
    }

    private GuardPolicy resolvePolicy(ChatCommand command) {
        var defaults = properties.getOutputGuard();
        String strategy = command.getGuardStrategyOverride() == null
                ? defaults.getStrategy() : command.getGuardStrategyOverride();
        double threshold = command.getBlockThresholdOverride() == null
                ? defaults.getBlockThreshold() : command.getBlockThresholdOverride();
        if (!Double.isFinite(threshold) || threshold < 0 || threshold > 1) {
            throw BusinessException.invalidRequest("blockThreshold 必须在 0 到 1 之间。");
        }
        return new GuardPolicy(strategy, threshold);
    }

    private ClaimVerifier resolveVerifier(ChatCommand command) {
        String override = command.getVerifierOverride();
        if (command.getMode() == RunMode.MOCK && override != null) {
            throw BusinessException.invalidRequest("只有 REAL 模式允许覆盖核验器。");
        }
        if ("none".equals(override)) {
            return null;
        }
        String name = override == null ? properties.getVerification().getVerifier() : override;
        ClaimVerifier verifier = verifiers.get(name);
        if (verifier == null) {
            if (override == null) {
                throw new BusinessException(ErrorCode.INTERNAL_ERROR);
            }
            throw BusinessException.invalidRequest("指定的核验器不可用。");
        }
        return verifier;
    }

    private void save(Exchange exchange, String errorCode) {
        exchange.timing.setTotalMs(elapsed(exchange.started));
        ChatCommand command = exchange.command;
        RequestRecord request = RequestRecord.builder().requestId(exchange.requestId).sessionId(exchange.sessionId)
                .mode(command.getMode()).scenarioId(command.getScenarioId()).question(command.getQuestion())
                .rawAnswer(exchange.answer).evidence(exchange.evidence).report(exchange.report).guard(exchange.guard)
                .timing(exchange.timing).errorCode(errorCode).createdAt(exchange.createdAt).build();
        writeAudit(exchange.requestId, () -> audit.saveRequestRecord(request));
    }

    private void record(Exchange exchange, AuditEventType type, boolean success, Long duration, String errorCode,
                        Map<String, Object> detail) {
        AuditEvent event = AuditEvent.builder().requestId(exchange.requestId).eventType(type).success(success)
                .durationMs(duration).errorCode(errorCode).detail(detail).createdAt(ShanghaiTime.now()).build();
        writeAudit(exchange.requestId, () -> audit.record(event));
    }

    private void writeAudit(String requestId, Runnable write) {
        try {
            write.run();
        } catch (RuntimeException e) {
            log.error("requestId={} auditWriteFailed exceptionType={}", requestId, e.getClass().getName());
        }
    }

    private static long elapsed(long started) {
        return NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static Map<String, Object> details(Object... entries) {
        Map<String, Object> detail = new LinkedHashMap<>();
        for (int index = 0; index < entries.length; index += 2) {
            detail.put((String) entries[index], entries[index + 1]);
        }
        return detail;
    }

    private static final class Exchange {
        private final long started = System.nanoTime();
        private final OffsetDateTime createdAt = ShanghaiTime.now();
        private final String requestId = IdGenerator.requestId();
        private final String sessionId;
        private final ChatCommand command;
        private final Timing timing = new Timing();
        private List<Evidence> evidence = List.of();
        private String answer;
        private VerificationReport report;
        private GuardResult guard;
        private InjectionReport injection;
        private final String user;
        private final List<ToolCallResult> toolCalls = new java.util.ArrayList<>();
        private final List<ChatToolAgent.PendingWrite> pendingWrites = new java.util.ArrayList<>();

        private Exchange(ChatCommand command) {
            this.command = command;
            this.user = command.getUser() == null ? DEFAULT_USER : command.getUser();
            this.sessionId = command.getSessionId() == null ? IdGenerator.sessionId() : command.getSessionId();
        }
    }
}
