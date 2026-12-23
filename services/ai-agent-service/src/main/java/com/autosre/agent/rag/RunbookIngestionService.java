package com.autosre.agent.rag;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Ingests markdown runbooks from the classpath into the {@code runbook_chunks}
 * pgvector table so that the retrieval service can perform semantic search.
 * Runs once when the application is ready and is safe to re-run because
 * inserts upsert by runbook name and chunk index.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Service
public class RunbookIngestionService {

    private static final Logger LOG = LoggerFactory.getLogger(RunbookIngestionService.class);
    private static final String RUNBOOK_PATTERN = "classpath*:runbooks/*.md";

    private final JdbcTemplate jdbcTemplate;
    private final EmbeddingModel embeddingModel;

    /**
     * Creates the runbook ingestion service.
     *
     * @param jdbcTemplate database access for runbook chunks
     * @param embeddingModel model used to embed runbook content
     */
    public RunbookIngestionService(JdbcTemplate jdbcTemplate, EmbeddingModel embeddingModel) {
        if (jdbcTemplate == null) {
            throw new IllegalArgumentException("jdbcTemplate must not be null");
        }
        if (embeddingModel == null) {
            throw new IllegalArgumentException("embeddingModel must not be null");
        }
        this.jdbcTemplate = jdbcTemplate;
        this.embeddingModel = embeddingModel;
    }

    /**
     * Triggers runbook ingestion on application startup, logging failures
     * without preventing the service from starting.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        int ingested = ingestRunbooks();
        LOG.info("Runbook ingestion complete: chunks ingested={}", ingested);
    }

    /**
     * Reads all classpath runbooks, splits them into heading-based chunks,
     * embeds each chunk, and upserts it into {@code runbook_chunks}.
     *
     * @return number of successfully ingested chunks
     */
    public int ingestRunbooks() {
        int ingested = 0;
        try {
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources(RUNBOOK_PATTERN);
            for (Resource resource : resources) {
                String filename = resource.getFilename();
                if (filename == null || filename.isBlank()) {
                    continue;
                }
                String runbookName = filename.endsWith(".md")
                        ? filename.substring(0, filename.length() - 3)
                        : filename;
                String markdown = resource.getContentAsString(StandardCharsets.UTF_8);
                List<RunbookChunkDraft> chunks = splitIntoChunks(markdown);
                for (int i = 0; i < chunks.size(); i++) {
                    RunbookChunkDraft chunk = chunks.get(i);
                    if (ingestChunk(runbookName, i, chunk)) {
                        ingested++;
                    }
                }
            }
        } catch (IOException e) {
            LOG.error("Failed to read runbook resources: {}", e.getMessage(), e);
        }
        return ingested;
    }

    private boolean ingestChunk(String runbookName, int chunkIndex, RunbookChunkDraft chunk) {
        try {
            Response<Embedding> response = embeddingModel.embed(
                    chunk.section() + "\n" + chunk.content());
            if (response == null || response.content() == null) {
                LOG.warn("Embedding model returned no embedding for runbook={} chunk={}",
                        runbookName, chunkIndex);
                return false;
            }
            String vectorLiteral = PgVectorUtils.toVectorLiteral(response.content().vector());
            jdbcTemplate.update("""
                    INSERT INTO runbook_chunks
                        (runbook_name, chunk_index, section, content, embedding)
                    VALUES (?, ?, ?, ?, ?::vector)
                    ON CONFLICT (runbook_name, chunk_index) DO UPDATE SET
                        section = EXCLUDED.section,
                        content = EXCLUDED.content,
                        embedding = EXCLUDED.embedding
                    """,
                    runbookName,
                    chunkIndex,
                    chunk.section(),
                    chunk.content(),
                    vectorLiteral);
            return true;
        } catch (Exception e) {
            LOG.error("Failed to ingest runbook={} chunk={}: {}",
                    runbookName, chunkIndex, e.getMessage(), e);
            return false;
        }
    }

    private List<RunbookChunkDraft> splitIntoChunks(String markdown) {
        List<RunbookChunkDraft> chunks = new ArrayList<>();
        if (markdown == null || markdown.isBlank()) {
            return chunks;
        }
        String[] lines = markdown.split("\\R");
        String currentSection = "Overview";
        StringBuilder content = new StringBuilder();
        boolean hasContent = false;
        for (String line : lines) {
            if (line.startsWith("# ") || line.startsWith("## ")) {
                if (hasContent) {
                    chunks.add(new RunbookChunkDraft(currentSection,
                            content.toString().trim()));
                    content.setLength(0);
                    hasContent = false;
                }
                currentSection = line.replaceFirst("^#+\\s*", "").trim();
                if (currentSection.isEmpty()) {
                    currentSection = "Section";
                }
            } else {
                content.append(line).append('\n');
                if (!line.isBlank()) {
                    hasContent = true;
                }
            }
        }
        if (hasContent) {
            chunks.add(new RunbookChunkDraft(currentSection, content.toString().trim()));
        }
        return chunks;
    }

    private record RunbookChunkDraft(String section, String content) {
    }
}
