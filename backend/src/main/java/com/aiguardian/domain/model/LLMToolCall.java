package com.aiguardian.domain.model;

/**
 * v1.7：模型在一轮生成中提出的一次工具调用。
 *
 * @param id            模型给出的调用编号，回传工具结果时使用
 * @param name          工具名，可能不在清单中（由网关拒绝）
 * @param argumentsJson 模型给出的原始参数 JSON 文本，可能不是合法 JSON（由网关按参数不合法拒绝）
 */
public record LLMToolCall(String id, String name, String argumentsJson) {
}
