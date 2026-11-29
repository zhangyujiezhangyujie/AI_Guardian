package com.aiguardian.infrastructure.lucene;

/**
 * 从 knowledge-base 目录（或上传目录）加载到的一篇文档。
 *
 * @param body 去掉第一行 {@code # 标题} 之后的正文，保留原有空行
 * @param uploaded 是否为通过接口上传的文档（契约 7.12），预置文档为 false
 */
public record LoadedDocument(String documentId, String title, String fileName, String body, boolean uploaded) {

    public LoadedDocument(String documentId, String title, String fileName, String body) {
        this(documentId, title, fileName, body, false);
    }
}
