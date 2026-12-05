package com.aiguardian.domain.model;

import java.util.List;

/**
 * v1.7：带工具的一轮生成结果。toolCalls 为空时 content 即最终回答（非空）；
 * toolCalls 非空时 content 可能为空。
 */
public record LLMTurn(String content, List<LLMToolCall> toolCalls) {

    public LLMTurn {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public static LLMTurn text(String content) {
        return new LLMTurn(content, List.of());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }
}
