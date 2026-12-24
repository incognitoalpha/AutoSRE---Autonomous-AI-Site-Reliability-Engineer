package com.autosre.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for {@link LangChainConfig}.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
class LangChainConfigTest {

    private LangChainConfig langChainConfig;
    private HttpServer httpServer;

    @BeforeEach
    void setUp() {
        langChainConfig = new LangChainConfig();
    }

    @AfterEach
    void tearDown() {
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
    }

    @Test
    @DisplayName("Should auto-select Anthropic when only ANTHROPIC_API_KEY is set")
    void autoSelectsAnthropicWhenOnlyAnthropicKeySet() {
        ReflectionTestUtils.setField(langChainConfig, "anthropicApiKey", "anthropic-test-key");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();

        assertThat(model).isInstanceOf(AnthropicChatModel.class);
    }

    @Test
    @DisplayName("Should auto-select OpenAI when only OPENAI_API_KEY is set")
    void autoSelectsOpenAiWhenOnlyOpenAiKeySet() {
        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-test-key");
        ReflectionTestUtils.setField(langChainConfig, "openAiModelName", "gpt-4o-mini");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();

        assertThat(model).isInstanceOf(OpenAiChatModel.class);
        assertThat(((OpenAiChatModel) model).modelName()).isEqualTo("gpt-4o-mini");
    }

    @Test
    @DisplayName("Should auto-select Groq when only GROQ_API_KEY is set")
    void autoSelectsGroqWhenOnlyGroqKeySet() {
        ReflectionTestUtils.setField(langChainConfig, "groqApiKey", "groq-test-key");
        ReflectionTestUtils.setField(langChainConfig, "groqModelName", "llama-3.3-70b-versatile");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();

        assertThat(model).isInstanceOf(OpenAiChatModel.class);
        assertThat(((OpenAiChatModel) model).modelName()).isEqualTo("llama-3.3-70b-versatile");
    }

    @Test
    @DisplayName("Should prefer Anthropic in auto mode when multiple keys are set")
    void autoPrefersAnthropicWhenMultipleKeysSet() {
        ReflectionTestUtils.setField(langChainConfig, "anthropicApiKey", "anthropic-test-key");
        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-test-key");
        ReflectionTestUtils.setField(langChainConfig, "groqApiKey", "groq-test-key");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();

        assertThat(model).isInstanceOf(AnthropicChatModel.class);
    }

    @Test
    @DisplayName("Should honor explicit LLM_PROVIDER when multiple keys are set")
    void explicitProviderOverridesKeyPrecedence() {
        ReflectionTestUtils.setField(langChainConfig, "provider", "groq");
        ReflectionTestUtils.setField(langChainConfig, "anthropicApiKey", "anthropic-test-key");
        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-test-key");
        ReflectionTestUtils.setField(langChainConfig, "groqApiKey", "groq-test-key");
        ReflectionTestUtils.setField(langChainConfig, "groqModelName", "custom-groq-model");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();

        assertThat(model).isInstanceOf(OpenAiChatModel.class);
        assertThat(((OpenAiChatModel) model).modelName()).isEqualTo("custom-groq-model");
    }

    @Test
    @DisplayName("Should fail clearly when explicit provider key is missing")
    void explicitProviderMissingKeyFails() {
        ReflectionTestUtils.setField(langChainConfig, "provider", "openai");

        assertThatThrownBy(() -> langChainConfig.chatLanguageModel())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OPENAI_API_KEY");
    }

    @Test
    @DisplayName("Should reject unknown chat provider")
    void unknownChatProviderFails() {
        ReflectionTestUtils.setField(langChainConfig, "provider", "mistral");

        assertThatThrownBy(() -> langChainConfig.chatLanguageModel())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported LLM provider");
    }

    @Test
    @DisplayName("Should fail clearly when no LLM API key is configured")
    void noApiKeyFailsWithClearMessage() {
        assertThatThrownBy(() -> langChainConfig.chatLanguageModel())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ANTHROPIC_API_KEY")
                .hasMessageContaining("OPENAI_API_KEY")
                .hasMessageContaining("GROQ_API_KEY");
    }

