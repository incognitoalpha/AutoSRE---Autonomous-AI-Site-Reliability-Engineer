package com.autosre.agent.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the shared Jackson {@link ObjectMapper} for the AI agent service.
 * This service does not include Spring Web, so Spring Boot's Jackson
 * auto-configuration does not create an {@code ObjectMapper} bean.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Configuration
public class JacksonConfig {

    /**
     * Creates the shared JSON mapper configured with Java time support and
     * tolerant deserialization for forward-compatible payloads.
     *
     * @return configured {@link ObjectMapper}
     */
    @Bean
    public ObjectMapper objectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        mapper.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        return mapper;
    }
}
