package com.aiguardian.audit;

import com.aiguardian.common.BusinessException;
import com.aiguardian.common.ErrorCode;
import com.aiguardian.domain.model.AuditEventType;
import com.aiguardian.domain.model.VerificationReport;
import com.aiguardian.domain.tool.ToolBasisLookup;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 通过审计查询读取依据报告（契约 7.10）。生成失败的记录没有核验报告，视为不存在。 */
@Component
@Profile("!stub")
public class AuditToolBasisLookup implements ToolBasisLookup {

    private final AuditQueryService audit;

    public AuditToolBasisLookup(AuditQueryService audit) {
        this.audit = audit;
    }

    @Override
    public Optional<VerificationReport> find(String requestId) {
        try {
            return Optional.ofNullable(audit.findByRequestId(requestId).verification());
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.AUDIT_NOT_FOUND) {
                return Optional.empty();
            }
            throw e;
        }
    }

    /** v1.6：读取该请求的 INJECTION_CHECKED 事件，detected=true 即为疑似注入。 */
    @Override
    public boolean injectionSuspected(String requestId) {
        if (requestId == null) {
            return false;
        }
        try {
            return audit.findByRequestId(requestId).events().stream()
                    .filter(event -> event.getEventType() == AuditEventType.INJECTION_CHECKED)
                    .anyMatch(event -> event.getDetail() != null
                            && Boolean.TRUE.equals(event.getDetail().get("detected")));
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.AUDIT_NOT_FOUND) {
                return false;
            }
            throw e;
        }
    }

    /** v1.7：查找该 toolCallId 的 TOOL_CALL_REQUESTED 事件，detail.source=CHAT 即为问答中发起。 */
    @Override
    public boolean chatOrigin(String requestId, String toolCallId) {
        if (requestId == null || toolCallId == null) {
            return false;
        }
        try {
            return audit.findByRequestId(requestId).events().stream()
                    .filter(event -> event.getEventType() == AuditEventType.TOOL_CALL_REQUESTED)
                    .map(event -> event.getDetail())
                    .anyMatch(detail -> detail != null && toolCallId.equals(detail.get("toolCallId"))
                            && "CHAT".equals(detail.get("source")));
        } catch (BusinessException e) {
            if (e.getErrorCode() == ErrorCode.AUDIT_NOT_FOUND) {
                return false;
            }
            throw e;
        }
    }
}
