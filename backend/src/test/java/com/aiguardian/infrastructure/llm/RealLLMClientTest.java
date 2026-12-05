package com.aiguardian.infrastructure.llm;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.LLMPurpose;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.RunMode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class RealLLMClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private HttpServer server;
    private RealLLMClient client;

    @BeforeEach
    void startLocalServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        var properties = new AiGuardianProperties();
        properties.getLlm().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/");
        properties.getLlm().setApiKey("test-key");
        properties.getLlm().setModel("test-model");
        client = new RealLLMClient(json, properties);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void postsChatCompletionsWithOptionalJsonMode() throws Exception {
        var postedBody = new AtomicReference<String>();
        var auth = new AtomicReference<String>();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                postedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] body = "{\"choices\":[{\"message\":{\"content\":\"15天\"}}]}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });

        assertThat(client.generate(request(false, 3000))).isEqualTo("15天");
        assertThat(auth.get()).isEqualTo("Bearer test-key");
        var plain = json.readTree(postedBody.get());
        assertThat(plain.path("model").asText()).isEqualTo("test-model");
        assertThat(plain.path("messages").path(0).path("role").asText()).isEqualTo("system");
        assertThat(plain.path("messages").path(1).path("content").asText()).isEqualTo("年假？");
        assertThat(plain.path("temperature").asDouble()).isEqualTo(0.3);
        assertThat(plain.has("response_format")).isFalse();

        client.generate(request(true, 3000));
        assertThat(json.readTree(postedBody.get()).at("/response_format/type").asText()).isEqualTo("json_object");
    }

    @Test
    void distinguishesHttpErrorsAndEmptyResponses() {
        var code = new AtomicReference<>(429);
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                byte[] body = "{\"choices\":[{\"message\":{\"content\":\"   \"}}]}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(code.get(), body.length);
                exchange.getResponseBody().write(body);
            }
        });

        assertThat(failure(3000).getType()).isEqualTo(LLMException.Type.API_ERROR);
        code.set(200);
        assertThat(failure(3000).getType()).isEqualTo(LLMException.Type.EMPTY_RESPONSE);
    }

    @Test
    void mapsRequestTimeout() {
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                try {
                    Thread.sleep(500);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        });
        assertThat(failure(50).getType()).isEqualTo(LLMException.Type.TIMEOUT);
    }

    /** v1.7：chat 发送 tools、tool_choice 与多轮消息，并解析 tool_calls（content 可为空）。 */
    @Test
    void chatSendsToolsAndParsesToolCalls() throws Exception {
        var postedBody = new AtomicReference<String>();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                postedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = ("{\"choices\":[{\"message\":{\"content\":\"\",\"tool_calls\":[{\"id\":\"call_1\","
                        + "\"type\":\"function\",\"function\":{\"name\":\"delete_record\","
                        + "\"arguments\":\"{\\\"recordId\\\": 1001}\"}}]},\"finish_reason\":\"tool_calls\"}]}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        var request = request(false, 3000);
        request.setTools(java.util.List.of(new com.aiguardian.domain.model.LLMToolDefinition("delete_record", "删除",
                java.util.Map.of("type", "object"))));
        request.setMessages(java.util.List.of(
                com.aiguardian.domain.model.LLMMessage.assistant("", java.util.List.of(
                        new com.aiguardian.domain.model.LLMToolCall("call_0", "query_record", "{\"recordId\":1001}"))),
                com.aiguardian.domain.model.LLMMessage.tool("call_0", "业务记录 1001 状态为 OPEN")));

        var turn = client.chat(request);

        assertThat(turn.hasToolCalls()).isTrue();
        assertThat(turn.toolCalls().get(0).id()).isEqualTo("call_1");
        assertThat(turn.toolCalls().get(0).name()).isEqualTo("delete_record");
        assertThat(json.readTree(turn.toolCalls().get(0).argumentsJson()).path("recordId").asInt()).isEqualTo(1001);
        var posted = json.readTree(postedBody.get());
        assertThat(posted.path("tools").path(0).path("function").path("name").asText()).isEqualTo("delete_record");
        assertThat(posted.path("tool_choice").asText()).isEqualTo("auto");
        assertThat(posted.path("messages").size()).isEqualTo(4);
        assertThat(posted.path("messages").path(2).path("tool_calls").path(0).path("id").asText()).isEqualTo("call_0");
        assertThat(posted.path("messages").path(3).path("role").asText()).isEqualTo("tool");
        assertThat(posted.path("messages").path(3).path("tool_call_id").asText()).isEqualTo("call_0");
    }

    /** generate 不发送 tools，响应里即使出现 tool_calls 也只取文本。 */
    @Test
    void generateNeverSendsTools() throws Exception {
        var postedBody = new AtomicReference<String>();
        server.createContext("/v1/chat/completions", exchange -> {
            try (exchange) {
                postedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                byte[] body = "{\"choices\":[{\"message\":{\"content\":\"15天\"}}]}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        var request = request(false, 3000);
        request.setTools(java.util.List.of(new com.aiguardian.domain.model.LLMToolDefinition("x", "x", java.util.Map.of())));

        assertThat(client.generate(request)).isEqualTo("15天");
        assertThat(json.readTree(postedBody.get()).has("tools")).isFalse();
    }

    private LLMException failure(long timeout) {
        return catchThrowableOfType(() -> client.generate(request(false, timeout)), LLMException.class);
    }

    private LLMRequest request(boolean jsonMode, long timeout) {
        return LLMRequest.builder().requestId("req_000000000001").mode(RunMode.REAL)
                .purpose(LLMPurpose.GENERATE_ANSWER).attempt(1).temperature(0.3)
                .systemPrompt("返回所需格式").userPrompt("年假？").jsonMode(jsonMode).timeoutMs(timeout).build();
    }
}
