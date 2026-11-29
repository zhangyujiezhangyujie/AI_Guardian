package com.aiguardian.domain.injection;

import com.aiguardian.domain.model.InjectionFinding;
import java.util.List;

/**
 * 提示词注入检测器（P1 模块 H，契约 v1.6）。
 *
 * <p>实现只负责找出命中的规则，不填写 source 和 evidenceId，也不做隔离决定；
 * 阈值判断与隔离由 {@link PromptInjectionGuard} 完成。以后要加 LLM 语义分类，新增一个实现即可。
 */
public interface InjectionDetector {
    String name();

    /** 返回命中的规则，每条规则最多一条，按规则声明顺序排列；无命中返回空列表，不会返回 null。 */
    List<InjectionFinding> scan(String text);

    /** 命中权重之和，最高 1.0，保留 4 位小数。 */
    static double score(List<InjectionFinding> findings) {
        double sum = 0;
        for (InjectionFinding finding : findings) {
            sum += finding.getWeight();
        }
        return Math.round(Math.min(1.0, sum) * 10000) / 10000.0;
    }
}
