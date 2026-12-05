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
}
