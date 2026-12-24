package com.autosre.healing.config;

import com.autosre.common.util.JsonUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides the shared Jackson {@link ObjectMapper} for the auto-healing service.
 * This service does not include Spring Web, so Spring Boot's Jackson
 * auto-configuration does not create an {@code ObjectMapper} bean.
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 */
@Configuration
public class JacksonConfig {

    /**
     * Exposes the shared AutoSRE JSON mapper used to deserialize remediation
     * actions and serialize healing feedback events.
     *
     * @return shared {@link ObjectMapper} configured with Java time support
     */
    @Bean
    public ObjectMapper objectMapper() {
        return JsonUtils.getMapper();
    }
}
