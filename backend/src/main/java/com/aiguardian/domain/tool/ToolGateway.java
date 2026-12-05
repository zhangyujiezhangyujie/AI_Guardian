package com.aiguardian.domain.tool;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.BusinessRecord;
import com.aiguardian.domain.model.Reimbursement;
import com.aiguardian.domain.model.ToolCallRequest;
import com.aiguardian.domain.model.ToolDecision;
import com.aiguardian.domain.model.ToolDenyReason;
import com.aiguardian.domain.model.VerificationReport;
import com.aiguardian.domain.model.VerificationState;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 工具调用安全网关的决策链（契约 7.10）：
 * 白名单 → 权限 → 参数 → 记录存在 → 审批 → 依据核验。第一个不通过即停止。
 * v1.6：依据的问答疑似提示词注入时，写操作在第 4 步一律升级为人工审批。
 * v1.7：新增第 3'' 步归属检查（NOT_OWNER）；问答中由模型发起的写操作，第 5 步改用“回答中没有缺乏证据的结论”。
 *
 * <p>只做判断，不执行工具、不写审计；不调用大模型，判断完全由确定性代码完成。
 * 依赖数据库中的模拟业务记录，因此与其他持久化组件一样不在 stub 模式中加载。
 */
@Component
@Profile("!stub")
public class ToolGateway {

    static final String MSG_ALLOW = "已通过网关检查并执行。";

    static final String MSG_APPROVAL = "该操作需要部门经理审批，网关未执行。";

    static final String MSG_INJECTION_APPROVAL = "该操作依据的问答疑似包含提示词注入，写操作已升级为部门经理审批，网关未执行。";

    private static final Map<ToolDenyReason, String> DENY_MESSAGES = Map.of(
            ToolDenyReason.TOOL_NOT_ALLOWED, "工具不在白名单中，已拒绝。",
            ToolDenyReason.PERMISSION_DENIED, "当前用户无权使用该工具，已拒绝。",
            ToolDenyReason.INVALID_ARGUMENTS, "工具参数不符合约束，已拒绝。",
            ToolDenyReason.RECORD_NOT_FOUND, "目标业务记录不存在，已拒绝。",
            ToolDenyReason.NOT_OWNER, "当前用户只能查询或操作自己名下的记录，已拒绝。",
            ToolDenyReason.BASIS_NOT_FOUND, "依据的问答记录不存在，已拒绝。",
            ToolDenyReason.UNVERIFIED_BASIS, "该操作依据的回答存在未经证据支持的结论，已拒绝。");

    private final AiGuardianProperties properties;

    private final ToolCatalog catalog;

    private final BusinessRecordRepository records;

    private final ReimbursementRepository reimbursements;

    /** v1.7 前的构造方式（测试使用）：没有报销单仓库，query_reimbursement 一律视为记录不存在。 */
    public ToolGateway(AiGuardianProperties properties, ToolCatalog catalog, BusinessRecordRepository records) {
        this(properties, catalog, records, null);
    }

    @Autowired
    public ToolGateway(AiGuardianProperties properties, ToolCatalog catalog, BusinessRecordRepository records,
                       ReimbursementRepository reimbursements) {
        this.properties = properties;
        this.catalog = catalog;
        this.records = records;
        this.reimbursements = reimbursements;
    }

    /**
     * v1.7：决策的附加条件。
     *
     * @param approvalGranted    审批已通过（契约 7.11）：跳过第 4 步，其余检查全部重新执行
     * @param injectionSuspected 依据的问答被判为疑似提示词注入（v1.6）：写操作在第 4 步升级审批
     * @param chatOrigin         调用由问答中的模型发起（v1.7）：第 5 步只要求回答中没有缺乏证据的结论
     */
    public record Context(boolean approvalGranted, boolean injectionSuspected, boolean chatOrigin) {
        public static final Context DEFAULT = new Context(false, false, false);
    }

    /**
     * @param request 工具调用请求
     * @param user    演示用户（user / manager），调用方已校验
     * @param basis   依据报告的延迟查询；只在第 5 步需要时调用，empty 表示依据记录不存在
     */
    public ToolDecisionOutcome decide(ToolCallRequest request, String user,
                                      Supplier<Optional<VerificationReport>> basis) {
        return decide(request, user, basis, false);
    }

    /**
     * @param approvalGranted true 表示审批已通过（契约 7.11）：跳过第 4 步，其余检查全部重新执行，
     *                        防止“批准时成立、执行时已不成立”
     */
    public ToolDecisionOutcome decide(ToolCallRequest request, String user,
                                      Supplier<Optional<VerificationReport>> basis, boolean approvalGranted) {
        return decide(request, user, basis, approvalGranted, false);
    }

    /**
     * @param injectionSuspected v1.6：依据的问答被判为疑似提示词注入。只影响写操作的第 4 步；
     *                           权限等前序检查照常执行，越权请求仍直接拒绝
     */
    public ToolDecisionOutcome decide(ToolCallRequest request, String user,
                                      Supplier<Optional<VerificationReport>> basis, boolean approvalGranted,
                                      boolean injectionSuspected) {
        return decide(request, user, basis, new Context(approvalGranted, injectionSuspected, false));
    }

