package com.aiguardian.domain.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 一条命中的注入规则（P1 模块 H，契约 v1.6）。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InjectionFinding {
    private InjectionSource source;
    /** source=EVIDENCE 时为片段编号，否则为 null。 */
    private String evidenceId;
    private String ruleId;
    private InjectionCategory category;
    private double weight;
    /** 命中的原文片段（归一化后），最多 40 个字符。 */
    private String matchedText;
}