    @Test
    @DisplayName("Should bind Spring properties and create Groq chat plus local embedding beans")
    void springContextCreatesGroqChatAndLocalEmbeddingBeans() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("test", Map.of(
                    "langchain4j.provider", "groq",
                    "langchain4j.groq.api-key", "groq-spring-key",
                    "langchain4j.groq.base-url", "http://127.0.0.1:18080/openai/v1"
            )));
            context.register(PropertySourcesPlaceholderConfigurer.class, LangChainConfig.class);
            context.refresh();

            ChatLanguageModel chatModel = context.getBean(ChatLanguageModel.class);
            EmbeddingModel embeddingModel = context.getBean(EmbeddingModel.class);

            assertThat(chatModel).isInstanceOf(OpenAiChatModel.class);
            assertThat(((OpenAiChatModel) chatModel).modelName()).isEqualTo("llama-3.3-70b-versatile");
            assertThat(embeddingModel).isInstanceOf(LocalHashingEmbeddingModel.class);
        }
    }

    @Test
    @DisplayName("Should send OpenAI chat requests to configured base URL with bearer key")
    void openAiChatRequestUsesConfiguredEndpointAndKey() throws IOException {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(capturedPath, capturedAuth, capturedBody, "openai-response");

        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-live-key");
        ReflectionTestUtils.setField(langChainConfig, "openAiModelName", "gpt-4o-mini");
        ReflectionTestUtils.setField(langChainConfig, "openAiBaseUrl",
                "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/v1/");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();
        String reply = model.generate("hello");

        assertThat(reply).isEqualTo("openai-response");
        String compactBody = capturedBody.get().replaceAll("\\s+", "");
        assertThat(capturedPath.get()).isEqualTo("/v1/chat/completions");
        assertThat(capturedAuth.get()).isEqualTo("Bearer openai-live-key");
        assertThat(compactBody).contains("\"model\":\"gpt-4o-mini\"");
    }

    @Test
    @DisplayName("Should send Groq chat requests to default OpenAI-compatible path with bearer key")
    void groqChatRequestUsesOpenAiCompatibleEndpointAndKey() throws IOException {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(capturedPath, capturedAuth, capturedBody, "groq-response");

        ReflectionTestUtils.setField(langChainConfig, "groqApiKey", "groq-live-key");
        ReflectionTestUtils.setField(langChainConfig, "groqModelName", "llama-3.3-70b-versatile");
        ReflectionTestUtils.setField(langChainConfig, "groqBaseUrl",
                "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/openai/v1/");

        ChatLanguageModel model = langChainConfig.chatLanguageModel();
        String reply = model.generate("hello");

        assertThat(reply).isEqualTo("groq-response");
        String compactBody = capturedBody.get().replaceAll("\\s+", "");
        assertThat(capturedPath.get()).isEqualTo("/openai/v1/chat/completions");
        assertThat(capturedAuth.get()).isEqualTo("Bearer groq-live-key");
        assertThat(compactBody).contains("\"model\":\"llama-3.3-70b-versatile\"");
    }

    @Test
    @DisplayName("Should auto-use OpenAI embeddings when OPENAI_API_KEY is set")
    void embeddingAutoUsesOpenAiWhenOpenAiKeySet() {
        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-test-key");

        EmbeddingModel model = langChainConfig.embeddingModel();

        assertThat(model).isInstanceOf(OpenAiEmbeddingModel.class);
    }

    @Test
    @DisplayName("Should fall back to local hashing embeddings for Anthropic-only configuration")
    void embeddingFallsBackToLocalHashingForAnthropicOnly() {
        ReflectionTestUtils.setField(langChainConfig, "anthropicApiKey", "anthropic-test-key");

        EmbeddingModel model = langChainConfig.embeddingModel();

        assertThat(model).isInstanceOf(LocalHashingEmbeddingModel.class);
        assertThat(model.dimension()).isEqualTo(1536);
        Embedding embedding = model.embed("payment latency spike").content();
        assertThat(embedding.vector()).hasSize(1536);
        assertThat(cosine(embedding.vector())).isCloseTo(1.0, within(0.0001));
    }

    @Test
    @DisplayName("Should fall back to local hashing embeddings for Groq-only configuration")
    void embeddingFallsBackToLocalHashingForGroqOnly() {
        ReflectionTestUtils.setField(langChainConfig, "groqApiKey", "groq-test-key");
        ReflectionTestUtils.setField(langChainConfig, "embeddingDimensions", 256);

        EmbeddingModel model = langChainConfig.embeddingModel();

        assertThat(model).isInstanceOf(LocalHashingEmbeddingModel.class);
        assertThat(model.dimension()).isEqualTo(256);
    }

    @Test
    @DisplayName("Should honor explicit local embedding provider even when OpenAI key is set")
    void embeddingExplicitLocalOverridesOpenAiKey() {
        ReflectionTestUtils.setField(langChainConfig, "openAiApiKey", "openai-test-key");
        ReflectionTestUtils.setField(langChainConfig, "embeddingProvider", "local");

        EmbeddingModel model = langChainConfig.embeddingModel();

        assertThat(model).isInstanceOf(LocalHashingEmbeddingModel.class);
    }

    @Test
    @DisplayName("Should fail clearly when explicit OpenAI embeddings lack a key")
    void embeddingExplicitOpenAiWithoutKeyFails() {
        ReflectionTestUtils.setField(langChainConfig, "embeddingProvider", "openai");

        assertThatThrownBy(() -> langChainConfig.embeddingModel())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("OPENAI_API_KEY")
                .hasMessageContaining("EMBEDDING_PROVIDER=local");
    }

    @Test
    @DisplayName("Should reject unknown embedding provider")
    void embeddingUnknownProviderFails() {
        ReflectionTestUtils.setField(langChainConfig, "embeddingProvider", "bert");

        assertThatThrownBy(() -> langChainConfig.embeddingModel())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported embedding provider");
    }

    @Test
    @DisplayName("Should send custom embedding requests with chat key fallback")
    void embeddingCustomBaseUrlFallsBackToChatKey() throws IOException {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(capturedPath, capturedAuth, capturedBody, "embedding-response");

        ReflectionTestUtils.setField(langChainConfig, "anthropicApiKey", "anthropic-test-key");
        ReflectionTestUtils.setField(langChainConfig, "embeddingModelName", "custom-embed-model");
        ReflectionTestUtils.setField(langChainConfig, "embeddingBaseUrl",
                "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/v1/");

        EmbeddingModel model = langChainConfig.embeddingModel();
        Embedding embedding = model.embed("hello").content();

        assertThat(embedding.vector()).containsExactly(0.1f, 0.2f, 0.3f);
        String compactBody = capturedBody.get().replaceAll("\\s+", "");
        assertThat(capturedPath.get()).isEqualTo("/v1/embeddings");
        assertThat(capturedAuth.get()).isEqualTo("Bearer anthropic-test-key");
        assertThat(compactBody).contains("\"model\":\"custom-embed-model\"");
    }

    private void startServer(
            AtomicReference<String> capturedPath,
            AtomicReference<String> capturedAuth,
            AtomicReference<String> capturedBody,
            String replyText) throws IOException {
        httpServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        httpServer.createContext("/", exchange -> {
            capturedPath.set(exchange.getRequestURI().getPath());
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (exchange.getRequestURI().getPath().endsWith("/chat/completions")) {
                String response = "{\"id\":\"chatcmpl-test\",\"object\":\"chat.completion\","
                        + "\"created\":1700000000,\"model\":\"test-model\",\"choices\":[{\"index\":0,"
                        + "\"message\":{\"role\":\"assistant\",\"content\":\"" + replyText + "\"},"
                        + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,"
                        + "\"completion_tokens\":1,\"total_tokens\":2}}";
                writeJson(exchange, 200, response);
            } else if (exchange.getRequestURI().getPath().endsWith("/embeddings")) {
                String response = "{\"object\":\"list\",\"data\":[{\"object\":\"embedding\","
                        + "\"index\":0,\"embedding\":[0.1,0.2,0.3]}],\"model\":\"test-embed\","
                        + "\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}";
                writeJson(exchange, 200, response);
            } else {
                writeJson(exchange, 404, "{\"error\":{\"message\":\"not found\"}}");
            }
        });
        httpServer.start();
    }

    private static double cosine(float[] vector) {
        double dot = 0.0;
        double norm = 0.0;
        for (float value : vector) {
            dot += value * value;
            norm += value * value;
        }
        return dot / norm;
    }

    private static void writeJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, payload.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(payload);
        }
    }
}
