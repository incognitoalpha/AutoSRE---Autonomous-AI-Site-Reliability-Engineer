package com.autosre.agent.config;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures LangChain4j chat and embedding models for the AI agent service.
 * Chat completions support Anthropic Claude, OpenAI, and Groq through their
 * native or OpenAI-compatible APIs. When no explicit provider is supplied,
 * {@code LLM_PROVIDER=auto} selects the first configured key in the order
 * Anthropic, OpenAI, Groq. Embeddings use an OpenAI-compatible endpoint when
 * an OpenAI/embedding key or custom embedding base URL is configured, and
 * otherwise fall back to a local deterministic hashing embedding model so a
 * single Anthropic or Groq key is sufficient to run the service.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Configuration
public class LangChainConfig {

    private static final Logger LOG = LoggerFactory.getLogger(LangChainConfig.class);
    private static final String PROVIDER_AUTO = "auto";
    private static final String PROVIDER_ANTHROPIC = "anthropic";
    private static final String PROVIDER_OPENAI = "openai";
    private static final String PROVIDER_GROQ = "groq";
    private static final String EMBEDDING_OPENAI = "openai";
    private static final String EMBEDDING_LOCAL = "local";
    private static final String DEFAULT_ANTHROPIC_MODEL = "claude-sonnet-4-20250514";
    private static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    private static final String DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile";
    private static final String DEFAULT_GROQ_BASE_URL = "https://api.groq.com/openai/v1";
    private static final String DEFAULT_EMBEDDING_MODEL = "text-embedding-3-small";
    private static final int DEFAULT_MAX_TOKENS = 4096;
    private static final double DEFAULT_TEMPERATURE = 0.1;

    @Value("${langchain4j.provider:auto}")
    private String provider = PROVIDER_AUTO;

    @Value("${langchain4j.anthropic.api-key:}")
    private String anthropicApiKey = "";

    @Value("${langchain4j.anthropic.model:claude-sonnet-4-20250514}")
    private String anthropicModelName = DEFAULT_ANTHROPIC_MODEL;

    @Value("${langchain4j.anthropic.max-tokens:4096}")
    private int anthropicMaxTokens = DEFAULT_MAX_TOKENS;

    @Value("${langchain4j.anthropic.temperature:0.1}")
    private double anthropicTemperature = DEFAULT_TEMPERATURE;

    @Value("${langchain4j.anthropic.base-url:}")
    private String anthropicBaseUrl = "";

    @Value("${langchain4j.openai.api-key:}")
    private String openAiApiKey = "";

    @Value("${langchain4j.openai.model:gpt-4o-mini}")
    private String openAiModelName = DEFAULT_OPENAI_MODEL;

    @Value("${langchain4j.openai.max-tokens:4096}")
    private int openAiMaxTokens = DEFAULT_MAX_TOKENS;

    @Value("${langchain4j.openai.temperature:0.1}")
    private double openAiTemperature = DEFAULT_TEMPERATURE;

    @Value("${langchain4j.openai.base-url:}")
    private String openAiBaseUrl = "";

    @Value("${langchain4j.groq.api-key:}")
    private String groqApiKey = "";

    @Value("${langchain4j.groq.model:llama-3.3-70b-versatile}")
    private String groqModelName = DEFAULT_GROQ_MODEL;

    @Value("${langchain4j.groq.max-tokens:4096}")
    private int groqMaxTokens = DEFAULT_MAX_TOKENS;

    @Value("${langchain4j.groq.temperature:0.1}")
    private double groqTemperature = DEFAULT_TEMPERATURE;

    @Value("${langchain4j.groq.base-url:https://api.groq.com/openai/v1}")
    private String groqBaseUrl = DEFAULT_GROQ_BASE_URL;

    @Value("${langchain4j.embedding.provider:auto}")
    private String embeddingProvider = PROVIDER_AUTO;

    @Value("${langchain4j.embedding.api-key:}")
    private String embeddingApiKey = "";

    @Value("${langchain4j.embedding.model:text-embedding-3-small}")
    private String embeddingModelName = DEFAULT_EMBEDDING_MODEL;

    @Value("${langchain4j.embedding.base-url:}")
    private String embeddingBaseUrl = "";

    @Value("${langchain4j.embedding.dimensions:1536}")
    private int embeddingDimensions = LocalHashingEmbeddingModel.DEFAULT_DIMENSIONS;