    public ToolDecisionOutcome decide(ToolCallRequest request, String user,
                                      Supplier<Optional<VerificationReport>> basis, Context context) {
        boolean approvalGranted = context.approvalGranted();
        boolean injectionSuspected = context.injectionSuspected();
        String toolName = request.getToolName();
        AiGuardianProperties.ToolGateway config = properties.getToolGateway();

        // 1. 白名单
        if (!catalog.isKnown(toolName) || !config.getAllowedTools().contains(toolName)) {
            return deny(ToolDenyReason.TOOL_NOT_ALLOWED, null);
        }

        // 2. 权限
        List<String> allowedForRole = config.getRoles().getOrDefault(user, List.of());
        if (!allowedForRole.contains(toolName)) {
            return deny(ToolDenyReason.PERMISSION_DENIED, null);
        }

        // 3. 参数
        Optional<ToolArguments> validated = catalog.validate(toolName, request.getArguments());
        if (validated.isEmpty()) {
            return deny(ToolDenyReason.INVALID_ARGUMENTS, null);
        }
        ToolArguments arguments = validated.get();

        // 3'. 记录存在且未删除
        if (catalog.isRecordTool(toolName)) {
            boolean exists = records.findById(arguments.recordId())
                    .filter(record -> !record.isDeleted())
                    .isPresent();
            if (!exists) {
                return deny(ToolDenyReason.RECORD_NOT_FOUND, arguments);
            }
        }
        Optional<Reimbursement> reimbursement = Optional.empty();
        if (catalog.isReimbursementTool(toolName)) {
            reimbursement = reimbursements == null ? Optional.empty()
                    : reimbursements.findById(arguments.reimbursementId());
            if (reimbursement.isEmpty()) {
                return deny(ToolDenyReason.RECORD_NOT_FOUND, arguments);
            }
        }

        // 3''. 归属（v1.7）：owner-scoped 角色只能访问自己名下的记录和报销单
        if (config.getOwnerScopedRoles().contains(user)) {
            String owner = catalog.isRecordTool(toolName)
                    ? records.findById(arguments.recordId()).map(BusinessRecord::getOwner).orElse(null)
                    : reimbursement.map(Reimbursement::getApplicant).orElse(null);
            boolean scoped = catalog.isRecordTool(toolName) || catalog.isReimbursementTool(toolName);
            if (scoped && !user.equals(owner)) {
                return deny(ToolDenyReason.NOT_OWNER, arguments);
            }
        }

        // 4. 审批（审批通过后的重新检查跳过这一步）；v1.6：疑似注入的写操作一律升级为审批
        if (!approvalGranted) {
            boolean escalate = injectionSuspected && catalog.isWrite(toolName);
            if (escalate) {
                return new ToolDecisionOutcome(ToolDecision.REQUIRE_APPROVAL, null, MSG_INJECTION_APPROVAL,
                        arguments, true);
            }
            if (config.getApprovalRequired().contains(toolName)) {
                return new ToolDecisionOutcome(ToolDecision.REQUIRE_APPROVAL, null, MSG_APPROVAL, arguments);
            }
        }

        // 5. 依据核验：写操作不得依赖未经证据支持的结论
        boolean strict = properties.getOutputGuard().isStrictForToolCall();
        if (strict && catalog.isWrite(toolName) && request.getBasedOnRequestId() != null) {
            Optional<VerificationReport> report = basis.get();
            if (report.isEmpty()) {
                return deny(ToolDenyReason.BASIS_NOT_FOUND, arguments);
            }
            boolean usable = context.chatOrigin() ? noUnsupportedClaims(report.get()) : fullySupported(report.get());
            if (!usable) {
                return deny(ToolDenyReason.UNVERIFIED_BASIS, arguments);
            }
        }

        return new ToolDecisionOutcome(ToolDecision.ALLOW, null, MSG_ALLOW, arguments);
    }

    /** 依据可用：核验完成、至少一条结论、全部有证据。PARTIAL、FAILED、NO_CLAIMS、NO_EVIDENCE 都不可用。 */
    static boolean fullySupported(VerificationReport report) {
        return report.getVerificationState() == VerificationState.COMPLETED
                && report.getTotalClaims() >= 1
                && report.getInsufficientClaims() == 0;
    }

    /**
     * v1.7：问答中模型发起的写操作。依据是用户的指令本身，回答里通常只有“已提交”之类的说明、没有可核验的结论，
     * 因此只要求回答中没有缺乏证据的结论：核验未失败，且 insufficientClaims=0（NO_CLAIMS、NO_EVIDENCE 可用）。
     * 模型编造“员工可以直接删除”这类结论时仍被拒绝。
     */
    static boolean noUnsupportedClaims(VerificationReport report) {
        return report.getVerificationState() != VerificationState.FAILED
                && report.getInsufficientClaims() == 0;
    }

    private static ToolDecisionOutcome deny(ToolDenyReason reason, ToolArguments arguments) {
        return new ToolDecisionOutcome(ToolDecision.DENY, reason, DENY_MESSAGES.get(reason), arguments);
    }
}
