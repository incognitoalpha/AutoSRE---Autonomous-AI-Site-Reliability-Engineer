package com.autosre.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.output.Response;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link LocalHashingEmbeddingModel}.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
class LocalHashingEmbeddingModelTest {

    @Test
    @DisplayName("Should reject non-positive dimensions")
    void rejectsInvalidDimensions() {
        assertThatThrownBy(() -> new LocalHashingEmbeddingModel(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LocalHashingEmbeddingModel(-3))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Should default to 1536 dimensions")
    void defaultsTo1536Dimensions() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel();

        assertThat(model.dimension()).isEqualTo(1536);
    }

    @Test
    @DisplayName("Should produce deterministic normalized embeddings")
    void producesDeterministicNormalizedEmbeddings() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel(128);

        float[] first = model.embed("Payment latency spike in payment-service").content().vector();
        float[] second = model.embed("Payment latency spike in payment-service").content().vector();

        assertThat(first).hasSize(128);
        assertThat(first).isEqualTo(second);
        double norm = 0.0;
        for (float value : first) {
            norm += value * value;
        }
        assertThat(Math.sqrt(norm)).isCloseTo(1.0, within(0.0001));
    }

    @Test
    @DisplayName("Should score related texts higher than unrelated texts")
    void scoresRelatedTextsHigherThanUnrelated() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel(512);
        float[] query = model.embed("payment service high latency request load").content().vector();
        float[] related = model.embed("high request latency on payment service").content().vector();
        float[] unrelated = model.embed("kafka broker disk saturation logs").content().vector();

        assertThat(cosine(query, related)).isGreaterThan(cosine(query, unrelated));
    }

    @Test
    @DisplayName("Should return zero vector for null or blank text")
    void blankTextReturnsZeroVector() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel(32);

        List<Embedding> embeddings = model.embedAll(java.util.Arrays.asList(
                (TextSegment) null, TextSegment.from("valid"))).content();

        assertThat(embeddings.get(0).vector()).hasSize(32);
        for (float value : embeddings.get(0).vector()) {
            assertThat(value).isZero();
        }
        assertThat(embeddings.get(1).vector()).hasSize(32);
    }

    @Test
    @DisplayName("Should embed batches in input order")
    void embedsBatchInOrder() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel(64);
        List<TextSegment> segments = List.of(
                TextSegment.from("first payment incident"),
                TextSegment.from("second kafka incident"));

        Response<List<Embedding>> response = model.embedAll(segments);

        assertThat(response.content()).hasSize(2);
        assertThat(response.content().get(0).vector())
                .isEqualTo(model.embed("first payment incident").content().vector());
        assertThat(response.content().get(1).vector())
                .isEqualTo(model.embed("second kafka incident").content().vector());
    }

    @Test
    @DisplayName("Should reject null batch input")
    void rejectsNullBatchInput() {
        LocalHashingEmbeddingModel model = new LocalHashingEmbeddingModel(32);

        assertThatThrownBy(() -> model.embedAll(null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static double cosine(float[] left, float[] right) {
        double dot = 0.0;
        double leftNorm = 0.0;
        double rightNorm = 0.0;
        for (int i = 0; i < left.length; i++) {
            dot += left[i] * right[i];
            leftNorm += left[i] * left[i];
            rightNorm += right[i] * right[i];
        }
        return dot / (Math.sqrt(leftNorm) * Math.sqrt(rightNorm));
    }
}
