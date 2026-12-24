package com.autosre.agent.config;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures LangChain4j chat and embedding models for the AI agent service.
 * Chat completions use Anthropic Claude; embeddings use an OpenAI-compatible
 * embeddings endpoint because Anthropic does not expose an embeddings API.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Configuration
public class LangChainConfig {

    @Value("${langchain4j.anthropic.api-key}")
    private String apiKey;

    @Value("${langchain4j.anthropic.model}")
    private String modelName;

    @Value("${langchain4j.anthropic.max-tokens}")
    private int maxTokens;

    @Value("${langchain4j.anthropic.temperature}")
    private double temperature;

    @Value("${langchain4j.embedding.api-key:}")
    private String embeddingApiKey;

    @Value("${langchain4j.embedding.model:text-embedding-3-small}")
    private String embeddingModelName;

    @Value("${langchain4j.embedding.base-url:}")
    private String embeddingBaseUrl;

    @Value("${langchain4j.anthropic.base-url:}")
    private String anthropicBaseUrl;

    /**
     * Creates the Anthropic chat model for LLM-based agent reasoning.
     *
     * @return configured {@link AnthropicChatModel} instance
     */
    @Bean
    public AnthropicChatModel anthropicChatModel() {
        AnthropicChatModel.AnthropicChatModelBuilder builder = AnthropicChatModel.builder()
                .apiKey(apiKey)
                .modelName(modelName)
                .maxTokens(maxTokens)
                .temperature(temperature);
        if (anthropicBaseUrl != null && !anthropicBaseUrl.isBlank()) {
            builder.baseUrl(anthropicBaseUrl);
        }
        return builder.build();
    }

    /**
     * Creates the embedding model used for incident and runbook vectors.
     * Uses the configured OpenAI-compatible embeddings provider; when no
     * dedicated embedding key is set, falls back to the configured API key
     * for compatibility with single-key deployments.
     *
     * @return configured embedding model for RAG ingestion and search
     */
    @Bean
    public EmbeddingModel embeddingModel() {
        String resolvedApiKey = (embeddingApiKey != null && !embeddingApiKey.isBlank())
                ? embeddingApiKey
                : apiKey;
        OpenAiEmbeddingModel.OpenAiEmbeddingModelBuilder builder = OpenAiEmbeddingModel.builder()
                .apiKey(resolvedApiKey)
                .modelName(embeddingModelName);
        if (embeddingBaseUrl != null && !embeddingBaseUrl.isBlank()) {
            builder.baseUrl(embeddingBaseUrl);
        }
        return builder.build();
    }
}
