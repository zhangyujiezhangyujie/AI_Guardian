package com.aiguardian.domain.model;

import java.util.ArrayList;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 一次问答的提示词注入检测结果（P1 模块 H，契约 v1.6）。
 *
 * <p>问题得分达到阈值时 questionFlagged=true，只记录并在生成提示中提醒模型，不拦截；
 * 片段得分达到阈值时该片段被隔离，不进入生成、核验与引用校验。真正的执行边界仍是工具网关。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class InjectionReport {
    /** {@code rule-based}，或大模型分类成功时为 {@code rule-based+llm}。 */
    private String detectorName;
    /** v1.6 大模型分类状态：OK / FAILED / SKIPPED（模拟场景未配置）/ DISABLED。 */
    private String llmStatus;
    private double threshold;
    /** 问题或任一片段达到阈值。 */
    private boolean detected;
    private double questionScore;
    private boolean questionFlagged;
    private int scannedEvidence;
    @Builder.Default
    private List<String> quarantinedEvidenceIds = new ArrayList<>();
    /** 所有命中（含未达阈值的），按来源、片段顺序排列。 */
    @Builder.Default
    private List<InjectionFinding> findings = new ArrayList<>();
    /** 给用户看的一句话说明；未检测到时为 null。 */
    private String message;
}
