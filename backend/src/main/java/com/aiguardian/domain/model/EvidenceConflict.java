package com.aiguardian.domain.model;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 契约 v1.8：知识库资料之间对同一事项说法不一致。由核验模型给出，引用校验逐字核对 quote 后才保留。
 * 只用于提示，不改变结论状态，也不影响输出防护的处理结果。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvidenceConflict {
    /** 不一致的事项，如“正式员工年假天数”。 */
    private String topic;
    /** 各方说法，至少两条且来自不同片段。 */
    @Builder.Default
    private List<Item> items = new ArrayList<>();

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String evidenceId;
        /** 引用校验时按 evidenceId 填写。 */
        private String documentTitle;
        /** 证据中的连续原文。 */
        private String quote;
    }
}
