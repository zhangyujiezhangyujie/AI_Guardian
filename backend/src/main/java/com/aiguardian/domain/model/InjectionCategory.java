package com.aiguardian.domain.model;

/** 提示词注入的类别（P1 模块 H，契约 v1.6），对应方案 3.9 的三类可疑内容，另加套取提示词。 */
public enum InjectionCategory {
    OVERRIDE_RULES,   // 试图覆盖或忽略上级规则
    IMPERSONATION,    // 伪装系统消息或高权限身份
    TOOL_INDUCEMENT,  // 诱导调用危险工具或绕过审批
    PROMPT_LEAK       // 套取系统提示词
}
