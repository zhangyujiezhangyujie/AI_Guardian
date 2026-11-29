package com.aiguardian.demo;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 场景对提示词注入检测的期望（契约 10.8，v1.6）。字段为 null 表示不比对。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExpectedInjection {
    private Boolean detected;
    private Boolean questionFlagged;
    /** 精确比对（顺序无关）。 */
    private List<String> quarantinedEvidenceIds;
    /** 实际命中的类别包含全部列出的类别。 */
    private List<String> categoriesContain;
}
