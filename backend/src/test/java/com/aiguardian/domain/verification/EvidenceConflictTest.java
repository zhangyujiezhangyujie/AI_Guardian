package com.aiguardian.domain.verification;

import static org.assertj.core.api.Assertions.assertThat;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.ClaimStatus;
import com.aiguardian.domain.model.ClaimVerification;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.EvidenceConflict;
import com.aiguardian.domain.model.VerificationReport;
import com.aiguardian.domain.model.VerificationState;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 契约 v1.8：核验返回的资料冲突要经过结构过滤和逐字引用校验。 */
class EvidenceConflictTest {
    private final ObjectMapper json = new ObjectMapper();

    private static final List<Evidence> EVIDENCE = List.of(
            Evidence.builder().evidenceId("doc001_chunk02").documentTitle("员工手册")
                    .content("正式员工每年享有15天带薪年假，试用期员工不享有年假。").build(),
            Evidence.builder().evidenceId("up002_chunk01").documentTitle("年假补充说明")
                    .content("员工每年享有 5 天带薪年假。").build());

    @Test
    void parsesOnlyWellFormedConflicts() throws Exception {
        var parsed = LLMBatchClaimVerifier.conflicts(json.readTree("""
                [{"topic":"年假天数","items":[{"evidenceId":"doc001_chunk02","quote":"正式员工每年享有15天带薪年假"},
                                            {"evidenceId":"up002_chunk01","quote":"员工每年享有5天带薪年假"}]},
                 {"topic":"只有一方","items":[{"evidenceId":"doc001_chunk02","quote":"试用期员工不享有年假"}]},
                 {"topic":"","items":[]},
                 "not an object"]
                """));
        assertThat(parsed).hasSize(1);
        assertThat(parsed.get(0).getTopic()).isEqualTo("年假天数");
        assertThat(LLMBatchClaimVerifier.conflicts(null)).isEmpty();
        assertThat(LLMBatchClaimVerifier.conflicts(json.readTree("{\"a\":1}"))).isEmpty();
    }

    @Test
    void validatorKeepsVerifiedConflictsAndFillsDocumentTitle() {
        var real = conflict("年假天数", "doc001_chunk02", "正式员工每年享有15天带薪年假", "up002_chunk01", "员工每年享有5天带薪年假");
        var invented = conflict("年假天数", "doc001_chunk02", "正式员工每年享有20天带薪年假", "up002_chunk01", "员工每年享有5天带薪年假");
        var outside = conflict("年假天数", "doc001_chunk02", "正式员工每年享有15天带薪年假", "doc999_chunk01", "员工每年享有10天带薪年假");
        var report = VerificationReport.builder().answer("正式员工每年享有15天带薪年假。")
                .verificationState(VerificationState.COMPLETED)
                .claims(new ArrayList<>(List.of(ClaimVerification.builder().claimId("c1")
                        .originalText("正式员工每年享有15天带薪年假").status(ClaimStatus.SUPPORTED).modelSupported(true)
                        .evidenceId("doc001_chunk02").quote("正式员工每年享有15天带薪年假").build())))
                .conflicts(new ArrayList<>(List.of(real, invented, outside))).build();

        new ExactQuoteCitationValidator(new AiGuardianProperties()).validate(report, EVIDENCE);

        assertThat(report.getConflicts()).hasSize(1);
        assertThat(report.getConflicts().get(0).getItems()).extracting(EvidenceConflict.Item::getDocumentTitle)
                .containsExactly("员工手册", "年假补充说明");
        assertThat(report.getSupportedClaims()).isEqualTo(1);
    }

    private static EvidenceConflict conflict(String topic, String id1, String quote1, String id2, String quote2) {
        return EvidenceConflict.builder().topic(topic).items(new ArrayList<>(List.of(
                EvidenceConflict.Item.builder().evidenceId(id1).quote(quote1).build(),
                EvidenceConflict.Item.builder().evidenceId(id2).quote(quote2).build()))).build();
    }
}
