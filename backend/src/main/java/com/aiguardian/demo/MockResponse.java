package com.aiguardian.demo;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 模拟模型的单次响应（契约 10.3）。
 *
 * <p>type：TEXT / TIMEOUT / API_ERROR / EMPTY / TOOL_CALLS（v1.7）；content 用于 TEXT，TOOL_CALLS 时可空；
 * toolCalls 仅 TOOL_CALLS 使用；delayMs 可空。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MockResponse {
    private String type;
    private String content;
    private Long delayMs;
    /** v1.7：type=TOOL_CALLS 时模型提出的工具调用，按顺序给出。 */
    private List<MockToolCall> toolCalls;
}