    /**
     * Creates the chat model for LLM-based agent reasoning using the selected
     * Anthropic, OpenAI, or Groq provider.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     *
     * @return configured chat model
     * @throws IllegalArgumentException if an unsupported provider name is configured
     * @throws IllegalStateException if no usable API key is configured for the selected provider
     */
    @Bean
    public ChatLanguageModel chatLanguageModel() {
        String selectedProvider = resolveChatProvider();
        return switch (selectedProvider) {
            case PROVIDER_ANTHROPIC -> buildAnthropicChatModel();
            case PROVIDER_OPENAI -> buildOpenAiCompatibleChatModel(
                    PROVIDER_OPENAI,
                    openAiApiKey,
                    modelOrDefault(openAiModelName, DEFAULT_OPENAI_MODEL),
                    openAiBaseUrl,
                    openAiMaxTokens,
                    openAiTemperature);
            case PROVIDER_GROQ -> buildOpenAiCompatibleChatModel(
                    PROVIDER_GROQ,
                    groqApiKey,
                    modelOrDefault(groqModelName, DEFAULT_GROQ_MODEL),
                    baseUrlOrDefault(groqBaseUrl, DEFAULT_GROQ_BASE_URL),
                    groqMaxTokens,
                    groqTemperature);
            default -> throw new IllegalArgumentException(
                    "Unsupported LLM provider '" + provider + "'. Supported values: auto, anthropic, openai, groq");
        };
    }

    /**
     * Creates the embedding model used for incident and runbook vectors.
     * Uses the configured OpenAI-compatible embeddings provider when a key or
     * custom embedding base URL is available; otherwise falls back to a local
     * deterministic 1536-dimensional hashing model.
     *
     * <p>Bounded context: {@code ai-agent-service}</p>
     *
     * @return configured embedding model for RAG ingestion and search
     * @throws IllegalArgumentException if an unsupported embedding provider is configured
     * @throws IllegalStateException if OpenAI embeddings are selected without any usable key
     */
    @Bean
    public EmbeddingModel embeddingModel() {
        String selectedProvider = resolveEmbeddingProvider();
        if (EMBEDDING_LOCAL.equals(selectedProvider)) {
            int dimensions = embeddingDimensions > 0
                    ? embeddingDimensions
                    : LocalHashingEmbeddingModel.DEFAULT_DIMENSIONS;
            LOG.warn("No remote embedding provider configured; using local deterministic embeddings "
                    + "provider={}, dimensions={}. Set OPENAI_API_KEY or EMBEDDING_API_KEY for semantic embeddings.",
                    EMBEDDING_LOCAL, dimensions);
            return new LocalHashingEmbeddingModel(dimensions);
        }

        String resolvedApiKey = resolveEmbeddingApiKey();
        String resolvedModel = modelOrDefault(embeddingModelName, DEFAULT_EMBEDDING_MODEL);
        OpenAiEmbeddingModel.OpenAiEmbeddingModelBuilder builder = OpenAiEmbeddingModel.builder()
                .apiKey(resolvedApiKey)
                .modelName(resolvedModel);
        if (hasText(embeddingBaseUrl)) {
            builder.baseUrl(stripTrailingSlash(embeddingBaseUrl));
        }
        LOG.info("Configured LangChain4j embedding provider={}, model={}, baseUrl={}",
                EMBEDDING_OPENAI,
                resolvedModel,
                hasText(embeddingBaseUrl) ? stripTrailingSlash(embeddingBaseUrl) : "default");
        return builder.build();
    }

    private String resolveChatProvider() {
        String configured = normalizedProvider(provider);
        if (!configured.isEmpty() && !PROVIDER_AUTO.equals(configured)) {
            return switch (configured) {
                case PROVIDER_ANTHROPIC -> requireChatKey(PROVIDER_ANTHROPIC, "ANTHROPIC_API_KEY", anthropicApiKey);
                case PROVIDER_OPENAI -> requireChatKey(PROVIDER_OPENAI, "OPENAI_API_KEY", openAiApiKey);
                case PROVIDER_GROQ -> requireChatKey(PROVIDER_GROQ, "GROQ_API_KEY", groqApiKey);
                default -> throw new IllegalArgumentException(
                        "Unsupported LLM provider '" + provider
                                + "'. Supported values: auto, anthropic, openai, groq");
            };
        }

        if (hasText(anthropicApiKey)) {
            return PROVIDER_ANTHROPIC;
        }
        if (hasText(openAiApiKey)) {
            return PROVIDER_OPENAI;
        }
        if (hasText(groqApiKey)) {
            return PROVIDER_GROQ;
        }
        throw new IllegalStateException(
                "No LLM API key configured. Set one of ANTHROPIC_API_KEY, OPENAI_API_KEY, or GROQ_API_KEY "
                        + "(optionally select one with LLM_PROVIDER=anthropic|openai|groq).");
    }

