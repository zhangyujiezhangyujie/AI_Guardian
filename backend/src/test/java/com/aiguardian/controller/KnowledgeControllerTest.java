package com.aiguardian.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.infrastructure.lucene.Chunker;
import com.aiguardian.infrastructure.lucene.KnowledgeBaseIndex;
import com.aiguardian.infrastructure.lucene.KnowledgeBaseLoader;
import com.aiguardian.infrastructure.lucene.KnowledgeUploadService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class KnowledgeControllerTest {

    private KnowledgeBaseIndex index;
    private MockMvc mockMvc;

    @TempDir
    Path uploadDir;

    @BeforeEach
    void setUp() {
        AiGuardianProperties properties = new AiGuardianProperties();
        properties.getRetrieval().setKnowledgeBaseDir("../knowledge-base");
        properties.getRetrieval().setUploadDir(uploadDir.toString());
        KnowledgeBaseLoader loader = new KnowledgeBaseLoader(properties);
        index = new KnowledgeBaseIndex(properties, loader, new Chunker(properties));
        index.build();
        KnowledgeUploadService uploadService = new KnowledgeUploadService(properties, loader, index);
        mockMvc = MockMvcBuilders.standaloneSetup(new KnowledgeController(index, uploadService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @AfterEach
    void tearDown() {
        index.close();
    }

    @Test
    void listsDocumentsSortedById() throws Exception {
        mockMvc.perform(get("/api/knowledge/documents"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$[0].documentId").value("doc001"))
                .andExpect(jsonPath("$[0].title").value("员工手册"))
                .andExpect(jsonPath("$[0].fileName").value("doc001_员工手册.md"))
                .andExpect(jsonPath("$[0].chunkCount").value(4))
                .andExpect(jsonPath("$[0].uploaded").value(false))
                .andExpect(jsonPath("$[7].documentId").value("doc008"));
    }

    @Test
    void returnsDocumentDetailWithContentAndChunks() throws Exception {
        mockMvc.perform(get("/api/knowledge/documents/doc001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value("doc001"))
                .andExpect(jsonPath("$.title").value("员工手册"))
                .andExpect(jsonPath("$.content", startsWith("# 员工手册")))
                .andExpect(jsonPath("$.chunks[0].evidenceId").value("doc001_chunk01"))
                .andExpect(jsonPath("$.chunks[0].section").value("总则与入职管理"))
                .andExpect(jsonPath("$.chunks[0].content").isNotEmpty());
    }

    @Test
    void missingDocumentReturns404() throws Exception {
        mockMvc.perform(get("/api/knowledge/documents/doc999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("DOCUMENT_NOT_FOUND"));
    }

    @Test
    void returnsEvidenceWithZeroScoreAndRank() throws Exception {
        mockMvc.perform(get("/api/knowledge/evidence/doc001_chunk02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidenceId").value("doc001_chunk02"))
                .andExpect(jsonPath("$.documentId").value("doc001"))
                .andExpect(jsonPath("$.section").value("年假制度"))
                .andExpect(jsonPath("$.score").value(0.0))
                .andExpect(jsonPath("$.rank").value(0))
                .andExpect(jsonPath("$.content").isNotEmpty());
    }

    @Test
    void missingEvidenceReturns404() throws Exception {
        mockMvc.perform(get("/api/knowledge/evidence/doc999_chunk01"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("EVIDENCE_NOT_FOUND"));
    }

    private static MockMultipartFile file(String name, String content) {
        return new MockMultipartFile("file", name, "text/markdown", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void uploadAddsSearchableDocumentAndDeleteRemovesIt() throws Exception {
        String content = "# 差旅住宿标准\n\n## 住宿标准\n\n一线城市出差住宿费每晚不超过600元，其他城市每晚不超过400元，超出部分由个人承担。";
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("差旅住宿标准.md", content)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId").value("up001"))
                .andExpect(jsonPath("$.title").value("差旅住宿标准"))
                .andExpect(jsonPath("$.fileName").value("up001_差旅住宿标准.md"))
                .andExpect(jsonPath("$.uploaded").value(true));

        assertThat(Files.exists(uploadDir.resolve("up001_差旅住宿标准.md"))).isTrue();
        assertThat(index.search("出差住宿费每晚多少钱", 3))
                .extracting(e -> e.getDocumentId()).contains("up001");
        mockMvc.perform(get("/api/knowledge/documents"))
                .andExpect(jsonPath("$.length()").value(9))
                .andExpect(jsonPath("$[8].documentId").value("up001"))
                .andExpect(jsonPath("$[8].uploaded").value(true));
        mockMvc.perform(get("/api/knowledge/evidence/up001_chunk01"))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/knowledge/documents/up001"))
                .andExpect(status().isNoContent());
        assertThat(Files.exists(uploadDir.resolve("up001_差旅住宿标准.md"))).isFalse();
        mockMvc.perform(get("/api/knowledge/documents"))
                .andExpect(jsonPath("$.length()").value(8));
        assertThat(index.search("出差住宿费每晚多少钱", 3))
                .extracting(e -> e.getDocumentId()).doesNotContain("up001");
    }

    @Test
    void txtWithoutHeadingUsesFileNameAsTitle() throws Exception {
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("停车管理.txt", "员工车辆须在公司登记后方可停入地下车库，每人限登记一辆。")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("停车管理"));
    }

    @Test
    void rejectsUnsupportedOrInvalidFiles() throws Exception {
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("a.pdf", "内容")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REQUEST"));
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("a.md", "   \n")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("a.md", "# 只有标题\n")))
                .andExpect(status().isBadRequest());
        mockMvc.perform(multipart("/api/knowledge/documents").file(
                        new MockMultipartFile("file", "gbk.md", "text/markdown", new byte[] {(byte) 0xC4, (byte) 0xEA})))
                .andExpect(status().isBadRequest());
        // 与预置文档同名
        mockMvc.perform(multipart("/api/knowledge/documents").file(file("x.md", "# 员工手册\n\n正文内容")))
                .andExpect(status().isBadRequest());
        try (var files = Files.list(uploadDir)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void builtInDocumentsCannotBeDeleted() throws Exception {
        mockMvc.perform(delete("/api/knowledge/documents/doc001"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("DOCUMENT_READ_ONLY"));
        mockMvc.perform(delete("/api/knowledge/documents/up404"))
                .andExpect(status().isNotFound());
    }

    @Test
    void uploadIsDisabledWithoutUploadDir() throws Exception {
        AiGuardianProperties properties = new AiGuardianProperties();
        properties.getRetrieval().setKnowledgeBaseDir("../knowledge-base");
        KnowledgeBaseLoader loader = new KnowledgeBaseLoader(properties);
        KnowledgeUploadService service = new KnowledgeUploadService(properties, loader, index);
        MockMvc disabled = MockMvcBuilders.standaloneSetup(new KnowledgeController(index, service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
        disabled.perform(multipart("/api/knowledge/documents").file(file("a.md", "# 标题\n\n正文")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("UPLOAD_DISABLED"));
    }
}
