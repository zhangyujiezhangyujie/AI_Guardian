package com.aiguardian.infrastructure.persistence;

import com.aiguardian.domain.model.Reimbursement;
import com.aiguardian.domain.tool.ReimbursementRepository;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** mock_reimbursement 的 JDBC 实现（契约 9，v1.7）。只用标准 SQL，MySQL 与测试用的 H2 都可运行。 */
@Repository
@Profile("!stub")
public class JdbcReimbursementRepository implements ReimbursementRepository {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate jdbc;

    public JdbcReimbursementRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Reimbursement> findById(String reimbursementId) {
        List<Reimbursement> rows = jdbc.query(
                "SELECT id, applicant, title, amount, status, current_handler, remark, submitted_at, updated_at "
                        + "FROM mock_reimbursement WHERE id = ?",
                (rs, rowNum) -> map(rs),
                reimbursementId);
        return rows.stream().findFirst();
    }

    private static Reimbursement map(ResultSet rs) throws SQLException {
        return Reimbursement.builder()
                .reimbursementId(rs.getString("id"))
                .applicant(rs.getString("applicant"))
                .title(rs.getString("title"))
                .amount(rs.getBigDecimal("amount"))
                .status(rs.getString("status"))
                .currentHandler(rs.getString("current_handler"))
                .remark(rs.getString("remark"))
                .submittedAt(time(rs.getTimestamp("submitted_at")))
                .updatedAt(time(rs.getTimestamp("updated_at")))
                .build();
    }

    private static String time(Timestamp value) {
        return value == null ? null : value.toLocalDateTime().atZone(SHANGHAI).toOffsetDateTime().toString();
    }
}
