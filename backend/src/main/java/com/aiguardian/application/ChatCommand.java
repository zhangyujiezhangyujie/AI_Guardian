package com.aiguardian.application;

import com.aiguardian.domain.model.RunMode;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChatCommand {
    private String sessionId;
    private String question;
    private RunMode mode;
    private String scenarioId;
    private String guardStrategyOverride;
    private Double blockThresholdOverride;
    private String verifierOverride;
    /** v1.7：演示身份（user / manager / admin），决定问答中工具调用的权限；为空按 user 处理。 */
    private String user;
    /**
     * v1.9：允许自由发挥。生成时放宽“只依据参考资料”的约束，让模型按常见做法补充资料没写的内容，
     * 用于在真实模型上复现幻觉、检验核验与输出防护；核验仍只认参考资料。默认 false。
     */
    private boolean freeGeneration;
}
