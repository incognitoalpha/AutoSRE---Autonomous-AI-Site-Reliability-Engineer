package com.autosre.agent.rag;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * PostgreSQL implementation of RunbookRetrievalService using pgvector for semantic search.
 * Queries the {@code runbook_chunks} table populated by the runbook seeding script.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Service
public class RunbookRetrievalServiceImpl implements RunbookRetrievalService {

    private static final Logger LOG = LoggerFactory.getLogger(RunbookRetrievalServiceImpl.class);

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingModel embeddingModel;

    /**
     * Creates the runbook retrieval service.
     *
     * @param jdbcTemplate database access for runbook chunks
     * @param embeddingModel model used to embed search queries
     */
    public RunbookRetrievalServiceImpl(JdbcTemplate jdbcTemplate, EmbeddingModel embeddingModel) {
        if (jdbcTemplate == null) {
            throw new IllegalArgumentException("jdbcTemplate must not be null");
        }
        if (embeddingModel == null) {
            throw new IllegalArgumentException("embeddingModel must not be null");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.embeddingModel = embeddingModel;
    }

    @Override
    public List<RunbookChunk> retrieveRelevantRunbooks(String query, int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }
        LOG.info("Retrieving relevant runbooks: query={}, limit={}", query, limit);

        try {
            Response<Embedding> response = embeddingModel.embed(query);
            if (response == null || response.content() == null) {
                LOG.warn("Embedding model returned no embedding for runbook query");
                return List.of();
            }
            String vectorLiteral = PgVectorUtils.toVectorLiteral(response.content().vector());

            String sql = """
                SELECT runbook_name, chunk_index, content,
                       1 - (embedding <=> ?::vector) AS similarity
                FROM runbook_chunks
                WHERE embedding IS NOT NULL
                ORDER BY embedding <=> ?::vector
                LIMIT ?
                """;

            return jdbcTemplate.query(sql,
                (rs, rowNum) -> {
                    String title = rs.getString("runbook_name");
                    String content = rs.getString("content");
                    if (title == null || title.isBlank() || content == null || content.isBlank()) {
                        return null;
                    }
                    String section = "Chunk " + rs.getInt("chunk_index");
                    return new RunbookChunk(
                        title,
                        content,
                        PgVectorUtils.clampSimilarity(rs.getDouble("similarity")),
                        section
                    );
                },
                vectorLiteral,
                vectorLiteral,
                limit
            ).stream().filter(chunk -> chunk != null).toList();
        } catch (Exception e) {
            LOG.error("Failed to retrieve relevant runbooks: error={}", e.getMessage(), e);
            return List.of();
        }
    }
}
