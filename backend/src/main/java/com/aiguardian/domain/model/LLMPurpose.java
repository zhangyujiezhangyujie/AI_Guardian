package com.aiguardian.domain.model;

public enum LLMPurpose {
    GENERATE_ANSWER,
    VERIFY_CLAIMS,
    CLASSIFY_INJECTION  // P1 v1.6：大模型判断问题和片段是否为提示词注入
}
