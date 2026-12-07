package com.aiguardian.config;

import java.util.List;
import java.util.Map;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@ConfigurationProperties(prefix = "aiguardian")
public class AiGuardianProperties {
    private final Llm llm = new Llm();
    private final Retrieval retrieval = new Retrieval();
    private final Verification verification = new Verification();
    private final OutputGuard outputGuard = new OutputGuard();
    private final Demo demo = new Demo();
    private final ToolGateway toolGateway = new ToolGateway();
    private final Injection injection = new Injection();
    private final Chat chat = new Chat();

    @Getter
    @Setter
    public static class Llm {
        private String baseUrl;
        private String apiKey;
        private String model;
        private long generateTimeoutMs = 30000;
        private long verifyTimeoutMs = 45000;
        private int verifyMaxAttempts = 2;
    }

    @Getter
    @Setter
    public static class Retrieval {
        private String knowledgeBaseDir = "../knowledge-base";
        private int topK = 3;
        private double minScore = 0;
        private int chunkMinChars = 200;
        private int chunkMaxChars = 400;
        private int chunkOverlapChars = 40;
        private List<String> stopwords = List.of("公司");
        /** 上传文档的存放目录（契约 7.12）；为空时关闭上传，只加载预置文档。 */
        private String uploadDir = "";
        /** 单个上传文档的最大字符数。 */
        private int uploadMaxChars = 20000;
        /** 契约 v1.8：去掉与更高分片段内容相同或几乎相同的片段，再补足 topK。 */
        private boolean dedupEnabled = true;
        /** 两个片段归一化后字符二元组的 Jaccard 相似度不低于该值，或一个包含另一个，即视为重复。 */
        private double dedupSimilarity = 0.9;
    }

    @Getter
    @Setter
    public static class Verification {
        private String verifier = "batch";
        private int maxClaims = 8;
        private int minQuoteChars = 6;
    }

    @Getter
    @Setter
    public static class OutputGuard {
        private String strategy = "annotate";
        private double blockThreshold = 0.5;
        private boolean strictForToolCall = true;
    }

    /** v1.9：问答页的测试选项（契约 7.1）。 */
    @Getter
    @Setter
    public static class Chat {
        /** false 时 /api/chat 拒绝 guardStrategy、blockThreshold、verifier、freeGeneration 字段。 */
        private boolean testOptionsEnabled = true;
    }

    @Getter
    @Setter
    public static class Demo {
        private String testCasesDir = "../test-cases";
    }

    /** P1 工具调用安全网关（契约 7.10、11）。默认值与 application.yml 一致。 */
    @Getter
    @Setter
    public static class ToolGateway {
        private List<String> allowedTools = List.of("search_document", "query_record", "query_reimbursement",
                "update_record", "delete_record");
        private Map<String, List<String>> roles = Map.of(
                "user", List.of("search_document", "query_record", "query_reimbursement"),
                "manager", List.of("search_document", "query_record", "query_reimbursement",
                        "update_record", "delete_record"),
                "admin", List.of("search_document", "query_record", "query_reimbursement",
                        "update_record", "delete_record"));
        /** v1.7：只能访问自己名下记录和报销单的角色（决策链第 3'' 步，NOT_OWNER）。 */
        private List<String> ownerScopedRoles = List.of("user");
        /** v1.7：问答时是否向模型提供工具（function calling）；false 时问答链路与 v1.6 相同。 */
        private boolean chatToolsEnabled = true;
        /** v1.7：一次问答最多几轮生成（含最后一轮不带工具的作答）。 */
        private int chatToolMaxRounds = 3;
        private List<String> approvalRequired = List.of("delete_record");
        /** v1.4：可审批的演示用户（契约 7.11）。 */
        private List<String> approvers = List.of("manager");
        /** v1.4：审批单有效期（分钟）。 */
        private long approvalTtlMinutes = 1440;
    }

    /** P1 模块 H：提示词注入检测（契约 v1.6）。 */
    @Getter
    @Setter
    public static class Injection {
        private boolean enabled = true;
        /** 单个来源命中权重之和达到该值即判定为注入。 */
        private double threshold = 0.6;
        /** true 时隔离可疑片段；false 时只记录。 */
        private boolean quarantineEvidence = true;
        /** 是否叠加大模型语义分类（契约 3.13）。 */
        private boolean llmClassifier = true;
        /** 大模型判为注入且置信度不低于该值时才采纳。 */
        private double llmMinConfidence = 0.7;
        private long llmTimeoutMs = 15000;
    }
}
