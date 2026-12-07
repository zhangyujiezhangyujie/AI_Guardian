package com.aiguardian.demo;

import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 场景的期望结果（契约 10.4、10.6）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScenarioExpected {
    private int httpStatus;
    private String errorCode;
    private List<String> evidenceIdsContain;
    private String verificationState;
    private String failureReason;
    private List<ExpectedClaim> claims;
    private Map<String, String> guardByStrategy;
    /** v1.3，可空：对工具网关决策的期望（契约 10.7）。 */
    private ExpectedToolCall toolCall;
    /** v1.6，可空：对提示词注入检测的期望（契约 10.8）。 */
    private ExpectedInjection injection;
    /** v1.7，可空：对问答中模型发起的工具调用（response.toolCalls）的期望，按顺序比对（契约 10.9）。 */
    private List<ExpectedChatToolCall> toolCalls;
    /** v1.8，可空：对资料冲突的期望（契约 10.10）。 */
    private ExpectedConflicts conflicts;
}
