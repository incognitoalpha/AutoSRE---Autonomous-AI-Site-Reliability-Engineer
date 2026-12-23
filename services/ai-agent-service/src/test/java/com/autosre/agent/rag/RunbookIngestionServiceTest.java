package com.autosre.agent.rag;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RunbookIngestionServiceTest {

    @Test
    @DisplayName("Ingests classpath runbooks and upserts chunks with embeddings")
    void ingestsRunbookChunks() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        when(embeddingModel.embed(anyString()))
                .thenReturn(Response.from(Embedding.from(new float[] {0.1f, 0.2f})));
        when(jdbcTemplate.update(contains("INSERT INTO runbook_chunks"), any(Object[].class)))
                .thenReturn(1);

        RunbookIngestionService service = new RunbookIngestionService(jdbcTemplate, embeddingModel);

        int ingested = service.ingestRunbooks();

        assertTrue(ingested > 0, "Expected at least one runbook chunk to be ingested");
    }

    @Test
    @DisplayName("Skips chunk when embedding model returns null response")
    void skipsNullEmbeddingResponse() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        when(embeddingModel.embed(anyString())).thenReturn(null);

        RunbookIngestionService service = new RunbookIngestionService(jdbcTemplate, embeddingModel);

        assertTrue(service.ingestRunbooks() == 0);
        org.mockito.Mockito.verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("Rejects null constructor dependencies")
    void rejectsNullDependencies() {
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RunbookIngestionService(null, embeddingModel));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RunbookIngestionService(jdbcTemplate, null));
    }

    @Test
    @DisplayName("Uses vector literal parameter for embedding")
    void usesVectorLiteralParameter() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
        when(embeddingModel.embed(anyString()))
                .thenReturn(Response.from(Embedding.from(new float[] {0.5f})));
        when(jdbcTemplate.update(contains("INSERT INTO runbook_chunks"), any(Object[].class)))
                .thenReturn(1);

        RunbookIngestionService service = new RunbookIngestionService(jdbcTemplate, embeddingModel);
        service.ingestRunbooks();

        org.mockito.Mockito.verify(jdbcTemplate, org.mockito.Mockito.atLeastOnce())
                .update(contains("ON CONFLICT (runbook_name, chunk_index)"),
                        any(Object[].class));
        org.mockito.Mockito.verify(embeddingModel, org.mockito.Mockito.atLeastOnce())
                .embed(anyString());
    }
}
