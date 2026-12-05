package com.aiguardian.domain.tool;

/**
 * 通过 ToolCatalog 校验后的工具参数。未用到的字段为 null。
 * v1.7：增加 reimbursementId（query_reimbursement）。
 */
public record ToolArguments(String keyword, Long recordId, String status, String reimbursementId) {

    /** v1.6 前的三字段形式。 */
    public ToolArguments(String keyword, Long recordId, String status) {
        this(keyword, recordId, status, null);
    }
}
