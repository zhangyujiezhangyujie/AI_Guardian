package com.aiguardian.domain.model;

import java.math.BigDecimal;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** v1.7：模拟报销单，对应表 mock_reimbursement（契约 3.11、9，P1）。只读，供 query_reimbursement 查询。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Reimbursement {
    private String reimbursementId;
    /** 申请人，取值为演示用户（user / manager / admin）。 */
    private String applicant;
    private String title;
    private BigDecimal amount;
    /** SUBMITTED 待部门经理审批 / APPROVED 已审批待打款 / PAID 已打款 / REJECTED 已退回。 */
    private String status;
    /** 当前处理人；办结后为 null。 */
    private String currentHandler;
    private String remark;
    private String submittedAt;
    private String updatedAt;
}
