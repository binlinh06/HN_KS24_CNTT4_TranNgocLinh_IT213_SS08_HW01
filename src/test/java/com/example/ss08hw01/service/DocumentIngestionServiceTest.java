package com.example.ss08hw01.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;

class DocumentIngestionServiceTest {

    private final VectorStore vectorStore = mock(VectorStore.class);
    private final DocumentIngestionService service = new DocumentIngestionService(this.vectorStore);

    @Test
    void ingestsMarkdownWithDynamicMetadata() {
        int chunkCount = this.service.ingest(
                new ClassPathResource("documents/quy-trinh-doi-tra.md"),
                "doi-tra");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass(List.class);
        verify(this.vectorStore).add(captor.capture());

        List<Document> chunks = captor.getValue();
        assertThat(chunkCount).isEqualTo(chunks.size());
        assertThat(chunks).isNotEmpty().allSatisfy(chunk -> {
            assertThat(chunk.getMetadata()).containsEntry("category", "doi-tra");
            assertThat(chunk.getMetadata()).containsEntry("source_file", "quy-trinh-doi-tra.md");
        });
    }

    @Test
    void rejectsUnsupportedFileFormatBeforeWriting() {
        ByteArrayResource resource = new ByteArrayResource("not markdown".getBytes()) {
            @Override
            public String getFilename() {
                return "quy-trinh.txt";
            }
        };

        assertThatThrownBy(() -> this.service.ingest(resource, "doi-tra"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("quy-trinh.txt")
                .hasRootCauseMessage("Định dạng không hợp lệ; chỉ chấp nhận .md hoặc .markdown");

        verify(this.vectorStore, never()).add(anyList());
    }

    @Test
    void rejectsMissingFileBeforeWriting() {
        ClassPathResource missingResource = new ClassPathResource("documents/khong-ton-tai.md");

        assertThatThrownBy(() -> this.service.ingest(missingResource, "doi-tra"))
                .isInstanceOf(IllegalStateException.class)
                .hasRootCauseMessage("File tài liệu không tồn tại hoặc không thể đọc");

        verify(this.vectorStore, never()).add(anyList());
    }
}
