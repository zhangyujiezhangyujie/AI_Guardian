package com.aiguardian.demo;

import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** v1.7：模拟模型在 TOOL_CALLS 响应中提出的一次工具调用（契约 10.3）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MockToolCall {
    private String toolName;
    private Map<String, Object> arguments;
}
