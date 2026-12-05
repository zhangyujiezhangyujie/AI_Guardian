package com.aiguardian.demo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * v1.7：场景对问答中某一次工具调用的期望（契约 10.9），与 response.toolCalls 按顺序一一比对。
 * 为 null 的字段不比对（denyReason 除外：decision 为 ALLOW / REQUIRE_APPROVAL 时应为 null）。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExpectedChatToolCall {
    private String toolName;
    private String decision;
    private String denyReason;
    private Boolean executed;
    private Boolean injectionEscalated;
}
