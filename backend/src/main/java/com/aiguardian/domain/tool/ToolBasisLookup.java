package com.aiguardian.domain.tool;

import com.aiguardian.domain.model.VerificationReport;
import java.util.Optional;

/** 按 requestId 查询工具调用所依据的核验报告（未遮蔽）；不存在返回 empty（契约 7.10 第 5 步）。 */
public interface ToolBasisLookup {
    Optional<VerificationReport> find(String requestId);

    /** v1.6：该问答是否被判为疑似提示词注入；记录不存在或未检测时为 false。 */
    default boolean injectionSuspected(String requestId) {
        return false;
    }

    /**
     * v1.7：该工具调用是否由问答中的模型发起（TOOL_CALL_REQUESTED 的 detail.source=CHAT）。
     * 审批通过后的重新检查据此沿用问答发起时的依据规则。
     */
    default boolean chatOrigin(String requestId, String toolCallId) {
        return false;
    }
}
