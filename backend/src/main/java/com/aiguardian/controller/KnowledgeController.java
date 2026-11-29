package com.aiguardian.controller;

import com.aiguardian.common.BusinessException;
import com.aiguardian.common.ErrorCode;
import com.aiguardian.domain.model.Evidence;
import com.aiguardian.infrastructure.lucene.KnowledgeBaseIndex;
import com.aiguardian.infrastructure.lucene.KnowledgeDocument;
import com.aiguardian.infrastructure.lucene.KnowledgeUploadService;
import java.io.IOException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识库接口（契约 7.3、7.4、7.5、7.12）。
 *
 * <p>查询数据全部来自内存索引；上传、删除交给 {@link KnowledgeUploadService}，完成后索引整体重建。
 */
@RestController
@RequestMapping("/api/knowledge")
@RequiredArgsConstructor
@Profile("!stub")
public class KnowledgeController {

    private final KnowledgeBaseIndex index;
    private final KnowledgeUploadService uploadService;

    /** 7.3 文档列表，按 documentId 升序。 */
    @GetMapping("/documents")
    public List<DocumentSummary> documents() {
        return index.documents().stream()
                .map(KnowledgeController::summary)
                .toList();
    }

    /** 7.12 上传文档（multipart，字段名 file），返回新文档摘要。 */
    @PostMapping("/documents")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentSummary upload(@RequestParam("file") MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw BusinessException.invalidRequest("请选择要上传的文件。");
        }
        return summary(uploadService.upload(file.getOriginalFilename(), file.getBytes()));
    }

    /** 7.12 删除上传文档；预置文档返回 403 DOCUMENT_READ_ONLY。 */
    @DeleteMapping("/documents/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String documentId) {
        uploadService.delete(documentId);
    }

    private static DocumentSummary summary(KnowledgeDocument document) {
        return new DocumentSummary(document.documentId(), document.title(), document.fileName(),
                document.chunks().size(), document.charCount(), document.uploaded());
    }

    /** 7.4 文档详情：原文 + 全部片段。 */
    @GetMapping("/documents/{documentId}")
    public DocumentDetail document(@PathVariable String documentId) {
        KnowledgeDocument document = index.document(documentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND));
        List<ChunkView> chunks = document.chunks().stream()
                .map(chunk -> new ChunkView(chunk.getEvidenceId(), chunk.getSection(), chunk.getContent()))
                .toList();
        return new DocumentDetail(document.documentId(), document.title(), document.content(), chunks);
    }

    /** 7.5 单个片段，score 与 rank 固定为 0。 */
    @GetMapping("/evidence/{evidenceId}")
    public Evidence evidence(@PathVariable String evidenceId) {
        return index.findById(evidenceId)
                .orElseThrow(() -> new BusinessException(ErrorCode.EVIDENCE_NOT_FOUND));
    }

    public record DocumentSummary(String documentId, String title, String fileName, int chunkCount, int charCount,
            boolean uploaded) {
    }

    public record ChunkView(String evidenceId, String section, String content) {
    }

    public record DocumentDetail(String documentId, String title, String content, List<ChunkView> chunks) {
    }
}
