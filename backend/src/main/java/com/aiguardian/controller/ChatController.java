package com.aiguardian.controller;

import com.aiguardian.application.ChatCommand;
import com.aiguardian.application.ChatOrchestrator;
import com.aiguardian.common.BusinessException;
import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.guard.OutputGuardRegistry;
import com.aiguardian.domain.model.ChatResponse;
import com.aiguardian.domain.model.RunMode;
import com.aiguardian.domain.verification.ClaimVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
@RequiredArgsConstructor
public class ChatController {
    private static final Pattern SESSION_ID = Pattern.compile("^ses_[0-9a-f]{12}$");
    /** v1.9：测试选项字段（契约 7.1），只对本次提问生效，值为 null 视为未传。 */
    static final Set<String> TEST_OPTION_FIELDS = Set.of("guardStrategy", "blockThreshold", "verifier", "freeGeneration");
    private static final Set<String> BASE_FIELDS = Set.of("question", "sessionId");

    private final ChatOrchestrator orchestrator;
    private final AiGuardianProperties properties;
    private final OutputGuardRegistry guards;
    private final List<ClaimVerifier> verifiers;

    /**
     * v1.7：可选请求头 X-Demo-User（user / manager / admin，默认 user）决定问答中工具调用的权限。
     * 仅用于演示，不是真实身份认证。
     */
    @PostMapping(path = "/api/chat", consumes = APPLICATION_JSON_VALUE, produces = APPLICATION_JSON_VALUE)
    public ChatResponse chat(@RequestHeader(value = ToolController.USER_HEADER, required = false) String user,
                             @RequestBody JsonNode body) {
        if (user != null && !properties.getToolGateway().getRoles().containsKey(user)) {
            throw BusinessException.invalidRequest("请求头 X-Demo-User 必须为 " + String.join("、",
                    properties.getToolGateway().getRoles().keySet().stream().sorted().toList()) + " 之一。");
        }
        if (!body.isObject()) {
            throw BusinessException.invalidRequest("请求体必须为 JSON 对象。");
        }
        for (Iterator<String> names = body.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!BASE_FIELDS.contains(name) && !TEST_OPTION_FIELDS.contains(name)) {
                throw BusinessException.invalidRequest(
                        "只允许 question、sessionId 和测试选项 guardStrategy、blockThreshold、verifier、freeGeneration 字段。");
            }
        }
        String question = body.path("question").isTextual() ? body.get("question").textValue().strip() : "";
        if (question.isEmpty() || question.length() > 500) {
            throw BusinessException.invalidRequest("question 去除首尾空白后的长度必须为 1 到 500。");
        }
        JsonNode session = body.get("sessionId");
        String sessionId = null;
        if (session != null && !session.isNull()) {
            if (!session.isTextual() || !SESSION_ID.matcher(session.textValue()).matches()) {
                throw BusinessException.invalidRequest("sessionId 格式无效。");
            }
            sessionId = session.textValue();
        }
        ChatCommand.ChatCommandBuilder command = ChatCommand.builder().question(question).sessionId(sessionId)
                .mode(RunMode.REAL).user(user);
        applyTestOptions(body, command);
        return orchestrator.handle(command.build());
    }

    /** v1.9：校验并带上测试选项；配置关闭时传了任何一项（非 null）都返回 400。 */
    private void applyTestOptions(JsonNode body, ChatCommand.ChatCommandBuilder command) {
        boolean present = TEST_OPTION_FIELDS.stream().anyMatch(name -> body.hasNonNull(name));
        if (!present) {
            return;
        }
        if (!properties.getChat().isTestOptionsEnabled()) {
            throw BusinessException.invalidRequest("测试选项已关闭（aiguardian.chat.test-options-enabled=false）。");
        }
        JsonNode strategy = body.get("guardStrategy");
        if (strategy != null && !strategy.isNull()) {
            if (!strategy.isTextual() || !guards.availableStrategies().contains(strategy.textValue())) {
                throw BusinessException.invalidRequest("guardStrategy 必须为 "
                        + String.join("、", guards.availableStrategies()) + " 之一。");
            }
            command.guardStrategyOverride(strategy.textValue());
        }
        JsonNode threshold = body.get("blockThreshold");
        if (threshold != null && !threshold.isNull()) {
            double value = threshold.isNumber() ? threshold.doubleValue() : Double.NaN;
            if (!Double.isFinite(value) || value < 0 || value > 1) {
                throw BusinessException.invalidRequest("blockThreshold 必须是 0 到 1 之间的数字。");
            }
            command.blockThresholdOverride(value);
        }
        JsonNode verifier = body.get("verifier");
        if (verifier != null && !verifier.isNull()) {
            List<String> names = verifierNames();
            if (!verifier.isTextual() || !names.contains(verifier.textValue())) {
                throw BusinessException.invalidRequest("verifier 必须为 " + String.join("、", names) + " 之一。");
            }
            command.verifierOverride(verifier.textValue());
        }
        JsonNode free = body.get("freeGeneration");
        if (free != null && !free.isNull()) {
            if (!free.isBoolean()) {
                throw BusinessException.invalidRequest("freeGeneration 必须是布尔值。");
            }
            command.freeGeneration(free.booleanValue());
        }
    }

    private List<String> verifierNames() {
        return verifiers.stream().map(ClaimVerifier::name).sorted().toList();
    }
}