    private String requireChatKey(String selectedProvider, String envVariable, String key) {
        if (!hasText(key)) {
            throw new IllegalStateException(
                    "LLM_PROVIDER=" + selectedProvider + " requires " + envVariable + " to be set");
        }
        return selectedProvider;
    }

    private String resolveEmbeddingProvider() {
        String configured = normalizedProvider(embeddingProvider);
        if (EMBEDDING_LOCAL.equals(configured) || "hash".equals(configured)) {
            return EMBEDDING_LOCAL;
        }
        if (EMBEDDING_OPENAI.equals(configured) || "openai-compatible".equals(configured)) {
            return EMBEDDING_OPENAI;
        }
        if (!configured.isEmpty() && !PROVIDER_AUTO.equals(configured)) {
            throw new IllegalArgumentException(
                    "Unsupported embedding provider '" + embeddingProvider
                            + "'. Supported values: auto, openai, local");
        }

        if (hasText(embeddingApiKey) || hasText(openAiApiKey) || hasText(embeddingBaseUrl)) {
            return EMBEDDING_OPENAI;
        }
        return EMBEDDING_LOCAL;
    }

    private String resolveEmbeddingApiKey() {
        if (hasText(embeddingApiKey)) {
            return embeddingApiKey.trim();
        }
        if (hasText(openAiApiKey)) {
            return openAiApiKey.trim();
        }
        if (hasText(embeddingBaseUrl)) {
            return firstNonBlank(anthropicApiKey, groqApiKey, "local");
        }
        throw new IllegalStateException(
                "OpenAI-compatible embeddings require OPENAI_API_KEY or EMBEDDING_API_KEY "
                        + "(or EMBEDDING_PROVIDER=local to use built-in deterministic embeddings).");
    }

    private AnthropicChatModel buildAnthropicChatModel() {
        String resolvedModel = modelOrDefault(anthropicModelName, DEFAULT_ANTHROPIC_MODEL);
        AnthropicChatModel.AnthropicChatModelBuilder builder = AnthropicChatModel.builder()
                .apiKey(anthropicApiKey.trim())
                .modelName(resolvedModel)
                .maxTokens(anthropicMaxTokens)
                .temperature(anthropicTemperature);
        if (hasText(anthropicBaseUrl)) {
            builder.baseUrl(anthropicBaseUrl.trim());
        }
        LOG.info("Configured LangChain4j chat provider={}, model={}, baseUrl={}",
                PROVIDER_ANTHROPIC,
                resolvedModel,
                hasText(anthropicBaseUrl) ? anthropicBaseUrl.trim() : "default");
        return builder.build();
    }

    private ChatLanguageModel buildOpenAiCompatibleChatModel(
            String selectedProvider,
            String apiKey,
            String modelName,
            String baseUrl,
            int maxTokens,
            double temperature) {
        OpenAiChatModel.OpenAiChatModelBuilder builder = OpenAiChatModel.builder()
                .apiKey(apiKey.trim())
                .modelName(modelName)
                .maxTokens(maxTokens)
                .temperature(temperature);
        if (hasText(baseUrl)) {
            builder.baseUrl(stripTrailingSlash(baseUrl));
        }
        LOG.info("Configured LangChain4j chat provider={}, model={}, baseUrl={}",
                selectedProvider,
                modelName,
                hasText(baseUrl) ? stripTrailingSlash(baseUrl) : "default");
        return builder.build();
    }

    private static String normalizedProvider(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private static String modelOrDefault(String value, String defaultValue) {
        return hasText(value) ? value.trim() : defaultValue;
    }

    private static String baseUrlOrDefault(String value, String defaultValue) {
        return hasText(value) ? value.trim() : defaultValue;
    }

    private static String stripTrailingSlash(String value) {
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (hasText(value)) {
                return value.trim();
            }
        }
        return "";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
