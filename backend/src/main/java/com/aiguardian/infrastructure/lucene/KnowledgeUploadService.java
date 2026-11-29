package com.aiguardian.infrastructure.lucene;

import com.aiguardian.common.BusinessException;
import com.aiguardian.common.ErrorCode;
import com.aiguardian.config.AiGuardianProperties;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 知识库上传与删除（契约 7.12）。
 *
 * <p>上传文件只接受 UTF-8 的 .md / .txt，保存到 {@code upload-dir}，文件名为 {@code upNNN_标题.md}，
 * 然后整体重建索引。预置的 doc 文档不能通过接口修改或删除，上传文档也不会写进 knowledge-base 目录，
 * 删掉全部上传文档即可回到与实验数据一致的基线。
 */
@Service
@Profile("!stub")
public class KnowledgeUploadService {

    private static final Pattern UPLOAD_FILE = Pattern.compile("^up(\\d{3})_.*\\.md$");
    private static final Pattern UPLOAD_ID = Pattern.compile("^up\\d{3}$");
    private static final int MAX_UPLOADS = 999;
    private static final int TITLE_MAX_CHARS = 30;

    private final AiGuardianProperties properties;
    private final KnowledgeBaseLoader loader;
    private final KnowledgeBaseIndex index;

    public KnowledgeUploadService(AiGuardianProperties properties, KnowledgeBaseLoader loader, KnowledgeBaseIndex index) {
        this.properties = properties;
        this.loader = loader;
        this.index = index;
    }

    /** 上传一篇文档并重建索引，返回新文档。 */
    public synchronized KnowledgeDocument upload(String originalFileName, byte[] bytes) {
        Path uploads = uploadDirectory();
        String fileName = originalFileName == null ? "" : Path.of(originalFileName).getFileName().toString();
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".md") && !lower.endsWith(".txt")) {
            throw BusinessException.invalidRequest("只支持 .md 或 .txt 文件。");
        }
        String text = normalize(decodeUtf8(bytes));
        if (text.isBlank()) {
            throw BusinessException.invalidRequest("文件内容为空。");
        }

        String title;
        String body;
        int firstLineEnd = text.indexOf('\n');
        String firstLine = firstLineEnd < 0 ? text : text.substring(0, firstLineEnd);
        if (firstLine.startsWith("# ")) {
            title = firstLine.substring(2).trim();
            body = firstLineEnd < 0 ? "" : text.substring(firstLineEnd + 1);
        } else {
            title = fileName.substring(0, fileName.lastIndexOf('.')).trim();
            body = text;
        }
        title = title.replaceAll("\\s+", " ");
        if (title.isEmpty()) {
            throw BusinessException.invalidRequest("无法确定文档标题，请在第一行写“# 标题”。");
        }
        if (title.length() > TITLE_MAX_CHARS) {
            title = title.substring(0, TITLE_MAX_CHARS);
        }
        if (body.isBlank()) {
            throw BusinessException.invalidRequest("文件只有标题，没有正文。");
        }
        int maxChars = properties.getRetrieval().getUploadMaxChars();
        if (body.length() > maxChars) {
            throw BusinessException.invalidRequest("文件过长，正文最多 " + maxChars + " 字。");
        }
        String finalTitle = title;
        boolean duplicate = index.documents().stream().anyMatch(document -> document.title().equals(finalTitle));
        if (duplicate) {
            throw BusinessException.invalidRequest("已存在同名文档《" + title + "》。");
        }

        String documentId = nextId(uploads);
        String storedName = documentId + "_" + safeFileTitle(title) + ".md";
        LoadedDocument candidate = new LoadedDocument(documentId, title, storedName, body, true);
        if (index.previewChunks(candidate).isEmpty()) {
            throw BusinessException.invalidRequest("文档没有可检索的正文。");
        }

        Path target = uploads.resolve(storedName);
        try {
            Files.createDirectories(uploads);
            Files.writeString(target, "# " + title + "\n" + body, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("保存上传文档失败：" + target, e);
        }
        try {
            index.rebuild();
        } catch (RuntimeException e) {
            deleteQuietly(target);
            throw e;
        }
        return index.document(documentId).orElseThrow();
    }

    /** 删除一篇上传文档并重建索引；预置文档返回 403。 */
    public synchronized void delete(String documentId) {
        KnowledgeDocument document = index.document(documentId)
                .orElseThrow(() -> new BusinessException(ErrorCode.DOCUMENT_NOT_FOUND));
        if (!document.uploaded() || !UPLOAD_ID.matcher(documentId).matches()) {
            throw new BusinessException(ErrorCode.DOCUMENT_READ_ONLY);
        }
        Path uploads = uploadDirectory();
        Path file = uploads.resolve(document.fileName()).normalize();
        if (!file.startsWith(uploads)) {
            throw new BusinessException(ErrorCode.DOCUMENT_READ_ONLY);
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new IllegalStateException("删除上传文档失败：" + file, e);
        }
        index.rebuild();
    }

    private Path uploadDirectory() {
        return loader.uploadDirectory().orElseThrow(() -> new BusinessException(ErrorCode.UPLOAD_DISABLED));
    }

    private static String nextId(Path uploads) {
        int max = 0;
        if (Files.isDirectory(uploads)) {
            try (var stream = Files.list(uploads)) {
                for (Path path : stream.toList()) {
                    Matcher matcher = UPLOAD_FILE.matcher(path.getFileName().toString());
                    if (matcher.matches()) {
                        max = Math.max(max, Integer.parseInt(matcher.group(1)));
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("无法读取上传目录：" + uploads, e);
            }
        }
        if (max >= MAX_UPLOADS) {
            throw BusinessException.invalidRequest("上传文档数量已达上限。");
        }
        return "up%03d".formatted(max + 1);
    }

    private static String decodeUtf8(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes == null ? new byte[0] : bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw BusinessException.invalidRequest("文件不是 UTF-8 编码，请另存为 UTF-8 后再上传。");
        }
    }

    private static String normalize(String text) {
        if (text.startsWith("﻿")) {
            text = text.substring(1);
        }
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** 文件名里只保留文字、数字、下划线和短横线。 */
    private static String safeFileTitle(String title) {
        String safe = title.replaceAll("[^\\p{L}\\p{N}_-]", "");
        return safe.isEmpty() ? "文档" : safe;
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // 回滚失败时保留文件，下次启动会被加载，可在知识库页删除
        }
    }
}
