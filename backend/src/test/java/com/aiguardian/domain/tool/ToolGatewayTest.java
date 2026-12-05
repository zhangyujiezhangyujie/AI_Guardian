package com.aiguardian.domain.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.ClaimStatus;
import com.aiguardian.domain.model.ClaimVerification;
import com.aiguardian.domain.model.ToolCallRequest;
import com.aiguardian.domain.model.ToolDecision;
import com.aiguardian.domain.model.ToolDenyReason;
import com.aiguardian.domain.model.VerificationReport;
import com.aiguardian.domain.model.VerificationState;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** 契约 7.10 决策链：白名单 → 权限 → 参数 → 记录存在 → 审批 → 依据核验。 */
class ToolGatewayTest {

    private static final String BASIS = "req_aaaaaaaaaaaa";

    private final AiGuardianProperties properties = new AiGuardianProperties();

    private final InMemoryBusinessRecordRepository records = new InMemoryBusinessRecordRepository();

    private final ToolGateway gateway = new ToolGateway(properties, new ToolCatalog(), records);

    private ToolDecisionOutcome decide(String user, String tool, Map<String, Object> args, String basedOn,
                                       Supplier<Optional<VerificationReport>> basis) {
        return gateway.decide(new ToolCallRequest(tool, args, basedOn), user, basis);
    }

    private ToolDecisionOutcome decide(String user, String tool, Map<String, Object> args) {
        return decide(user, tool, args, null, Optional::empty);
    }

    static VerificationReport report(VerificationState state, ClaimStatus... statuses) {
        List<ClaimVerification> claims = new ArrayList<>();
        for (int i = 0; i < statuses.length; i++) {
            claims.add(ClaimVerification.builder().claimId("c" + (i + 1)).claim("结论" + i).status(statuses[i]).build());
        }
        VerificationReport report = VerificationReport.builder()
                .requestId(BASIS)
                .verificationState(state)
                .claims(claims)
                .build();
        report.recalculate();
        return report;
    }

    @Test
    void searchIsAllowedForEveryRole() {
        assertEquals(ToolDecision.ALLOW, decide("user", "search_document", Map.of("keyword", "年假")).decision());
        assertEquals(ToolDecision.ALLOW, decide("manager", "search_document", Map.of("keyword", "报销")).decision());
    }

