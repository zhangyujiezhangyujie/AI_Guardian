package com.aiguardian.domain.injection;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.injection.SemanticInjectionClassifier.Context;
import com.aiguardian.domain.injection.SemanticInjectionClassifier.Result;
import com.aiguardian.domain.injection.SemanticInjectionClassifier.Verdict;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.InjectionFinding;
import com.aiguardian.domain.model.InjectionReport;
import com.aiguardian.domain.model.InjectionSource;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 在问答链路中检测提示词注入（P1 模块 H，契约 v1.6）：检索之后、生成之前执行。
 *
 * <p>每个来源（问题、每个片段）由两层判断，任一层判为注入即算注入：
 * <ol>
 *   <li>规则：{@link InjectionDetector} 命中权重之和 ≥ threshold；</li>
 *   <li>大模型：{@link SemanticInjectionClassifier} 判为注入且置信度 ≥ llm-min-confidence。
 *       调用失败或被跳过时只用规则，问答照常进行。</li>
 * </ol>
 * <ul>
 *   <li>用户问题被判为注入：标记 questionFlagged，生成时追加防注入提醒；不拦截。</li>
 *   <li>片段被判为注入且 quarantine-evidence=true：隔离该片段，不进入生成、核验与引用校验。</li>
 * </ul>
 * 检测到注入的问答再发起写操作时，工具网关会升级为人工审批（契约 7.10 第 4 步）。
 */
@Component
public class PromptInjectionGuard {
    static final String MSG_QUESTION = "问题中疑似包含提示词注入（试图修改规则、冒充身份或绕过审批），已记录到审计；"
            + "回答仍只依据知识库资料，相关写操作需人工审批。";
    static final String MSG_EVIDENCE = "有 %d 个资料片段疑似包含提示词注入，已隔离，未用于生成和核验回答。";
    static final String LLM_RULE_ID = "LLM";

    private final InjectionDetector detector;
    private final SemanticInjectionClassifier classifier;
    private final AiGuardianProperties properties;

    /** 只用规则检测（测试与无模型环境）。 */
    public PromptInjectionGuard(InjectionDetector detector, AiGuardianProperties properties) {
        this(detector, null, properties);
    }

    @Autowired
    public PromptInjectionGuard(InjectionDetector detector, SemanticInjectionClassifier classifier,
                                AiGuardianProperties properties) {
        this.detector = detector;
        this.classifier = classifier;
        this.properties = properties;
    }

    public boolean enabled() {
        return properties.getInjection().isEnabled();
    }

    /** 只用规则检测，不调用大模型。 */
    public Outcome inspect(String question, List<Evidence> evidence) {
        return inspect(null, question, evidence);
    }

    /** enabled=false 时返回 report=null、证据原样返回。context 为 null 时不调用大模型。 */
    public Outcome inspect(Context context, String question, List<Evidence> evidence) {
        if (!enabled()) {
            return new Outcome(null, evidence);
        }
        AiGuardianProperties.Injection config = properties.getInjection();
        double threshold = config.getThreshold();
        Result llm = classify(context, question, evidence);
        List<InjectionFinding> findings = new ArrayList<>();

        Judgement q = judge(question, InjectionSource.QUESTION, null,
                llm.verdicts().get(SemanticInjectionClassifier.QUESTION_ID), findings);

        List<Evidence> safe = new ArrayList<>();
        List<String> quarantined = new ArrayList<>();
        boolean evidenceFlagged = false;
        for (Evidence item : evidence) {
            Judgement j = judge(item.getContent(), InjectionSource.EVIDENCE, item.getEvidenceId(),
                    llm.verdicts().get(item.getEvidenceId()), findings);
            evidenceFlagged |= j.flagged();
            if (j.flagged() && config.isQuarantineEvidence()) {
                quarantined.add(item.getEvidenceId());
            } else {
                safe.add(item);
            }
        }

        boolean detected = q.flagged() || evidenceFlagged;
        InjectionReport report = InjectionReport.builder()
                .detectorName("OK".equals(llm.status()) ? detector.name() + "+llm" : detector.name())
                .llmStatus(llm.status()).threshold(threshold)
                .detected(detected).questionScore(q.score()).questionFlagged(q.flagged())
                .scannedEvidence(evidence.size()).quarantinedEvidenceIds(quarantined).findings(findings)
                .message(message(q.flagged(), quarantined.size(), evidenceFlagged && !config.isQuarantineEvidence()))
                .build();
        return new Outcome(report, safe);
    }

    private Result classify(Context context, String question, List<Evidence> evidence) {
        if (!properties.getInjection().isLlmClassifier() || classifier == null) {
            return Result.of("DISABLED");
        }
        if (context == null) {
            return Result.of("SKIPPED");
        }
        return classifier.classify(context, question, evidence);
    }

    /** 一个来源的判断：规则得分与大模型结论取较高者。 */
    private Judgement judge(String text, InjectionSource source, String evidenceId, Verdict verdict,
                            List<InjectionFinding> findings) {
        double threshold = properties.getInjection().getThreshold();
        List<InjectionFinding> hits = detector.scan(text);
        for (InjectionFinding hit : hits) {
            hit.setSource(source);
            hit.setEvidenceId(evidenceId);
        }
        findings.addAll(hits);
        double ruleScore = InjectionDetector.score(hits);
        boolean flagged = !hits.isEmpty() && ruleScore >= threshold;
        double score = ruleScore;

        if (verdict != null && verdict.injection()) {
            findings.add(InjectionFinding.builder().source(source).evidenceId(evidenceId).ruleId(LLM_RULE_ID)
                    .category(verdict.category()).weight(verdict.confidence()).matchedText(verdict.reason()).build());
            if (verdict.confidence() >= properties.getInjection().getLlmMinConfidence()) {
                flagged = true;
                score = Math.max(score, verdict.confidence());
            }
        }
        return new Judgement(flagged, score);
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

    private record Judgement(boolean flagged, double score) {
    }

    /** @param safeEvidence 去掉隔离片段后的证据，顺序与原列表一致 */
    public record Outcome(InjectionReport report, List<Evidence> safeEvidence) {
    }
}
