package com.aiguardian.infrastructure.llm;

import com.aiguardian.domain.model.LLMRequest;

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
}
