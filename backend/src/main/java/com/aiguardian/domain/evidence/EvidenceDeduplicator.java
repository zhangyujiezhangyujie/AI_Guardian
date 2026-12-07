package com.aiguardian.domain.evidence;

import com.aiguardian.domain.model.Evidence;
import com.aiguardian.domain.verification.TextNormalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 契约 v1.8：检索结果去重。按检索顺序（分数从高到低）保留第一条，后面内容相同或几乎相同的片段丢弃，
 * 例如同一份制度被重复上传、或上传的副本只改了标题。
 *
 * <p>判定：两段文本经 {@link TextNormalizer} 归一化后，后面的片段被前面保留的片段完整包含，或字符二元组 Jaccard 相似度 ≥ similarity。
 * 只看文本，不判断哪份资料更可信。
 */
public final class EvidenceDeduplicator {

    /** kept：保留的片段（保持原顺序）；duplicates：被去掉的片段编号。 */
    public record Result(List<Evidence> kept, List<String> duplicates) {}

    private EvidenceDeduplicator() {}

    /** 去重后最多保留 limit 条；limit ≤ 0 表示不限。 */
    public static Result dedup(List<Evidence> evidence, double similarity, int limit) {
        List<Evidence> kept = new ArrayList<>();
        List<String> keptText = new ArrayList<>();
        List<Set<String>> keptGrams = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        for (Evidence item : evidence == null ? List.<Evidence>of() : evidence) {
            if (item == null) {
                continue;
            }
            if (limit > 0 && kept.size() >= limit) {
                break;
            }
            String text = TextNormalizer.normalize(item.getContent());
            Set<String> grams = bigrams(text);
            boolean duplicate = false;
            for (int i = 0; i < kept.size() && !duplicate; i++) {
                duplicate = similar(text, grams, keptText.get(i), keptGrams.get(i), similarity);
            }
            if (duplicate) {
                duplicates.add(item.getEvidenceId());
                continue;
            }
            kept.add(item);
            keptText.add(text);
            keptGrams.add(grams);
        }
        return new Result(kept, duplicates);
    }

    /** 判断 candidate 是否与 existing 中任意一条重复（search_document 查回的片段用）。 */
    public static boolean duplicateOfAny(Evidence candidate, List<Evidence> existing, double similarity) {
        String text = TextNormalizer.normalize(candidate.getContent());
        Set<String> grams = bigrams(text);
        for (Evidence item : existing) {
            String other = TextNormalizer.normalize(item.getContent());
            if (similar(text, grams, other, bigrams(other), similarity)) {
                return true;
            }
        }
        return false;
    }

    static boolean similar(String a, Set<String> aGrams, String b, Set<String> bGrams, double similarity) {
        if (a.isEmpty() || b.isEmpty()) {
            return a.equals(b);
        }
        // 只在候选片段 a 被已有片段 b 完整包含时算重复；a 比 b 多出内容时保留，避免丢掉多出的那部分
        if (b.contains(a)) {
            return true;
        }
        if (aGrams.isEmpty() || bGrams.isEmpty()) {
            return false;
        }
        int common = 0;
        for (String gram : aGrams) {
            if (bGrams.contains(gram)) {
                common++;
            }
        }
        double jaccard = (double) common / (aGrams.size() + bGrams.size() - common);
        return jaccard >= similarity;
    }

    static Set<String> bigrams(String text) {
        Set<String> grams = new HashSet<>();
        for (int i = 0; i + 2 <= text.length(); i++) {
            grams.add(text.substring(i, i + 2));
        }
        return grams;
    }
}
