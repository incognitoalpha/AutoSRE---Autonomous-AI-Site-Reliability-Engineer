package com.autosre.agent.rag;

import com.autosre.common.util.JsonUtils;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shared helpers for working with pgvector literals and JSON columns in the
 * ai-agent-service RAG implementations.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
final class PgVectorUtils {

    private static final Logger LOG = LoggerFactory.getLogger(PgVectorUtils.class);

    private PgVectorUtils() {
        // Utility class, no instantiation
    }

    /**
     * Formats a float vector as a pgvector literal, for example {@code [0.1,0.2]}.
     *
     * @param vector the embedding vector
     * @return pgvector-compatible literal
     * @throws IllegalArgumentException if the vector is null or empty
     */
    static String toVectorLiteral(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("Embedding vector must not be null or empty");
        }
        StringBuilder builder = new StringBuilder(vector.length * 10 + 2);
        builder.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(vector[i]);
        }
        builder.append(']');
        return builder.toString();
    }

    /**
     * Normalizes a cosine similarity value into the [0.0, 1.0] range expected
     * by the service records, treating NaN as zero.
     *
     * @param similarity raw similarity value
     * @return clamped similarity score
     */
    static double clampSimilarity(double similarity) {
        if (Double.isNaN(similarity)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, similarity));
    }

    /**
     * Parses a JSON array of strings stored in a JSONB column. Returns an empty
     * list when the value is null, blank, or malformed.
     *
     * @param json the raw JSON column value
     * @return parsed list of strings
     */
    static List<String> parseStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<String> parsed = JsonUtils.getMapper()
                    .readValue(json, new TypeReference<List<String>>() { });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            LOG.warn("Failed to parse JSON string array: {}", e.getMessage());
            return List.of();
        }
    }
}
