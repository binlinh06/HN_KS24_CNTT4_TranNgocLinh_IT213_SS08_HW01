package com.example.ss08hw01.service;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.markdown.MarkdownDocumentReader;
import org.springframework.ai.reader.markdown.config.MarkdownDocumentReaderConfig;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
public class DocumentIngestionService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private static final int CHUNK_SIZE = 600;
    private static final int MIN_CHUNK_SIZE_CHARS = 120;
    private static final int MAX_NUM_CHUNKS = 10_000;

    private final VectorStore vectorStore;
    private final TokenTextSplitter textSplitter;

    public DocumentIngestionService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
        this.textSplitter = TokenTextSplitter.builder()
                .withChunkSize(CHUNK_SIZE)
                .withMinChunkSizeChars(MIN_CHUNK_SIZE_CHARS)
                .withMaxNumChunks(MAX_NUM_CHUNKS)
                .withKeepSeparator(true)
                .build();
    }

    /**
     * Reads, chunks and persists one Markdown resource.
     *
     * @param resource Markdown file to ingest
     * @param category business category attached to every generated chunk
     * @return number of chunks written to the vector store
     */
    @Transactional
    public int ingest(Resource resource, String category) {
        String sourceFile = resource == null ? null : resource.getFilename();

        try {
            validate(resource, category, sourceFile);

            String normalizedCategory = category.trim();
            log.info("Bắt đầu nạp tài liệu: source_file={}, category={}", sourceFile, normalizedCategory);

            MarkdownDocumentReaderConfig readerConfig = MarkdownDocumentReaderConfig.builder()
                    .withHorizontalRuleCreateDocument(true)
                    .withIncludeCodeBlock(true)
                    .withIncludeBlockquote(true)
                    .withAdditionalMetadata("category", normalizedCategory)
                    .withAdditionalMetadata("source_file", sourceFile)
                    .build();

            MarkdownDocumentReader reader = new MarkdownDocumentReader(resource, readerConfig);
            List<Document> documents = reader.read();
            if (documents.isEmpty()) {
                throw new IllegalArgumentException("Tài liệu Markdown không có nội dung có thể nạp");
            }

            List<Document> chunks = this.textSplitter.apply(documents);
            if (chunks.isEmpty()) {
                throw new IllegalArgumentException("Tài liệu không tạo được chunk hợp lệ");
            }

            this.vectorStore.add(chunks);

            log.info("Nạp tài liệu thành công: source_file={}, category={}, documents={}, chunks={}",
                    sourceFile, normalizedCategory, documents.size(), chunks.size());
            return chunks.size();
        }
        catch (RuntimeException ex) {
            log.error("Nạp tài liệu thất bại: source_file={}, category={}, reason={}",
                    sourceFile, category, ex.getMessage(), ex);
            // Rethrow a runtime exception so Spring marks the transaction for rollback.
            throw new IllegalStateException("Không thể nạp tài liệu Markdown: " + sourceFile, ex);
        }
    }

    private static void validate(Resource resource, String category, String sourceFile) {
        if (resource == null || !resource.exists() || !resource.isReadable()) {
            throw new IllegalArgumentException("File tài liệu không tồn tại hoặc không thể đọc");
        }
        if (!StringUtils.hasText(category)) {
            throw new IllegalArgumentException("Metadata category không được để trống");
        }
        if (!StringUtils.hasText(sourceFile)) {
            throw new IllegalArgumentException("Không xác định được tên file tài liệu");
        }

        String lowerCaseFileName = sourceFile.toLowerCase(Locale.ROOT);
        if (!lowerCaseFileName.endsWith(".md") && !lowerCaseFileName.endsWith(".markdown")) {
            throw new IllegalArgumentException("Định dạng không hợp lệ; chỉ chấp nhận .md hoặc .markdown");
        }
    }
}
