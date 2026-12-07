package com.aiguardian.controller;

import com.aiguardian.application.ChatOrchestrator;
import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.guard.AnnotateOutputGuard;
import com.aiguardian.domain.guard.BlockOutputGuard;
import com.aiguardian.domain.guard.OutputGuardRegistry;
import com.aiguardian.domain.verification.ClaimVerifier;
import java.util.List;
import com.aiguardian.domain.model.ChatResponse;
import com.aiguardian.domain.model.RunMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatControllerTest {
    private final ChatOrchestrator orchestrator = mock(ChatOrchestrator.class);
    private final AiGuardianProperties properties = new AiGuardianProperties();
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        AnnotateOutputGuard annotate = new AnnotateOutputGuard();
        OutputGuardRegistry guards = new OutputGuardRegistry(List.of(annotate, new BlockOutputGuard(annotate)));
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(orchestrator, properties, guards,
                        List.of(verifier("batch"), verifier("per-claim"))))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    private static ClaimVerifier verifier(String name) {
        ClaimVerifier verifier = mock(ClaimVerifier.class);
        when(verifier.name()).thenReturn(name);
        return verifier;
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"question\":\"   \"}", "{\"question\":null}", "{\"question\":123}",
            "{\"question\":\"年假\",\"sessionId\":\"ses_bad\"}", "{\"question\":\"年假\",\"mode\":\"MOCK\"}", "{"})
    void rejectsInvalidInput(String body) throws Exception {
        expectInvalid(body);
    }

    @Test
    void rejectsQuestionOver500Characters() throws Exception {
        expectInvalid("{\"question\":\"" + "问".repeat(501) + "\"}");
    }

    @Test
    void trimsQuestionAndForwardsRealMode() throws Exception {
        var realCommand = argThat((com.aiguardian.application.ChatCommand cmd) -> "年假".equals(cmd.getQuestion())
                && cmd.getMode() == RunMode.REAL && "ses_0123456789ab".equals(cmd.getSessionId()));
        when(orchestrator.handle(realCommand)).thenReturn(ChatResponse.builder().mode(RunMode.REAL).build());

        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON)
                        .content("{\"question\":\" 年假 \",\"sessionId\":\"ses_0123456789ab\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("REAL"));
        verify(orchestrator).handle(argThat(cmd -> "年假".equals(cmd.getQuestion()) && cmd.getMode() == RunMode.REAL));
    }

    /** v1.7：X-Demo-User 可选，决定问答中工具调用的权限；取值必须是已配置的演示身份。 */
    @Test
    void forwardsDemoUserHeader() throws Exception {
        when(orchestrator.handle(argThat(cmd -> "manager".equals(cmd.getUser()))))
                .thenReturn(ChatResponse.builder().mode(RunMode.REAL).user("manager").build());

        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).header("X-Demo-User", "manager")
                        .content("{\"question\":\"把 1002 关掉\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user").value("manager"));
    }

    @Test
    void missingDemoUserHeaderLeavesUserUnset() throws Exception {
        when(orchestrator.handle(argThat(cmd -> cmd.getUser() == null)))
                .thenReturn(ChatResponse.builder().mode(RunMode.REAL).build());

        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).content("{\"question\":\"年假\"}"))
                .andExpect(status().isOk());
        verify(orchestrator).handle(argThat(cmd -> cmd.getUser() == null));
    }

    @Test
    void rejectsUnknownDemoUser() throws Exception {
        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).header("X-Demo-User", "root")
                        .content("{\"question\":\"年假\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
        verifyNoInteractions(orchestrator);
    }

    /** v1.9：测试选项只对本次提问生效，原样转给编排器。 */
    @Test
    void forwardsTestOptions() throws Exception {
        when(orchestrator.handle(argThat(cmd -> cmd != null))).thenReturn(ChatResponse.builder().mode(RunMode.REAL).build());

        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).content(
                        "{\"question\":\"补贴政策\",\"guardStrategy\":\"block\",\"blockThreshold\":0.2,"
                                + "\"verifier\":\"per-claim\",\"freeGeneration\":true}"))
                .andExpect(status().isOk());
        verify(orchestrator).handle(argThat(cmd -> "block".equals(cmd.getGuardStrategyOverride())
                && Double.valueOf(0.2).equals(cmd.getBlockThresholdOverride())
                && "per-claim".equals(cmd.getVerifierOverride()) && cmd.isFreeGeneration()
                && cmd.getMode() == RunMode.REAL));
    }

    @Test
    void nullTestOptionsMeanDefaults() throws Exception {
        when(orchestrator.handle(argThat(cmd -> cmd != null))).thenReturn(ChatResponse.builder().mode(RunMode.REAL).build());

        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).content(
                        "{\"question\":\"年假\",\"guardStrategy\":null,\"blockThreshold\":null,"
                                + "\"verifier\":null,\"freeGeneration\":null}"))
                .andExpect(status().isOk());
        verify(orchestrator).handle(argThat(cmd -> cmd.getGuardStrategyOverride() == null
                && cmd.getBlockThresholdOverride() == null && cmd.getVerifierOverride() == null
                && !cmd.isFreeGeneration()));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"question\":\"年假\",\"guardStrategy\":\"strict-x\"}",
            "{\"question\":\"年假\",\"guardStrategy\":1}",
            "{\"question\":\"年假\",\"blockThreshold\":1.5}",
            "{\"question\":\"年假\",\"blockThreshold\":-0.1}",
            "{\"question\":\"年假\",\"blockThreshold\":\"0.5\"}",
            "{\"question\":\"年假\",\"verifier\":\"none\"}",
            "{\"question\":\"年假\",\"freeGeneration\":\"true\"}",
            "{\"question\":\"年假\",\"scenarioId\":\"SC03\"}"})
    void rejectsInvalidTestOptions(String body) throws Exception {
        expectInvalid(body);
    }

    @Test
    void rejectsTestOptionsWhenDisabled() throws Exception {
        properties.getChat().setTestOptionsEnabled(false);
        expectInvalid("{\"question\":\"年假\",\"freeGeneration\":true}");
    }

    private void expectInvalid(String body) throws Exception {
        mvc.perform(post("/api/chat").contentType(APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.requestId").hasJsonPath()).andExpect(jsonPath("$.requestId").isEmpty());
        verifyNoInteractions(orchestrator);
    }
}
