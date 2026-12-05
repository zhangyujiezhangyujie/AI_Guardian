package com.aiguardian.domain.model;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LLMRequest {
    private String requestId;
    private RunMode mode;
    private String scenarioId;
    private LLMPurpose purpose;
    private int attempt;
    private String systemPrompt;
    private String userPrompt;
    private double temperature;
    private boolean jsonMode;
    private long timeoutMs;
    /** v1.7：可调用的工具；为空表示本轮不提供工具。只有 {@code LLMClient.chat} 使用。 */
    private List<LLMToolDefinition> tools;
    /** v1.7：追加在 system、user 之后的多轮消息（模型的工具调用与工具结果）。 */
    private List<LLMMessage> messages;
    /** v1.7：工具调用的第几轮生成，从 1 开始；模拟模型据此选择第几条响应。0 表示未使用。 */
    private int round;
}
