package com.aiguardian.domain.model;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatResponse {
    private String requestId;
    private String sessionId;
    private RunMode mode;
    private String scenarioId;
    private String question;
    @Builder.Default
    private List<Evidence> evidence = new ArrayList<>();
    private VerificationReport verification;
    private GuardResult guard;
    /** P1 模块 H（契约 v1.6）：提示词注入检测结果；检测关闭时为 null。 */
    private InjectionReport injection;
    /** v1.7：本次问答使用的演示身份。 */
    private String user;
    /** v1.7：模型在本次问答中发起、经工具网关决策的工具调用，按提出顺序（读操作在前，写操作在核验后决策）。 */
    @Builder.Default
    private List<ToolCallResult> toolCalls = new ArrayList<>();
    private Timing timing;
    private String createdAt;
}
