package com.aiguardian.infrastructure.llm;

import com.aiguardian.demo.MockResponse;
import com.aiguardian.demo.MockToolCall;
import com.aiguardian.demo.Scenario;
import com.aiguardian.demo.ScenarioRepository;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.LLMToolCall;
import com.aiguardian.domain.model.LLMTurn;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.aiguardian.infrastructure.llm.LLMException.Type.API_ERROR;
import static com.aiguardian.infrastructure.llm.LLMException.Type.EMPTY_RESPONSE;
import static com.aiguardian.infrastructure.llm.LLMException.Type.TIMEOUT;

/**
 * 模拟模型（契约 4.1、10.3）：按场景文件返回固定内容，不访问网络，也不参与任何核验或判断。
 *
 * <p>bean 名必须是 {@code mockLLMClient}，{@link RoutingLLMClient} 按这个名字注入。
 */
@Slf4j
@Component("mockLLMClient")
@Profile("!stub")
public class MockLLMClient implements LLMClient {

    private final ScenarioRepository repository;

    public MockLLMClient(ScenarioRepository repository) {
        this.repository = repository;
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    static final String TOOL_CALLS = "TOOL_CALLS";

    /**
     * 不带工具的调用：跳过 TOOL_CALLS 响应，按 attempt 选择其余响应。
     * 因此关闭问答工具（chat-tools-enabled=false）时，同一场景退化为只有文本回答。
     */
    @Override
    public String generate(LLMRequest request) {
        List<MockResponse> responses = responses(request).stream()
                .filter(response -> !TOOL_CALLS.equals(response.getType()))
                .toList();
        if (responses.isEmpty()) {
            throw new LLMException(API_ERROR, "场景未配置该调用的文本响应：" + request.getPurpose());
        }
        int attempt = Math.max(1, request.getAttempt());
        return respond(responses.get(Math.min(attempt, responses.size()) - 1));
    }

    /**
     * v1.7：带工具的一轮生成。按 round（从 1 开始）选择第几条响应，超出时用最后一条；
     * TOOL_CALLS 返回场景中写好的工具调用，其余类型与 {@link #generate} 相同。
     * 场景给出了 TOOL_CALLS 但本轮没有提供工具（最后一轮）时视为配置错误。
     */
    @Override
    public LLMTurn chat(LLMRequest request) {
        int index = request == null || request.getRound() <= 0 ? 1 : request.getRound();
        MockResponse response = select(request, index);
        if (!TOOL_CALLS.equals(response.getType())) {
            return LLMTurn.text(respond(response));
        }
        if (request.getTools() == null || request.getTools().isEmpty()) {
            throw new LLMException(API_ERROR, "本轮没有提供工具，场景却给出了 TOOL_CALLS。");
        }
        List<MockToolCall> mocked = response.getToolCalls() == null ? List.of() : response.getToolCalls();
        if (mocked.isEmpty()) {
            throw new LLMException(API_ERROR, "TOOL_CALLS 响应缺少 toolCalls。");
        }
        sleepIfNeeded(response.getDelayMs());
        List<LLMToolCall> calls = new ArrayList<>();
        for (int i = 0; i < mocked.size(); i++) {
            MockToolCall call = mocked.get(i);
            calls.add(new LLMToolCall("mock_" + index + "_" + (i + 1), call.getToolName(), arguments(call)));
        }
        return new LLMTurn(response.getContent() == null ? "" : response.getContent(), calls);
    }

    private MockResponse select(LLMRequest request, int index) {
        List<MockResponse> responses = responses(request);
        return responses.get(Math.min(index, responses.size()) - 1);
    }

    private List<MockResponse> responses(LLMRequest request) {
        if (request == null) {
            throw new LLMException(API_ERROR, "模拟调用缺少请求。");
        }
        String scenarioId = request.getScenarioId();
        if (scenarioId == null || scenarioId.isBlank()) {
            throw new LLMException(API_ERROR, "MOCK 模式必须提供 scenarioId。");
        }
        Scenario scenario = repository.findById(scenarioId)
                .orElseThrow(() -> new LLMException(API_ERROR, "场景不存在：" + scenarioId));
        List<MockResponse> responses = scenario.getMock() == null ? null : scenario.getMock().get(request.getPurpose());
        if (responses == null || responses.isEmpty()) {
            throw new LLMException(API_ERROR, "场景未配置该调用：" + request.getPurpose());
        }
        return responses;
    }

    private static String respond(MockResponse response) {
        sleepIfNeeded(response.getDelayMs());
        String type = response.getType() == null ? "" : response.getType();
        return switch (type) {
            case "TEXT" -> text(response);
            case "TIMEOUT" -> throw new LLMException(TIMEOUT, "模拟超时");
            case "API_ERROR" -> throw new LLMException(API_ERROR, "模拟接口错误");
            case "EMPTY" -> throw new LLMException(EMPTY_RESPONSE, "模拟空响应");
            default -> throw new LLMException(API_ERROR, "未知的模拟响应类型：" + type);
        };
    }

    private static String arguments(MockToolCall call) {
        try {
            return JSON.writeValueAsString(call.getArguments() == null ? java.util.Map.of() : call.getArguments());
        } catch (JsonProcessingException e) {
            throw new LLMException(API_ERROR, "模拟工具参数无法序列化。");
        }
    }

    @Override
    public boolean supports(LLMRequest request) {
        if (request == null || request.getScenarioId() == null) {
            return false;
        }
        return repository.findById(request.getScenarioId())
                .map(Scenario::getMock)
                .map(mock -> mock.get(request.getPurpose()))
                .filter(responses -> !responses.isEmpty())
                .isPresent();
    }

    private static String text(MockResponse response) {
        if (response.getContent() == null) {
            throw new LLMException(API_ERROR, "TEXT 响应缺少 content。");
        }
        return response.getContent();
    }

    private static void sleepIfNeeded(Long delayMs) {
        if (delayMs == null || delayMs <= 0) {
            return;
        }
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LLMException(API_ERROR, "模拟延迟被中断。");
        }
    }
}
