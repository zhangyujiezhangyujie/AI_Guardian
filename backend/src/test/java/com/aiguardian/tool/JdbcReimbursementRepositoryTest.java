package com.aiguardian.tool;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiguardian.infrastructure.persistence.JdbcReimbursementRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

/** v1.7：db/init.sql 与重置脚本中的模拟报销单（契约第 9 章）。 */
class JdbcReimbursementRepositoryTest {

    @Test
    void initSqlSeedsSixFormsAndResetIsRepeatable() {
        JdbcTemplate jdbc = H2MockBusinessDatabase.create();
        JdbcReimbursementRepository repository = new JdbcReimbursementRepository(jdbc);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mock_reimbursement", Integer.class)).isEqualTo(6);
        var form = repository.findById("BX2026002").orElseThrow();
        assertThat(form.getApplicant()).isEqualTo("user");
        assertThat(form.getAmount()).isEqualByComparingTo(new BigDecimal("1860.00"));
        assertThat(form.getStatus()).isEqualTo("APPROVED");
        assertThat(form.getCurrentHandler()).isEqualTo("finance");
        assertThat(form.getSubmittedAt()).startsWith("2026-11-18T14:20");
        assertThat(repository.findById("BX2026001").orElseThrow().getCurrentHandler()).isNull();
        assertThat(repository.findById("BX2026999")).isEmpty();

        H2MockBusinessDatabase.reset(jdbc);
        H2MockBusinessDatabase.reset(jdbc);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM mock_reimbursement", Integer.class)).isEqualTo(6);
    }
}
