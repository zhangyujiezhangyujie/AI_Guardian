package com.aiguardian.infrastructure.lucene;

import com.aiguardian.config.AiGuardianProperties;
import com.aiguardian.domain.model.Evidence;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StoredField;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * 内存 Lucene 索引（契约 6.5）：应用启动时用 {@link ByteBuffersDirectory} 构建，
 * 索引与查询共用同一个 {@link SmartChineseAnalyzer}，相似度显式使用 {@link BM25Similarity}。
 *
 * <p>上传或删除文档后调用 {@link #rebuild()} 整体重建（契约 7.12）：新索引建好后一次性替换，
 * 正在进行的检索继续使用旧索引；旧索引在下一次重建时关闭。
 */
@Component
@Profile("!stub")
public class KnowledgeBaseIndex {

    private static final String FIELD_SEARCH = "searchText";

    private final AiGuardianProperties properties;
    private final KnowledgeBaseLoader loader;
    private final Chunker chunker;

    /** 当前索引；整体替换，读取方只取一次引用。 */
    private volatile Snapshot current;
    /** 上一份索引，留一代给仍在使用它的检索，下次重建时关闭。 */
    private Snapshot retired;

    public KnowledgeBaseIndex(AiGuardianProperties properties, KnowledgeBaseLoader loader, Chunker chunker) {
        this.properties = properties;
        this.loader = loader;
        this.chunker = chunker;
    }

    @PostConstruct
    public void build() {
        rebuild();
    }

    /** 重新加载全部文档并构建索引；失败时抛出异常，当前索引保持不变。 */
    public synchronized void rebuild() {
        Snapshot next = createSnapshot(loader.loadAll());
        Snapshot previous = current;
        current = next;
        closeQuietly(retired);
        retired = previous;
    }

    /** 只校验一篇文档能否被切分（上传前检查用），不改动索引。 */
    public List<Evidence> previewChunks(LoadedDocument document) {
        return chunker.chunk(document);
    }

    private Snapshot createSnapshot(List<LoadedDocument> loaded) {
        List<KnowledgeDocument> built = new ArrayList<>(loaded.size());
        List<Evidence> chunks = new ArrayList<>();
        for (LoadedDocument document : loaded) {
            List<Evidence> documentChunks = chunker.chunk(document);
            chunks.addAll(documentChunks);
            built.add(new KnowledgeDocument(document.documentId(), document.title(), document.fileName(),
                    document.body(), List.copyOf(documentChunks), document.uploaded()));
        }
        built.sort(Comparator.comparing(KnowledgeDocument::documentId));

        Analyzer analyzer = createAnalyzer();
        Directory directory = new ByteBuffersDirectory();
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setSimilarity(new BM25Similarity());
        try (IndexWriter writer = new IndexWriter(directory, config)) {
            for (Evidence chunk : chunks) {
                writer.addDocument(toDocument(chunk));
            }
        } catch (IOException e) {
            closeQuietly(analyzer);
            closeQuietly(directory);
            throw new IllegalStateException("构建 Lucene 索引失败：" + loader.directory(), e);
        }

        DirectoryReader reader;
        try {
            reader = DirectoryReader.open(directory);
        } catch (IOException e) {
            closeQuietly(analyzer);
            closeQuietly(directory);
            throw new IllegalStateException("打开 Lucene 索引失败：" + loader.directory(), e);
        }
        IndexSearcher searcher = new IndexSearcher(reader);
        searcher.setSimilarity(new BM25Similarity());

        Map<String, Evidence> byId = new LinkedHashMap<>();
        for (KnowledgeDocument document : built) {
            for (Evidence chunk : document.chunks()) {
                byId.put(chunk.getEvidenceId(), chunk);
            }
        }
        return new Snapshot(analyzer, directory, reader, searcher, Map.copyOf(byId), List.copyOf(built));
    }

    /** 索引与查询共用同一个分析器实例；单独抽出便于调参实验替换停用词集合。 */
    protected Analyzer createAnalyzer() {
        return new SmartChineseAnalyzer(new CharArraySet(properties.getRetrieval().getStopwords(), true));
    }

    /** 按 BM25 分数降序返回最多 topK 条，丢弃低于 {@code min-score} 的结果。 */
    public List<Evidence> search(String query, int topK) throws IOException, ParseException {
        Snapshot snapshot = current;
        if (snapshot == null) {
            throw new IllegalStateException("索引尚未构建");
        }
        if (query == null || query.isBlank() || topK <= 0) {
            return List.of();
        }
        QueryParser parser = new QueryParser(FIELD_SEARCH, snapshot.analyzer());
        Query parsed = parser.parse(QueryParser.escape(query));
        TopDocs topDocs = snapshot.searcher().search(parsed, topK);
        double minScore = properties.getRetrieval().getMinScore();
        List<Evidence> result = new ArrayList<>(topDocs.scoreDocs.length);
        int rank = 1;
        for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
            if (scoreDoc.score < minScore) {
                continue;
            }
            Document document = snapshot.searcher().doc(scoreDoc.doc);
            result.add(Evidence.builder()
                    .evidenceId(document.get("evidenceId"))
                    .documentId(document.get("documentId"))
                    .documentTitle(document.get("documentTitle"))
                    .section(document.get("section"))
                    .content(document.get("content"))
                    .score(scoreDoc.score)
                    .rank(rank++)
                    .build());
        }
        return result;
    }

    public Optional<Evidence> findById(String evidenceId) {
        Snapshot snapshot = current;
        return evidenceId == null || snapshot == null ? Optional.empty()
                : Optional.ofNullable(snapshot.byId().get(evidenceId)).map(KnowledgeBaseIndex::copy);
    }

    public List<KnowledgeDocument> documents() {
        Snapshot snapshot = current;
        if (snapshot == null) {
            return List.of();
        }
        return snapshot.documents().stream()
                .map(document -> new KnowledgeDocument(document.documentId(), document.title(), document.fileName(),
                        document.body(), document.chunks().stream().map(KnowledgeBaseIndex::copy).toList(),
                        document.uploaded()))
                .toList();
    }

    public Optional<KnowledgeDocument> document(String documentId) {
        Snapshot snapshot = current;
        return documentId == null || snapshot == null ? Optional.empty()
                : snapshot.documents().stream().filter(document -> document.documentId().equals(documentId)).findFirst();
    }

    @PreDestroy
    public synchronized void close() {
        closeQuietly(retired);
        closeQuietly(current);
        retired = null;
        current = null;
    }

    /** 返回副本，避免调用方修改 Evidence 影响索引内部数据。 */
    private static Evidence copy(Evidence source) {
        return Evidence.builder()
                .evidenceId(source.getEvidenceId())
                .documentId(source.getDocumentId())
                .documentTitle(source.getDocumentTitle())
                .section(source.getSection())
                .content(source.getContent())
                .score(source.getScore())
                .rank(source.getRank())
                .build();
    }

    private Document toDocument(Evidence chunk) {
        Document document = new Document();
        document.add(new StringField("evidenceId", chunk.getEvidenceId(), Field.Store.YES));
        document.add(new StringField("documentId", chunk.getDocumentId(), Field.Store.YES));
        document.add(new StoredField("documentTitle", chunk.getDocumentTitle()));
        if (chunk.getSection() != null) {
            document.add(new StoredField("section", chunk.getSection()));
        }
        document.add(new StoredField("content", chunk.getContent()));
        String searchText = chunk.getDocumentTitle() + " "
                + (chunk.getSection() == null ? "" : chunk.getSection()) + " "
                + chunk.getContent();
        document.add(new TextField(FIELD_SEARCH, searchText, Field.Store.NO));
        return document;
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 关闭阶段忽略异常
        }
    }

    /** 一份完整的索引：分析器、目录、读取器与文档表，整体创建、整体替换。 */
    private record Snapshot(Analyzer analyzer, Directory directory, DirectoryReader reader, IndexSearcher searcher,
            Map<String, Evidence> byId, List<KnowledgeDocument> documents) implements AutoCloseable {

        @Override
        public void close() {
            closeQuietly(reader);
            closeQuietly(analyzer);
            closeQuietly(directory);
        }
    }
}
