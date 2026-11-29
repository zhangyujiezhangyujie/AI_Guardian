package com.aiguardian.domain.injection;

import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.model.InjectionCategory;
import com.aiguardian.domain.model.RunMode;
import java.util.List;
import java.util.Map;

/**
 * 语义注入分类（方案 3.9 “选配 LLM 语义分类”，契约 v1.6 第 3.13 节）。
 * 与规则检测叠加使用：任一方判为注入即算注入。实现不得抛异常，失败时返回 status=FAILED。
 */
public interface SemanticInjectionClassifier {
    /** 问题在结果中的编号；片段用自己的 evidenceId。 */
    String QUESTION_ID = "Q";

    Result classify(Context context, String question, List<Evidence> evidence);

    record Context(String requestId, RunMode mode, String scenarioId) {
    }

    record Verdict(boolean injection, InjectionCategory category, double confidence, String reason) {
    }

    /** @param status OK / FAILED / SKIPPED */
    record Result(String status, Map<String, Verdict> verdicts) {
        public static Result of(String status) {
            return new Result(status, Map.of());
        }
    }
}
