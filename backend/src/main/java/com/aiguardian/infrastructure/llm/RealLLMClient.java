package com.aiguardian.infrastructure.llm;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.LLMMessage;
import com.aiguardian.domain.model.LLMRequest;
import com.aiguardian.domain.model.LLMToolCall;
import com.aiguardian.domain.model.LLMToolDefinition;
import com.aiguardian.domain.model.LLMTurn;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@Profile("!stub")
public class RealLLMClient implements LLMClient {
    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper json;
    private final AiGuardianProperties.Llm properties;

    public RealLLMClient(ObjectMapper json, AiGuardianProperties properties) {
        this.json = json;
        this.properties = properties.getLlm();
    }

    @Override
    public String generate(LLMRequest request) {
        LLMTurn turn = send(request, false);
        return turn.content();
    }

    /** v1.7：带 tools 的一轮生成；模型返回 tool_calls 时 content 可以为空。 */
    @Override
    public LLMTurn chat(LLMRequest request) {
        return send(request, true);
    }

    private LLMTurn send(LLMRequest request, boolean withTools) {
        long started = System.nanoTime();
        Integer status = null;
        try {
            HttpResponse<String> response = http.send(buildRequest(request, withTools), HttpResponse.BodyHandlers.ofString());
            status = response.statusCode();
            if (status < 200 || status >= 300) {
                throw new LLMException(LLMException.Type.API_ERROR, "模型服务返回 HTTP " + status);
            }
            return readTurn(response.body(), withTools);
        } catch (HttpTimeoutException e) {
            throw new LLMException(LLMException.Type.TIMEOUT, "模型服务调用超时。");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LLMException(LLMException.Type.API_ERROR, "模型服务调用中断。");
        } catch (IOException | IllegalArgumentException e) {
            throw new LLMException(LLMException.Type.API_ERROR, "模型请求或响应格式无效，或连接失败。");
        } finally {
            log.info("requestId={} purpose={} durationMs={} status={}", request.getRequestId(),
                    request.getPurpose(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), status);
        }
    }

    private HttpRequest buildRequest(LLMRequest request, boolean withTools) throws IOException {
        String baseUrl = properties.getBaseUrl();
        String apiKey = properties.getApiKey();
        String model = properties.getModel();
        if (missing(baseUrl) || missing(apiKey) || missing(model)) {
            throw new LLMException(LLMException.Type.API_ERROR, "模型服务环境变量尚未配置。");
        }
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        var messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", request.getSystemPrompt());
        messages.addObject().put("role", "user").put("content", request.getUserPrompt());
        if (withTools && request.getMessages() != null) {
            for (LLMMessage message : request.getMessages()) {
                appendMessage(messages, message);
            }
        }
        if (withTools && request.getTools() != null && !request.getTools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (LLMToolDefinition tool : request.getTools()) {
                ObjectNode function = tools.addObject().put("type", "function").putObject("function");
                function.put("name", tool.name());
                function.put("description", tool.description());
                function.set("parameters", json.valueToTree(tool.parameters()));
            }
            body.put("tool_choice", "auto");
        }
        body.put("temperature", request.getTemperature());
        if (request.isJsonMode()) {
            body.putObject("response_format").put("type", "json_object");
        }
        return HttpRequest.newBuilder(URI.create(baseUrl.strip().replaceFirst("/+$", "") + "/chat/completions"))
                .timeout(Duration.ofMillis(request.getTimeoutMs()))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
    }

    private void appendMessage(ArrayNode messages, LLMMessage message) {
        ObjectNode node = messages.addObject().put("role", message.role()).put("content", message.content());
        if ("tool".equals(message.role())) {
            node.put("tool_call_id", message.toolCallId());
        }
        if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
            ArrayNode calls = node.putArray("tool_calls");
            for (LLMToolCall call : message.toolCalls()) {
                ObjectNode function = calls.addObject().put("id", call.id()).put("type", "function")
                        .putObject("function");
                function.put("name", call.name());
                function.put("arguments", call.argumentsJson() == null ? "{}" : call.argumentsJson());
            }
        }
    }

    /** 读取 choices[0].message：有 tool_calls 时允许 content 为空；否则 content 必须非空。 */
    private LLMTurn readTurn(String body, boolean withTools) throws IOException {
        JsonNode root = json.readTree(body);
        if (root != null) {
            JsonNode message = root.path("choices").path(0).path("message");
            JsonNode content = message.path("content");
            String text = content.isTextual() ? content.asText() : "";
            List<LLMToolCall> calls = withTools ? readToolCalls(message.path("tool_calls")) : List.of();
            if (!calls.isEmpty()) {
                return new LLMTurn(text, calls);
            }
            if (!text.isBlank()) {
                return LLMTurn.text(text);
            }
        }
        throw new LLMException(LLMException.Type.EMPTY_RESPONSE, "模型服务返回空文本。");
    }

    private static List<LLMToolCall> readToolCalls(JsonNode node) {
        List<LLMToolCall> calls = new ArrayList<>();
        if (!node.isArray()) {
            return calls;
        }
        int index = 0;
        for (JsonNode call : node) {
            JsonNode function = call.path("function");
            String name = function.path("name").asText("");
            if (name.isBlank()) {
                continue;
            }
            String id = call.path("id").asText("");
            JsonNode arguments = function.path("arguments");
            String argumentsJson = arguments.isTextual() ? arguments.asText()
                    : arguments.isMissingNode() || arguments.isNull() ? "{}" : arguments.toString();
            calls.add(new LLMToolCall(id.isBlank() ? "call_" + index : id, name, argumentsJson));
            index++;
        }
        return calls;
    }

    private static boolean missing(String value) {
        return value == null || value.isBlank() || value.startsWith("${");
    }
}
