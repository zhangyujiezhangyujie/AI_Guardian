package com.aiguardian.domain.tool;

import com.aiguardian.domain.model.Reimbursement;
import java.util.Optional;

/** v1.7：模拟报销单仓库（契约 9：mock_reimbursement）。接口在 domain，JDBC 实现在 infrastructure/persistence。 */
public interface ReimbursementRepository {

    /** 按报销单号查询；不存在返回 empty。 */
    Optional<Reimbursement> findById(String reimbursementId);
}