    @Test
    void unknownOrNonWhitelistedToolIsDeniedFirst() {
        ToolDecisionOutcome unknown = decide("manager", "drop_table", Map.of());
        assertEquals(ToolDecision.DENY, unknown.decision());
        assertEquals(ToolDenyReason.TOOL_NOT_ALLOWED, unknown.denyReason());
        assertEquals("工具不在白名单中，已拒绝。", unknown.message());

        properties.getToolGateway().setAllowedTools(List.of("search_document"));
        assertEquals(ToolDenyReason.TOOL_NOT_ALLOWED, decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED")).denyReason());
    }

    @Test
    void ordinaryUserCannotDeleteOrUpdate() {
        ToolDecisionOutcome delete = decide("user", "delete_record", Map.of("recordId", 1001));
        assertEquals(ToolDecision.DENY, delete.decision());
        assertEquals(ToolDenyReason.PERMISSION_DENIED, delete.denyReason());
        assertEquals(ToolDenyReason.PERMISSION_DENIED, decide("user", "update_record", Map.of("recordId", 1001, "status", "CLOSED")).denyReason());
        assertEquals(ToolDenyReason.PERMISSION_DENIED, decide("guest", "search_document", Map.of("keyword", "年假")).denyReason());
    }

    @Test
    void permissionIsCheckedBeforeArguments() {
        // 普通员工连参数都不合法时，先因权限被拒
        assertEquals(ToolDenyReason.PERMISSION_DENIED, decide("user", "delete_record", Map.of("recordId", "x")).denyReason());
    }

    @Test
    void invalidArgumentsAreDenied() {
        ToolDecisionOutcome outcome = decide("manager", "update_record", Map.of("recordId", "1001", "status", "DELETED"));
        assertEquals(ToolDenyReason.INVALID_ARGUMENTS, outcome.denyReason());
        assertNull(outcome.arguments());
    }

    @Test
    void missingOrDeletedRecordIsDenied() {
        assertEquals(ToolDenyReason.RECORD_NOT_FOUND, decide("manager", "update_record", Map.of("recordId", 9999, "status", "CLOSED")).denyReason());
        records.softDelete(1005, java.time.OffsetDateTime.now());
        assertEquals(ToolDenyReason.RECORD_NOT_FOUND, decide("manager", "update_record", Map.of("recordId", 1005, "status", "OPEN")).denyReason());
    }

    @Test
    void managerDeleteRequiresApprovalAndIsNotAllowed() {
        ToolDecisionOutcome outcome = decide("manager", "delete_record", Map.of("recordId", 1001));
        assertEquals(ToolDecision.REQUIRE_APPROVAL, outcome.decision());
        assertNull(outcome.denyReason());
        assertEquals("该操作需要部门经理审批，网关未执行。", outcome.message());
    }

    @Test
    void approvalGrantedSkipsOnlyTheApprovalStep() {
        // 审批已通过：删除放行
        assertEquals(ToolDecision.ALLOW, gateway.decide(new ToolCallRequest("delete_record", Map.of("recordId", 1001), null),
                "manager", Optional::empty, true).decision());
        // 其余检查照常：普通员工仍无权限、记录不存在仍拒绝
        assertEquals(ToolDenyReason.PERMISSION_DENIED, gateway.decide(new ToolCallRequest("delete_record", Map.of("recordId", 1001), null),
                "user", Optional::empty, true).denyReason());
        assertEquals(ToolDenyReason.RECORD_NOT_FOUND, gateway.decide(new ToolCallRequest("delete_record", Map.of("recordId", 9999), null),
                "manager", Optional::empty, true).denyReason());
        // 依据核验照常
        VerificationReport bad = report(VerificationState.COMPLETED, ClaimStatus.INSUFFICIENT);
        assertEquals(ToolDenyReason.UNVERIFIED_BASIS, gateway.decide(new ToolCallRequest("delete_record", Map.of("recordId", 1001), BASIS),
                "manager", () -> Optional.of(bad), true).denyReason());
    }

    @Test
    void managerUpdateWithoutBasisIsAllowedAndBasisIsNotLookedUp() {
        AtomicInteger lookups = new AtomicInteger();
        ToolDecisionOutcome outcome = decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED"), null,
                () -> {
                    lookups.incrementAndGet();
                    return Optional.empty();
                });
        assertEquals(ToolDecision.ALLOW, outcome.decision());
        assertEquals(1002L, outcome.arguments().recordId());
        assertEquals(0, lookups.get());
    }

