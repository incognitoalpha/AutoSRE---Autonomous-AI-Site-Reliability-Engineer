package com.autosre.agent.config;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic, dependency-free {@link EmbeddingModel} used when no remote
 * embedding provider is configured. It hashes lower-cased alphanumeric tokens
 * into a fixed-size feature vector using signed 32-bit FNV-1a hashing and
 * normalizes the result to unit length, so texts sharing tokens have positive
 * cosine similarity without requiring a second API key.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
public class LocalHashingEmbeddingModel implements EmbeddingModel {

    /** Default vector size matching the pgvector {@code vector(1536)} schema. */
    public static final int DEFAULT_DIMENSIONS = 1536;

    private static final int FNV_OFFSET_BASIS = 0x811c9dc5;
    private static final int FNV_PRIME = 0x01000193;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[a-z0-9]+");

    private final int dimensions;

    /**
     * Creates a local hashing embedding model with the default 1536 dimensions.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     */
    public LocalHashingEmbeddingModel() {
        this(DEFAULT_DIMENSIONS);
    }

    /**
     * Creates a local hashing embedding model with the requested vector size.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     *
     * @param dimensions number of dimensions in each embedding vector
     * @throws IllegalArgumentException if dimensions is zero or negative
     */
    public LocalHashingEmbeddingModel(int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalArgumentException("dimensions must be greater than zero");
        }
        this.dimensions = dimensions;
    }

    /**
     * Embeds a batch of text segments deterministically.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     *
     * @param textSegments segments to embed, in order
     * @return response containing one embedding per input segment
     * @throws IllegalArgumentException if textSegments is null
     */
    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        if (textSegments == null) {
            throw new IllegalArgumentException("textSegments must not be null");
        }
        List<Embedding> embeddings = new ArrayList<>(textSegments.size());
        for (TextSegment segment : textSegments) {
            String text = segment == null ? "" : segment.text();
            embeddings.add(embedText(text));
        }
        return Response.from(embeddings);
    }

    /**
     * Returns the number of dimensions produced by this model.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     *
     * @return embedding vector dimension count
     */
    @Override
    public int dimension() {
        return dimensions;
    }

    private Embedding embedText(String text) {
        float[] vector = new float[dimensions];
        if (text == null || text.isBlank()) {
            return Embedding.from(vector);
        }

        String normalized = text.toLowerCase(Locale.ROOT);
        Matcher matcher = TOKEN_PATTERN.matcher(normalized);
        while (matcher.find()) {
            int hash = fnv1a(matcher.group());
            long unsignedHash = Integer.toUnsignedLong(hash);
            int index = (int) (unsignedHash % dimensions);
            float sign = ((hash >>> 16) & 1) == 0 ? 1.0f : -1.0f;
            vector[index] += sign;
        }

        normalize(vector);
        return Embedding.from(vector);
    }

    private static int fnv1a(String token) {
        int hash = FNV_OFFSET_BASIS;
        for (byte value : token.getBytes(StandardCharsets.UTF_8)) {
            hash ^= (value & 0xff);
            hash *= FNV_PRIME;
        }
        return hash;
    }

    private static void normalize(float[] vector) {
        double sumOfSquares = 0.0;
        for (float value : vector) {
            sumOfSquares += value * value;
        }
        if (sumOfSquares == 0.0) {
            return;
        }
        float norm = (float) Math.sqrt(sumOfSquares);
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }
}
