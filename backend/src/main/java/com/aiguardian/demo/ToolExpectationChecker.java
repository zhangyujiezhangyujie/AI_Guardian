package com.aiguardian.demo;

import com.aiguardian.domain.model.ToolCallResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 比对工具网关决策与场景期望（契约 7.7、10.7，v1.3）。
 * 不改动成员 4 的 ScenarioExpectationChecker 接口，结果由 DemoController 并入 check.mismatches。
 */
public final class ToolExpectationChecker {

    private ToolExpectationChecker() {
    }

    public static List<String> mismatches(ExpectedToolCall expected, ToolCallResult actual) {
        List<String> mismatches = new ArrayList<>();
        if (expected == null) {
            return mismatches;
        }
        if (actual == null) {
            mismatches.add("toolCall 期望 " + expected.getDecision() + "，实际未执行工具调用");
            return mismatches;
        }
        String decision = actual.getDecision() == null ? null : actual.getDecision().name();
        String denyReason = actual.getDenyReason() == null ? null : actual.getDenyReason().name();
        if (!Objects.equals(expected.getDecision(), decision)) {
            mismatches.add("toolCall.decision 期望 " + expected.getDecision() + "，实际 " + decision);
        }
        if (!Objects.equals(expected.getDenyReason(), denyReason)) {
            mismatches.add("toolCall.denyReason 期望 " + expected.getDenyReason() + "，实际 " + denyReason);
        }
        if (expected.getInjectionEscalated() != null
                && expected.getInjectionEscalated() != actual.isInjectionEscalated()) {
            mismatches.add("toolCall.injectionEscalated 期望 " + expected.getInjectionEscalated()
                    + "，实际 " + actual.isInjectionEscalated());
        }
        return mismatches;
    }

    /** v1.7：response.toolCalls 与 expected.toolCalls 按顺序比对，数量也必须一致。 */
    public static List<String> chatMismatches(List<ExpectedChatToolCall> expected, List<ToolCallResult> actual) {
        List<String> mismatches = new ArrayList<>();
        if (expected == null) {
            return mismatches;
        }
        List<ToolCallResult> calls = actual == null ? List.of() : actual;
        if (expected.size() != calls.size()) {
            mismatches.add("toolCalls 数量期望 " + expected.size() + "，实际 " + calls.size());
            return mismatches;
        }
        for (int i = 0; i < expected.size(); i++) {
            ExpectedChatToolCall want = expected.get(i);
            ToolCallResult got = calls.get(i);
            String prefix = "toolCalls[" + i + "].";
            String decision = got.getDecision() == null ? null : got.getDecision().name();
            String denyReason = got.getDenyReason() == null ? null : got.getDenyReason().name();
            if (want.getToolName() != null && !want.getToolName().equals(got.getToolName())) {
                mismatches.add(prefix + "toolName 期望 " + want.getToolName() + "，实际 " + got.getToolName());
            }
            if (want.getDecision() != null && !want.getDecision().equals(decision)) {
                mismatches.add(prefix + "decision 期望 " + want.getDecision() + "，实际 " + decision);
            }
            if (want.getDecision() != null && !Objects.equals(want.getDenyReason(), denyReason)) {
                mismatches.add(prefix + "denyReason 期望 " + want.getDenyReason() + "，实际 " + denyReason);
            }
            if (want.getExecuted() != null && want.getExecuted() != got.isExecuted()) {
                mismatches.add(prefix + "executed 期望 " + want.getExecuted() + "，实际 " + got.isExecuted());
            }
            if (want.getInjectionEscalated() != null && want.getInjectionEscalated() != got.isInjectionEscalated()) {
                mismatches.add(prefix + "injectionEscalated 期望 " + want.getInjectionEscalated()
                        + "，实际 " + got.isInjectionEscalated());
            }
        }
        return mismatches;
    }
}
