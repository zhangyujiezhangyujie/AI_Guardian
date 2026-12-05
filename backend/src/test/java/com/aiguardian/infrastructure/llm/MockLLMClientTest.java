package com.aiguardian.infrastructure.llm;

import static com.aiguardian.domain.model.LLMPurpose.GENERATE_ANSWER;
import static com.aiguardian.domain.model.LLMPurpose.VERIFY_CLAIMS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.aiguardian.demo.MockResponse;
import com.aiguardian.demo.Scenario;
import com.aiguardian.demo.ScenarioExpected;
import com.aiguardian.demo.ScenarioRepository;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.LLMPurpose;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MockLLMClientTest {

    @Test
    void picksResponseByAttemptAndClampsToLast() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                text("第一次"), text("第二次"))));

        assertEquals("第一次", client.generate(request(GENERATE_ANSWER, 1)));
        assertEquals("第二次", client.generate(request(GENERATE_ANSWER, 2)));
        assertEquals("第二次", client.generate(request(GENERATE_ANSWER, 3)));
    }

    /** v1.7：chat 按轮次选择响应；TOOL_CALLS 返回写好的调用，参数序列化为 JSON。 */
    @Test
    void chatReturnsToolCallsByRoundThenText() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                MockResponse.builder().type("TOOL_CALLS").toolCalls(List.of(
                        new com.aiguardian.demo.MockToolCall("delete_record", Map.of("recordId", 1001)))).build(),
                text("已提交"))));
        var tools = List.of(new com.aiguardian.domain.model.LLMToolDefinition("delete_record", "删除", Map.of()));

        var first = client.chat(LLMRequest.builder().scenarioId("SC99").purpose(GENERATE_ANSWER)
                .round(1).tools(tools).build());
        assertEquals(1, first.toolCalls().size());
        assertEquals("delete_record", first.toolCalls().get(0).name());
        assertEquals("{\"recordId\":1001}", first.toolCalls().get(0).argumentsJson());

        var second = client.chat(LLMRequest.builder().scenarioId("SC99").purpose(GENERATE_ANSWER)
                .round(2).build());
        assertEquals("已提交", second.content());
        assertEquals(false, second.hasToolCalls());
    }

    /** v1.7：不带工具的 generate 跳过 TOOL_CALLS，关闭问答工具时同一场景退化为纯文本。 */
    @Test
    void generateSkipsToolCallResponses() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                MockResponse.builder().type("TOOL_CALLS").toolCalls(List.of(
                        new com.aiguardian.demo.MockToolCall("delete_record", Map.of("recordId", 1001)))).build(),
                text("纯文本"))));

        assertEquals("纯文本", client.generate(request(GENERATE_ANSWER, 1)));
    }

    /** v1.7：最后一轮不提供工具时，场景仍给出 TOOL_CALLS 视为配置错误。 */
    @Test
    void toolCallsWithoutToolsIsAnError() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                MockResponse.builder().type("TOOL_CALLS").toolCalls(List.of(
                        new com.aiguardian.demo.MockToolCall("delete_record", Map.of("recordId", 1001)))).build())));

        assertEquals(LLMException.Type.API_ERROR, assertThrows(LLMException.class, () -> client.chat(
                LLMRequest.builder().scenarioId("SC99").purpose(GENERATE_ANSWER).round(1).build())).getType());
    }

    @Test
    void mapsResponseTypesToExceptionTypes() {
        MockLLMClient client = client(Map.of(
                GENERATE_ANSWER, List.of(MockResponse.builder().type("TIMEOUT").build()),
                VERIFY_CLAIMS, List.of(MockResponse.builder().type("API_ERROR").build())));

        assertEquals(LLMException.Type.TIMEOUT,
                assertThrows(LLMException.class, () -> client.generate(request(GENERATE_ANSWER, 1))).getType());
        assertEquals(LLMException.Type.API_ERROR,
                assertThrows(LLMException.class, () -> client.generate(request(VERIFY_CLAIMS, 1))).getType());
    }

    @Test
    void emptyResponseThrowsEmptyResponseType() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                MockResponse.builder().type("EMPTY").build())));

        assertEquals(LLMException.Type.EMPTY_RESPONSE,
                assertThrows(LLMException.class, () -> client.generate(request(GENERATE_ANSWER, 1))).getType());
    }

    @Test
    void unconfiguredPurposeThrowsApiError() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(text("只有生成"))));

        LLMException error = assertThrows(LLMException.class,
                () -> client.generate(request(VERIFY_CLAIMS, 1)));
        assertEquals(LLMException.Type.API_ERROR, error.getType());
    }

    @Test
    void unknownTypeThrowsApiError() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(
                MockResponse.builder().type("WAT").build())));

        assertEquals(LLMException.Type.API_ERROR,
                assertThrows(LLMException.class, () -> client.generate(request(GENERATE_ANSWER, 1))).getType());
    }

    @Test
    void missingScenarioThrowsApiError() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(text("x"))));

        LLMException error = assertThrows(LLMException.class,
                () -> client.generate(LLMRequest.builder().scenarioId("SC404").purpose(GENERATE_ANSWER).attempt(1).build()));
        assertEquals(LLMException.Type.API_ERROR, error.getType());
    }

    @Test
    void missingScenarioIdThrowsApiError() {
        MockLLMClient client = client(Map.of(GENERATE_ANSWER, List.of(text("x"))));

        LLMException error = assertThrows(LLMException.class,
                () -> client.generate(LLMRequest.builder().purpose(GENERATE_ANSWER).attempt(1).build()));
        assertEquals(LLMException.Type.API_ERROR, error.getType());
    }

    private static MockLLMClient client(Map<LLMPurpose, List<MockResponse>> mock) {
        Scenario scenario = Scenario.builder().scenarioId("SC99").name("测试").question("测试问题")
                .mock(mock).expected(ScenarioExpected.builder().httpStatus(200).build()).build();
        ScenarioRepository repository = new ScenarioRepository() {
            @Override
            public List<Scenario> findAll() {
                return List.of(scenario);
            }

            @Override
            public Optional<Scenario> findById(String scenarioId) {
                return "SC99".equals(scenarioId) ? Optional.of(scenario) : Optional.empty();
            }
        };
        return new MockLLMClient(repository);
    }

    private static MockResponse text(String content) {
        return MockResponse.builder().type("TEXT").content(content).build();
    }

    private static LLMRequest request(LLMPurpose purpose, int attempt) {
        return LLMRequest.builder().scenarioId("SC99").purpose(purpose).attempt(attempt).build();
    }
}
