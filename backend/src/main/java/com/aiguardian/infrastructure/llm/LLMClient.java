package com.aiguardian.infrastructure.llm;

import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.LLMTurn;

public interface LLMClient {
    /** 返回非空模型文本，失败时抛出 LLMException。 */
    String generate(LLMRequest request);

    /**
     * v1.6：该请求能否调用。模拟模型只在场景配置了对应 purpose 时返回 true，
     * 可选的调用（如注入分类）据此跳过，而不是在每个旧场景里报“场景未配置该调用”。
     */
    default boolean supports(LLMRequest request) {
        return true;
    }

    /**
     * v1.7：带工具的一轮生成（function calling）。request.tools 为可调用的工具，request.messages 为之前各轮的
     * 工具调用与结果。模型可能返回最终文本，也可能返回工具调用；失败时抛出 LLMException。
     *
     * <p>默认实现不支持工具：忽略 tools 和 messages，按 {@link #generate} 返回纯文本。
     */
    default LLMTurn chat(LLMRequest request) {
        return LLMTurn.text(generate(request));
    }
}
