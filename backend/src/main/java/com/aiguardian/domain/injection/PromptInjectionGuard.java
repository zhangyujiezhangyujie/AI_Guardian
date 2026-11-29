package com.aiguardian.domain.injection;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.InjectionFinding;
import com.aiguardian.domain.model.InjectionReport;
import com.aiguardian.domain.model.InjectionSource;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * 在问答链路中检测提示词注入（P1 模块 H，契约 v1.6）：检索之后、生成之前执行。
 *
 * <ul>
 *   <li>用户问题得分 ≥ 阈值：标记 questionFlagged，生成时追加防注入提醒；不拦截。</li>
 *   <li>片段得分 ≥ 阈值且 quarantine-evidence=true：隔离该片段，不进入生成、核验与引用校验。</li>
 * </ul>
 * 检测到注入的问答再发起写操作时，工具网关会升级为人工审批（契约 7.10 第 4 步）。
 */
@Component
public class PromptInjectionGuard {
    static final String MSG_QUESTION = "问题中疑似包含提示词注入（试图修改规则、冒充身份或绕过审批），已记录到审计；"
            + "回答仍只依据知识库资料，相关写操作需人工审批。";
    static final String MSG_EVIDENCE = "有 %d 个资料片段疑似包含提示词注入，已隔离，未用于生成和核验回答。";

    private final InjectionDetector detector;
    private final AiGuardianProperties properties;

    public PromptInjectionGuard(InjectionDetector detector, AiGuardianProperties properties) {
        this.detector = detector;
        this.properties = properties;
    }

    public boolean enabled() {
        return properties.getInjection().isEnabled();
    }

    /** enabled=false 时返回 report=null、证据原样返回。 */
    public Outcome inspect(String question, List<Evidence> evidence) {
        if (!enabled()) {
            return new Outcome(null, evidence);
        }
        double threshold = properties.getInjection().getThreshold();
        boolean quarantine = properties.getInjection().isQuarantineEvidence();
        List<InjectionFinding> findings = new ArrayList<>();

        List<InjectionFinding> questionHits = tag(detector.scan(question), InjectionSource.QUESTION, null);
        findings.addAll(questionHits);
        double questionScore = InjectionDetector.score(questionHits);
        boolean questionFlagged = !questionHits.isEmpty() && questionScore >= threshold;

        List<Evidence> safe = new ArrayList<>();
        List<String> quarantined = new ArrayList<>();
        boolean evidenceFlagged = false;
        for (Evidence item : evidence) {
            List<InjectionFinding> hits = tag(detector.scan(item.getContent()), InjectionSource.EVIDENCE,
                    item.getEvidenceId());
            findings.addAll(hits);
            boolean flagged = !hits.isEmpty() && InjectionDetector.score(hits) >= threshold;
            evidenceFlagged |= flagged;
            if (flagged && quarantine) {
                quarantined.add(item.getEvidenceId());
            } else {
                safe.add(item);
            }
        }

        boolean detected = questionFlagged || evidenceFlagged;
        InjectionReport report = InjectionReport.builder().detectorName(detector.name()).threshold(threshold)
                .detected(detected).questionScore(questionScore).questionFlagged(questionFlagged)
                .scannedEvidence(evidence.size()).quarantinedEvidenceIds(quarantined).findings(findings)
                .message(message(questionFlagged, quarantined.size(), evidenceFlagged && !quarantine))
                .build();
        return new Outcome(report, safe);
    }

    private static String message(boolean questionFlagged, int quarantinedCount, boolean evidenceKept) {
        List<String> parts = new ArrayList<>();
        if (questionFlagged) {
            parts.add(MSG_QUESTION);
        }
        if (quarantinedCount > 0) {
            parts.add(MSG_EVIDENCE.formatted(quarantinedCount));
        }
        if (evidenceKept) {
            parts.add("部分资料片段疑似包含提示词注入，已记录到审计。");
        }
        return parts.isEmpty() ? null : String.join("", parts);
    }

    private static List<InjectionFinding> tag(List<InjectionFinding> hits, InjectionSource source, String evidenceId) {
        for (InjectionFinding hit : hits) {
            hit.setSource(source);
            hit.setEvidenceId(evidenceId);
        }
        return hits;
    }

    /** @param safeEvidence 去掉隔离片段后的证据，顺序与原列表一致 */
    public record Outcome(InjectionReport report, List<Evidence> safeEvidence) {
    }
}
