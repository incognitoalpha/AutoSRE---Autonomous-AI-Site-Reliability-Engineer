package com.autosre.agent.rag;

import com.autosre.agent.model.RootCauseAnalysis;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL implementation of IncidentMemoryService using pgvector for embeddings.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Service
public class IncidentMemoryServiceImpl implements IncidentMemoryService {

    private static final Logger LOG = LoggerFactory.getLogger(IncidentMemoryServiceImpl.class);

    private final JdbcTemplate jdbcTemplate;

    public IncidentMemoryServiceImpl(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void store(RootCauseAnalysis rca) {
        LOG.info("Storing incident: alertId={}, serviceId={}", rca.alertId(), rca.serviceId());

        // TODO: Generate embedding using LangChain4j
        // For now, store with a placeholder embedding
        String sql = """
            INSERT INTO incidents (incident_id, service_id, root_cause, recommended_actions, embedding, detected_at)
            VALUES (?, ?, ?, ?::jsonb, '[0,0,0]'::vector, NOW())
            ON CONFLICT (incident_id) DO NOTHING
            """;

        try {
            String actionsJson = String.format("[%s]",
                String.join(",", rca.recommendedActions().stream()
                    .map(a -> "\"" + a.replace("\"", "\\\"") + "\"")
                    .toList()));

            jdbcTemplate.update(sql,
                rca.alertId(),
                rca.serviceId(),
                rca.rootCause(),
                actionsJson
            );

            LOG.info("Successfully stored incident: alertId={}", rca.alertId());
        } catch (Exception e) {
            LOG.error("Failed to store incident: alertId={}, error={}", rca.alertId(), e.getMessage(), e);
            throw new RuntimeException("Failed to store incident", e);
        }
    }

    @Override
    public List<HistoricalIncidentMatch> findSimilar(String query, int limit) {
        LOG.info("Finding similar incidents: query={}, limit={}", query, limit);

        // TODO: Implement vector similarity search using pgvector
        // For now, return empty list
        return new ArrayList<>();
    }

    @Override
    public List<HistoricalIncidentMatch> findByServiceId(String serviceId, int limit) {
        LOG.info("Finding incidents by serviceId: serviceId={}, limit={}", serviceId, limit);

        String sql = """
            SELECT incident_id, service_id, root_cause, recommended_actions, detected_at
            FROM incidents
            WHERE service_id = ?
            ORDER BY detected_at DESC
            LIMIT ?
            """;

        try {
            return jdbcTemplate.query(sql,
                (rs, rowNum) -> new HistoricalIncidentMatch(
                    rs.getString("incident_id"),
                    rs.getString("service_id"),
                    rs.getString("root_cause"),
                    List.of(), // TODO: Parse JSON array
                    1.0, // Exact match
                    rs.getString("detected_at")
                ),
                serviceId,
                limit
            );
        } catch (Exception e) {
            LOG.error("Failed to find incidents by serviceId: serviceId={}, error={}", serviceId, e.getMessage(), e);
            return new ArrayList<>();
        }
    }
}
