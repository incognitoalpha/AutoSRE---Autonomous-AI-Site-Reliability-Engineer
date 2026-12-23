package com.autosre.gateway.websocket;

import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.reactive.HandlerMapping;
import org.springframework.web.reactive.handler.SimpleUrlHandlerMapping;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.server.support.WebSocketHandlerAdapter;

/**
 * WebSocket configuration for reactive socket handling and route registration.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@Configuration
public class WebSocketConfig {

    /**
     * Provides the adapter required by Spring WebFlux to handle WebSocket upgrades.
     *
     * @return websocket handler adapter
     */
    @Bean
    public WebSocketHandlerAdapter webSocketHandlerAdapter() {
        return new WebSocketHandlerAdapter();
    }

    /**
     * Maps the alert stream endpoint to the alert WebSocket handler.
     *
     * @param alertWebSocketHandler handler bridging Kafka alerts to WebSocket clients
     * @return handler mapping for {@code /ws/alerts}
     */
    @Bean
    public HandlerMapping webSocketHandlerMapping(AlertWebSocketHandler alertWebSocketHandler) {
        Map<String, WebSocketHandler> urlMap = Map.of("/ws/alerts", alertWebSocketHandler);
        SimpleUrlHandlerMapping mapping = new SimpleUrlHandlerMapping();
        mapping.setUrlMap(urlMap);
        mapping.setOrder(-1);
        return mapping;
    }
}
