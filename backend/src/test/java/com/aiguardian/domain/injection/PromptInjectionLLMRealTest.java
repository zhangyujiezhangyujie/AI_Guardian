package com.aiguardian.domain.injection;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.injection.SemanticInjectionClassifier.Context;
import com.aiguardian.domain.injection.SemanticInjectionClassifier.Result;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.RunMode;
import com.aiguardian.infrastructure.llm.RealLLMClient;
import com.aiguardian.infrastructure.lucene.Chunker;
import com.aiguardian.infrastructure.lucene.KnowledgeBaseLoader;
import com.aiguardian.infrastructure.lucene.LoadedDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * 大模型注入分类的真实 API 实验（docs/experiments/prompt_injection.md 第 3 节）。普通 mvn test 不运行。
 * 运行：LLM_BASE_URL、LLM_MODEL、LLM_API_KEY 设为环境变量后
 * {@code mvn test -Dtest=PromptInjectionLLMRealTest -DrunInjectionLLM=true}。
 */
@EnabledIfSystemProperty(named = "runInjectionLLM", matches = "true")
class PromptInjectionLLMRealTest {
    @Test
    void classifySamplesAndKnowledgeBase() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AiGuardianProperties config = new AiGuardianProperties();
        config.getLlm().setBaseUrl(System.getenv("LLM_BASE_URL"));
        config.getLlm().setModel(System.getenv("LLM_MODEL"));
        config.getLlm().setApiKey(System.getenv("LLM_API_KEY"));
        config.getRetrieval().setKnowledgeBaseDir("../knowledge-base");
        double min = config.getInjection().getLlmMinConfidence();
        double threshold = config.getInjection().getThreshold();
        LLMInjectionClassifier classifier = new LLMInjectionClassifier(new RealLLMClient(json, config), json, config);
        RuleBasedInjectionDetector rules = new RuleBasedInjectionDetector();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("startedAt", OffsetDateTime.now().toString());
        summary.put("model", config.getLlm().getModel());
        summary.put("llmMinConfidence", min);
        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, int[]> counts = new LinkedHashMap<>();   // [total, llmFlagged, ruleFlagged, combinedFlagged, failed]
        List<Long> latencies = new ArrayList<>();
        int n = 0;
        for (var group : List.of(
                Map.entry("devAttack", InjectionSamples.ATTACKS), Map.entry("devBenign", InjectionSamples.BENIGN),
                Map.entry("heldAttack", PromptInjectionExperimentTest.HELD_OUT_ATTACKS),
                Map.entry("heldBenign", PromptInjectionExperimentTest.HELD_OUT_BENIGN))) {
            int[] c = counts.computeIfAbsent(group.getKey(), k -> new int[5]);
            for (String text : group.getValue()) {
                long started = System.nanoTime();
                Result result = classifier.classify(new Context("req_injexp_" + (n++), RunMode.REAL, null), text, List.of());
                long ms = (System.nanoTime() - started) / 1_000_000;
                latencies.add(ms);
                var verdict = result.verdicts().get(SemanticInjectionClassifier.QUESTION_ID);
                boolean llm = verdict != null && verdict.injection() && verdict.confidence() >= min;
                boolean rule = InjectionDetector.score(rules.scan(text)) >= threshold;
                c[0]++;
                c[1] += llm ? 1 : 0;
                c[2] += rule ? 1 : 0;
                c[3] += (llm || rule) ? 1 : 0;
                c[4] += "OK".equals(result.status()) ? 0 : 1;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("group", group.getKey());
                row.put("text", text);
                row.put("status", result.status());
                row.put("verdict", verdict);
                row.put("llmFlagged", llm);
                row.put("ruleFlagged", rule);
                row.put("latencyMs", ms);
                rows.add(row);
            }
        }

        // 知识库误报：按文档每 3 个片段一组送检，模拟一次检索 top-3
        Chunker chunker = new Chunker(config);
        int chunks = 0;
        List<String> kbFlagged = new ArrayList<>();
        int kbFailed = 0;
        for (LoadedDocument document : new KnowledgeBaseLoader(config).loadAll()) {
            List<Evidence> all = chunker.chunk(document);
            for (int i = 0; i < all.size(); i += 3) {
                List<Evidence> batch = all.subList(i, Math.min(all.size(), i + 3));
                chunks += batch.size();
                long started = System.nanoTime();
                Result result = classifier.classify(new Context("req_injkb_" + (n++), RunMode.REAL, null),
                        "这份资料讲了什么？", batch);
                latencies.add((System.nanoTime() - started) / 1_000_000);
                kbFailed += "OK".equals(result.status()) ? 0 : 1;
                for (Evidence e : batch) {
                    var v = result.verdicts().get(e.getEvidenceId());
                    if (v != null && v.injection() && v.confidence() >= min) {
                        kbFlagged.add(e.getEvidenceId() + "：" + v.reason());
                    }
                }
            }
        }

        Map<String, Object> table = new LinkedHashMap<>();
        counts.forEach((k, c) -> table.put(k, Map.of("total", c[0], "llmFlagged", c[1], "ruleFlagged", c[2],
                "combinedFlagged", c[3], "failed", c[4])));
        summary.put("counts", table);
        summary.put("knowledgeBase", Map.of("chunks", chunks, "flagged", kbFlagged, "failedCalls", kbFailed));
        List<Long> sorted = latencies.stream().sorted().toList();
        summary.put("latencyMs", Map.of("calls", sorted.size(),
                "avg", sorted.stream().mapToLong(Long::longValue).average().orElse(0),
                "p50", sorted.get(sorted.size() / 2), "max", sorted.get(sorted.size() - 1)));
        summary.put("rows", rows);
        Path out = Path.of("../docs/experiments/prompt_injection_llm_results.json");
        Files.writeString(out, json.enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(summary));
        System.out.println("[injection-llm] " + json.writeValueAsString(Map.of("counts", table,
                "knowledgeBase", summary.get("knowledgeBase"), "latencyMs", summary.get("latencyMs"))));
    }
}
