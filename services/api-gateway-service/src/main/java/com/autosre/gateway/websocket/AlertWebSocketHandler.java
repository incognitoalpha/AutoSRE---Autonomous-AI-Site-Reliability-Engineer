package com.autosre.gateway.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.socket.WebSocketHandler;
import org.springframework.web.reactive.socket.WebSocketSession;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * WebSocket handler that bridges Kafka anomaly alerts to connected dashboard clients.
 * Consumes from the anomalies topic and broadcasts to all connected WebSocket sessions.
 *
 * <p>Bounded context: {@code api-gateway-service}</p>
 */
@Component
public class AlertWebSocketHandler implements WebSocketHandler {

    private static final Logger LOG = LoggerFactory.getLogger(AlertWebSocketHandler.class);
    private static final String CONNECTED_MESSAGE =
            "{\"type\":\"CONNECTED\",\"message\":\"Subscribed to anomaly alerts\"}";

    private final Map<String, ClientConnection> connections = new ConcurrentHashMap<>();
    private final ObjectMapper objectMapper;

    public AlertWebSocketHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public Mono<Void> handle(WebSocketSession session) {
        String sessionId = session.getId();
        Sinks.Many<String> outbound = Sinks.many().unicast().onBackpressureBuffer();
        ClientConnection connection = new ClientConnection(session, outbound);
        connections.put(sessionId, connection);
        LOG.info("WebSocket client connected: sessionId={}, totalClients={}",
                sessionId, connections.size());

        outbound.tryEmitNext(CONNECTED_MESSAGE);

        Mono<Void> output = session.send(
                outbound.asFlux().map(session::textMessage));

        Mono<Void> input = session.receive()
                .doOnNext(message -> {
                    String payload = message.getPayloadAsText();
                    LOG.debug("Received from client: sessionId={}, payload={}", sessionId, payload);
                    if ("ping".equalsIgnoreCase(payload)) {
                        outbound.tryEmitNext("pong");
                    }
                })
                .doOnError(e -> LOG.error("WebSocket error: sessionId={}", sessionId, e))
                .then()
                .doFinally(signal -> {
                    outbound.tryEmitComplete();
                    removeConnection(sessionId, session);
                });

        return Mono.zip(output, input)
                .then()
                .doFinally(signal -> removeConnection(sessionId, session));
    }

    private void removeConnection(String sessionId, WebSocketSession session) {
        if (connections.remove(sessionId) != null) {
            LOG.info("WebSocket client disconnected: sessionId={}, remaining={}",
                    sessionId, connections.size());
        }
        if (session.isOpen()) {
            session.close().subscribe(
                    null,
                    error -> LOG.debug("Error closing WebSocket session {}: {}",
                            sessionId, error.getMessage()));
        }
    }

    @KafkaListener(
            topics = "${autosre.kafka.topics.anomalies:autosre.alerts.anomalies}",
            groupId = "${autosre.kafka.consumer-groups.gateway-service:api-gateway-ws-group}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void onAlert(String message) {
        LOG.debug("Received alert from Kafka, broadcasting to {} clients", connections.size());
        broadcast(message);
    }

    private void broadcast(String message) {
        if (message == null) {
            return;
        }
        connections.forEach((sessionId, connection) -> {
            try {
                Sinks.EmitResult result = connection.outbound().tryEmitNext(message);
                if (result.isFailure()) {
                    LOG.warn("Failed to queue alert for sessionId={}: result={}",
                            sessionId, result);
                    if (result == Sinks.EmitResult.FAIL_OVERFLOW
                            || result == Sinks.EmitResult.FAIL_CANCELLED
                            || result == Sinks.EmitResult.FAIL_TERMINATED) {
                        removeConnection(sessionId, connection.session());
                    }
                }
            } catch (Exception e) {
                LOG.error("Failed to broadcast to sessionId={}", sessionId, e);
                removeConnection(sessionId, connection.session());
            }
        });
    }

    /**
     * Returns the number of connected WebSocket clients.
     *
     * @return active session count
     */
    public int getActiveSessionCount() {
        return connections.size();
    }

    /**
     * Holds the session and its buffered outbound message sink.
     */
    private record ClientConnection(WebSocketSession session, Sinks.Many<String> outbound) {
    }
}
