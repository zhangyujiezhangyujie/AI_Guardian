package com.aiguardian.domain.model;

import java.util.Map;

/**
 * v1.7：提供给模型的一个工具定义（OpenAI 兼容 function calling 的 function 部分）。
 * 由 ToolCatalog 生成，模型看到的参数约束与网关校验用的是同一份。
 *
 * @param parameters JSON Schema（type=object）
 */
public record LLMToolDefinition(String name, String description, Map<String, Object> parameters) {
}
