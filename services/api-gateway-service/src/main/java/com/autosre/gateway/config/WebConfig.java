package com.autosre.gateway.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.config.EnableWebFlux;

/**
 * Enables WebFlux configuration for the API gateway.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@Configuration
@EnableWebFlux
public class WebConfig {
}
