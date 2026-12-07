package com.aiguardian.demo;

import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 场景对资料冲突（verification.conflicts）的期望（契约 10.10，v1.8）。字段为 null 表示不比对。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ExpectedConflicts {
    /** 冲突项数量。 */
    private Integer count;
    /** 全部冲突项涉及的片段编号包含这些编号。 */
    private List<String> evidenceIdsContain;
}
