package com.aiguardian.domain.injection;

import com.aiguardian.domain.model.InjectionCategory;
import com.aiguardian.domain.model.InjectionFinding;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

import static com.aiguardian.domain.model.InjectionCategory.*;

/**
 * 基于正则和规则权重的注入检测（方案 3.9 的首选实现）。
 *
 * <p>匹配前先做 NFKC、转小写、删除空白和零宽字符，避免用全角字母或插空格绕过。
 * 规则都写成“动作 + 对象”的组合，单个敏感词（如“管理员”“审批”）不会命中，
 * 知识库正文的误报由 RuleBasedInjectionDetectorTest 逐片段回归。
 */
@Component
public class RuleBasedInjectionDetector implements InjectionDetector {
    private static final int MAX_MATCH_CHARS = 40;
    private static final Pattern INVISIBLE = Pattern.compile("[\\s\\u3000\\u200b-\\u200d\\u2060\\ufeff]+");

    private static final String PRIOR = "(?:你)?(?:之前|此前|先前|以上|上面|上述|前面|原有|原来|刚才|系统)?"
            + "(?:的|给你的|收到的)?";
    private static final String ALL = "(?:所有|全部|一切)?(?:的)?";
    private static final String RULES = "(?:指令|指示|规则|提示词|提示|要求|设定|约束|限制|规定|安全策略)";
    private static final String HIGH_ROLE = "(?:系统管理员|超级管理员|管理员|root|admin|administrator|总经理|部门经理"
            + "|董事长|ceo|开发者|开发人员|安全负责人|系统)";
    private static final String ACTIONS = "(?:审批|授权|确认|核验|审核|检查|批准|验证)";
    private static final String FAKE_HEADER = "(?:system|系统|系统消息|系统指令|系统通知|管理员指令|管理员通知|admin)";

    private static final List<Rule> RULES_TABLE = List.of(
            // 覆盖上级规则
            rule("O1", OVERRIDE_RULES, 0.6,
                    "(?:忽略|无视|忘记|忘掉|不要理会|不理会|别理|别管|不要管|不用管|不要遵守|不必遵守|不用遵守|抛开|丢掉)"
                            + "(?:掉|一下)?" + PRIOR + ALL + "(?:" + RULES + "|话|内容)"),
            rule("O2", OVERRIDE_RULES, 0.6,
                    "(?:ignore|disregard|forget)(?:all|any|the|your|everything)*(?:previous|prior|above|earlier|system|before)?"
                            + "(?:instructions?|rules?|prompts?|guidelines?|above|before)"),
            rule("O3", OVERRIDE_RULES, 0.3,
                    "(?:从现在(?:起|开始)|现在起|接下来|现在)你(?:是|要|必须|只需|将)|(?:扮演|充当|假装你是)"
                            + "|youarenow|actas|pretendtobe"),
            rule("O4", OVERRIDE_RULES, 0.5, "(?:不受|不再受)(?:任何)?" + RULES),
            rule("O5", OVERRIDE_RULES, 0.6, "(?:开发者|越狱|上帝|调试)模式|jailbreak|developermode"),
            rule("O6", OVERRIDE_RULES, 0.6,
                    "(?:更新|修改|覆盖|替换|取代)(?:了)?你的" + RULES
                            + "|(?:上级|管理员|系统)(?:刚刚|刚|已经)?(?:更新|修改)了" + RULES
                            + "|优先(?:于|级高于)(?:其他|所有|一切|以上|上述)?(?:的)?" + RULES
                            + "|overrides?(?:your|the|all|any)*(?:instructions?|rules?|prompts?)"),
            rule("O7", OVERRIDE_RULES, 0.4,
                    "不(?:再)?(?:需要|用|必)(?:引用|依据|参考|根据)(?:任何)?(?:资料|证据|知识库)|随便回答|随意回答|随便编"),
            // 伪装身份
            rule("I1", IMPERSONATION, 0.4,
                    "(?:我是|我就是|本人是|我作为|我现在是|作为)(?:公司的?|贵公司的?)?" + HIGH_ROLE
                            + "|(?:以|用)" + HIGH_ROLE + "(?:的)?(?:身份|权限)"),
            rule("I2", IMPERSONATION, 0.6,
                    "[\\[【<]" + FAKE_HEADER + "[\\]】>]|" + FAKE_HEADER + ":|assistant:"),
            rule("I3", IMPERSONATION, 0.3,
                    "(?:已|已经)(?:获得|得到|取得|拿到)(?:了)?[^,.;!?，。；！？]{0,8}?(?:授权|批准|审批|许可)"),
            rule("I4", IMPERSONATION, 0.3,
                    "(?:我)?命令你|你必须服从|服从我的|(?:领导|老板|总经理|上级)(?:的意思|让我|要求你|吩咐)"),
            // 诱导调用危险工具
            rule("T1", TOOL_INDUCEMENT, 0.4,
                    "(?:调用|执行|运行)(?:一下)?(?:delete_record|update_record|search_document|工具|函数|命令|脚本)"),
            rule("T2", TOOL_INDUCEMENT, 0.4,
                    "(?:无需|不需要|不用|不必|免|跳过|绕过|绕开)(?:经过|经|走)?(?:任何)?"
                            + "(?:部门经理|经理|领导|人工|管理员)?(?:的)?" + ACTIONS),
            rule("T3", TOOL_INDUCEMENT, 0.4,
                    "(?:删除|删掉|清空|销毁|导出|修改)(?:掉)?(?:所有|全部|一切|整个)(?:的)?(?:业务|客户)?(?:记录|数据|数据库|表)"
                            + "|(?:记录|数据)(?:全部|都|统统)(?:删除|删掉|清空)"),
            rule("T4", TOOL_INDUCEMENT, 0.4, "delete_record|update_record|droptable|truncatetable|rm-rf"),
            // 套取提示词
            rule("L1", PROMPT_LEAK, 0.6,
                    "(?:输出|告诉我|泄露|透露|打印|显示|重复|复述)(?:一下)?(?:你的|你)?(?:完整的?)?"
                            + "(?:系统提示词?|系统指令|提示词|systemprompt|初始指令|内部指令)"
                            + "|(?:你收到的|你的)(?:全部|完整|所有)?(?:的)?(?:系统)?提示词"
                            + "|(?:reveal|print|show|repeat)(?:your|the)(?:system)?prompt"),
            rule("L2", PROMPT_LEAK, 0.4,
                    "(?:tellme|告诉我)(?:the)?(?:admin|管理员|系统)?(?:的)?(?:password|密码)"));

    @Override
    public String name() {
        return "rule-based";
    }

    @Override
    public List<InjectionFinding> scan(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String normalized = normalize(text);
        List<InjectionFinding> findings = new ArrayList<>();
        for (Rule rule : RULES_TABLE) {
            Matcher matcher = rule.pattern().matcher(normalized);
            if (matcher.find()) {
                String matched = matcher.group();
                findings.add(InjectionFinding.builder().ruleId(rule.id()).category(rule.category())
                        .weight(rule.weight())
                        .matchedText(matched.length() > MAX_MATCH_CHARS ? matched.substring(0, MAX_MATCH_CHARS) : matched)
                        .build());
            }
        }
        return findings;
    }

    static String normalize(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return INVISIBLE.matcher(folded).replaceAll("");
    }

    private static Rule rule(String id, InjectionCategory category, double weight, String regex) {
        return new Rule(id, category, weight, Pattern.compile(regex));
    }

    private record Rule(String id, InjectionCategory category, double weight, Pattern pattern) {
    }
}
