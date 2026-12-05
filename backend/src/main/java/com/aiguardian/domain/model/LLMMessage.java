package com.aiguardian.domain.model;

import java.util.List;

/**
 * v1.7：多轮工具调用时追加在 system、user 之后的消息。
 *
 * <ul>
 *   <li>role=assistant：模型上一轮的输出，toolCalls 为它提出的调用；</li>
 *   <li>role=tool：系统回传的工具结果，toolCallId 对应调用编号。</li>
 * </ul>
 */
public record LLMMessage(String role, String content, List<LLMToolCall> toolCalls, String toolCallId) {

    public static LLMMessage assistant(String content, List<LLMToolCall> toolCalls) {
        return new LLMMessage("assistant", content == null ? "" : content, List.copyOf(toolCalls), null);
    }

    public static LLMMessage tool(String toolCallId, String content) {
        return new LLMMessage("tool", content, List.of(), toolCallId);
    }
}