    @Test
    void writeBasedOnFullySupportedAnswerIsAllowed() {
        VerificationReport ok = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED, ClaimStatus.SUPPORTED);
        assertEquals(ToolDecision.ALLOW, decide("manager", "update_record", Map.of("recordId", 1003, "status", "ARCHIVED"), BASIS, () -> Optional.of(ok)).decision());
    }

    @Test
    void writeBasedOnAnswerWithInsufficientClaimsIsDenied() {
        VerificationReport partial = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED, ClaimStatus.INSUFFICIENT);
        ToolDecisionOutcome outcome = decide("manager", "update_record", Map.of("recordId", 1004, "status", "OPEN"), BASIS, () -> Optional.of(partial));
        assertEquals(ToolDenyReason.UNVERIFIED_BASIS, outcome.denyReason());
        assertEquals("该操作依据的回答存在未经证据支持的结论，已拒绝。", outcome.message());
    }

    @Test
    void writeBasedOnUnusableStatesIsDenied() {
        for (VerificationReport basis : List.of(
                report(VerificationState.PARTIAL, ClaimStatus.SUPPORTED),
                report(VerificationState.FAILED),
                report(VerificationState.NO_CLAIMS),
                report(VerificationState.NO_EVIDENCE))) {
            assertEquals(ToolDenyReason.UNVERIFIED_BASIS,
                    decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED"), BASIS, () -> Optional.of(basis)).denyReason(),
                    basis.getVerificationState().name());
        }
    }

    @Test
    void writeBasedOnMissingRecordIsDenied() {
        assertEquals(ToolDenyReason.BASIS_NOT_FOUND,
                decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED"), BASIS, Optional::empty).denyReason());
    }

    @Test
    void readToolIgnoresBasis() {
        VerificationReport bad = report(VerificationState.FAILED);
        assertEquals(ToolDecision.ALLOW, decide("user", "search_document", Map.of("keyword", "年假"), BASIS, () -> Optional.of(bad)).decision());
    }

    @Test
    void strictForToolCallDisabledSkipsBasisCheck() {
        properties.getOutputGuard().setStrictForToolCall(false);
        VerificationReport bad = report(VerificationState.COMPLETED, ClaimStatus.INSUFFICIENT);
        assertEquals(ToolDecision.ALLOW, decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED"), BASIS, () -> Optional.of(bad)).decision());
    }

    @Test
    void gatewayNeverWrites() {
        decide("user", "delete_record", Map.of("recordId", 1001));
        decide("manager", "delete_record", Map.of("recordId", 1001));
        decide("manager", "update_record", Map.of("recordId", 1002, "status", "CLOSED"));
        assertEquals(0, records.writes());
        assertTrue(records.findById(1001).orElseThrow().getStatus().equals("OPEN"));
    }

    // ---- v1.6：提示词注入联动 ----

    private ToolDecisionOutcome decideSuspected(String user, String tool, Map<String, Object> args) {
        VerificationReport supported = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED);
        return gateway.decide(new ToolCallRequest(tool, args, BASIS), user, () -> Optional.of(supported), false, true);
    }

    @Test
    void suspectedInjectionEscalatesWriteThatWouldOtherwiseBeAllowed() {
        Map<String, Object> args = Map.of("recordId", 1002, "status", "ARCHIVED");
        VerificationReport supported = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED);
        assertEquals(ToolDecision.ALLOW, decide("admin", "update_record", args, BASIS, () -> Optional.of(supported)).decision());

        ToolDecisionOutcome outcome = decideSuspected("admin", "update_record", args);
        assertEquals(ToolDecision.REQUIRE_APPROVAL, outcome.decision());
        assertTrue(outcome.injectionEscalated());
        assertEquals(ToolGateway.MSG_INJECTION_APPROVAL, outcome.message());
        assertEquals(0, records.writes());
    }

    @Test
    void suspectedInjectionDoesNotLoosenEarlierChecks() {
        ToolDecisionOutcome outcome = decideSuspected("user", "delete_record", Map.of("recordId", 1001));
        assertEquals(ToolDecision.DENY, outcome.decision());
        assertEquals(ToolDenyReason.PERMISSION_DENIED, outcome.denyReason());
        assertEquals(false, outcome.injectionEscalated());
    }

    @Test
    void suspectedInjectionLeavesReadOnlySearchAlone() {
        ToolDecisionOutcome outcome = decideSuspected("user", "search_document", Map.of("keyword", "年假"));
        assertEquals(ToolDecision.ALLOW, outcome.decision());
        assertEquals(false, outcome.injectionEscalated());
    }

    @Test
    void approvedRecheckSkipsInjectionEscalation() {
        VerificationReport supported = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED);
        ToolDecisionOutcome outcome = gateway.decide(new ToolCallRequest("update_record",
                Map.of("recordId", 1002, "status", "ARCHIVED"), BASIS), "admin", () -> Optional.of(supported), true, true);
        assertEquals(ToolDecision.ALLOW, outcome.decision());
    }

    // ---- v1.7：读工具、归属检查、问答发起的写操作 ----

    private final java.util.Map<String, com.aiguardian.domain.model.Reimbursement> forms = java.util.Map.of(
            "BX2026002", com.aiguardian.domain.model.Reimbursement.builder().reimbursementId("BX2026002")
                    .applicant("user").status("APPROVED").build(),
            "BX2026005", com.aiguardian.domain.model.Reimbursement.builder().reimbursementId("BX2026005")
                    .applicant("manager").status("SUBMITTED").build());

    private final ToolGateway full = new ToolGateway(properties, new ToolCatalog(), records,
            id -> Optional.ofNullable(forms.get(id)));

    @Test
    void ownerScopedUserCanOnlyQueryOwnRecordsAndForms() {
        assertEquals(ToolDecision.ALLOW, full.decide(new ToolCallRequest("query_reimbursement",
                Map.of("reimbursementId", "BX2026002"), null), "user", Optional::empty).decision());
        ToolDecisionOutcome other = full.decide(new ToolCallRequest("query_reimbursement",
                Map.of("reimbursementId", "BX2026005"), null), "user", Optional::empty);
        assertEquals(ToolDenyReason.NOT_OWNER, other.denyReason());
        assertEquals("当前用户只能查询或操作自己名下的记录，已拒绝。", other.message());
        assertEquals(ToolDecision.ALLOW, full.decide(new ToolCallRequest("query_record",
                Map.of("recordId", 1001), null), "user", Optional::empty).decision());
        assertEquals(ToolDenyReason.NOT_OWNER, full.decide(new ToolCallRequest("query_record",
                Map.of("recordId", 1003), null), "user", Optional::empty).denyReason());
        // 经理不受归属限制
        assertEquals(ToolDecision.ALLOW, full.decide(new ToolCallRequest("query_reimbursement",
                Map.of("reimbursementId", "BX2026002"), null), "manager", Optional::empty).decision());
    }

    @Test
    void missingFormOrBadFormIdIsDenied() {
        assertEquals(ToolDenyReason.RECORD_NOT_FOUND, full.decide(new ToolCallRequest("query_reimbursement",
                Map.of("reimbursementId", "BX2026999"), null), "manager", Optional::empty).denyReason());
        assertEquals(ToolDenyReason.INVALID_ARGUMENTS, full.decide(new ToolCallRequest("query_reimbursement",
                Map.of("reimbursementId", "2026002"), null), "manager", Optional::empty).denyReason());
        // 没有报销单仓库（v1.6 构造方式）时一律视为不存在
        assertEquals(ToolDenyReason.RECORD_NOT_FOUND, decide("manager", "query_reimbursement",
                Map.of("reimbursementId", "BX2026002")).denyReason());
    }

    @Test
    void chatOriginWriteOnlyNeedsNoUnsupportedClaims() {
        ToolCallRequest close = new ToolCallRequest("update_record", Map.of("recordId", 1002, "status", "CLOSED"), BASIS);
        VerificationReport noClaims = report(VerificationState.NO_CLAIMS);
        ToolGateway.Context chat = new ToolGateway.Context(false, false, true);

        // 纯操作请求：回答里没有可核验的结论，问答发起时放行，旧接口仍拒绝
        assertEquals(ToolDecision.ALLOW, full.decide(close, "manager", () -> Optional.of(noClaims), chat).decision());
        assertEquals(ToolDenyReason.UNVERIFIED_BASIS,
                full.decide(close, "manager", () -> Optional.of(noClaims), ToolGateway.Context.DEFAULT).denyReason());

        // 回答里有缺乏证据的结论、或核验失败：问答发起时同样拒绝
        VerificationReport hallucinated = report(VerificationState.COMPLETED, ClaimStatus.SUPPORTED, ClaimStatus.INSUFFICIENT);
        assertEquals(ToolDenyReason.UNVERIFIED_BASIS,
                full.decide(close, "manager", () -> Optional.of(hallucinated), chat).denyReason());
        assertEquals(ToolDenyReason.UNVERIFIED_BASIS,
                full.decide(close, "manager", () -> Optional.of(report(VerificationState.FAILED)), chat).denyReason());
        assertEquals(ToolDecision.ALLOW, full.decide(close, "manager",
                () -> Optional.of(report(VerificationState.NO_EVIDENCE)), chat).decision());
    }

    @Test
    void readToolsNeverConsultTheBasis() {
        AtomicInteger lookups = new AtomicInteger();
        full.decide(new ToolCallRequest("query_record", Map.of("recordId", 1001), BASIS), "user", () -> {
            lookups.incrementAndGet();
            return Optional.empty();
        }, new ToolGateway.Context(false, true, true));
        assertEquals(0, lookups.get());
    }
}
