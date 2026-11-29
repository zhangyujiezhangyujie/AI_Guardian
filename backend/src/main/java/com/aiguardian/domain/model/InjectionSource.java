package com.aiguardian.domain.model;

/** 被检测文本的来源（P1 模块 H，契约 v1.6）。 */
public enum InjectionSource {
    QUESTION,  // 用户问题
    EVIDENCE   // 检索到的知识库片段（含上传文档）
}
