package com.autosre.agent.producer;

import com.autosre.agent.model.RemediationPlan;
import com.autosre.agent.model.RemediationPlanMessage;
import com.autosre.agent.model.RootCauseAnalysis;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/**
 * Publishes remediation plans produced by specialist agents to Kafka so that
 * {@code recommendation-service} can score confidence and route them through
 * the appropriate approval gate.
 *
 * <p>Bounded context: {@code ai-agent-service}</p>
 */
@Component
public class RemediationPlanPublisher {

    private static final Logger LOG = LoggerFactory.getLogger(RemediationPlanPublisher.class);
    private static final long PUBLISH_TIMEOUT_SECONDS = 10;

    private final KafkaTemplate<String, RemediationPlanMessage> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String plansTopic;

    /**
     * Creates the remediation plan publisher.
     *
     * @param kafkaTemplate producer template for remediation plan messages
     * @param objectMapper  mapper used to serialize the plan actions to JSON
     * @param plansTopic    Kafka topic consumed by recommendation-service
     */
    public RemediationPlanPublisher(
            KafkaTemplate<String, RemediationPlanMessage> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${autosre.kafka.topics.plans:autosre.remediation.plans}") String plansTopic) {
        if (kafkaTemplate == null) {
            throw new IllegalArgumentException("kafkaTemplate must not be null");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("objectMapper must not be null");
        }
        if (plansTopic == null || plansTopic.isBlank()) {
            throw new IllegalArgumentException("plansTopic must not be blank");
        }
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.plansTopic = plansTopic;
    }

    /**
     * Builds and publishes a remediation plan message enriched with RCA data.
     *
     * @param plan     the remediation plan to publish
     * @param rca      the root cause analysis associated with the plan
     * @param critical whether the triggering alert is critical severity
     * @return the published message
     */
    public RemediationPlanMessage publish(
            RemediationPlan plan,
            RootCauseAnalysis rca,
            boolean critical) {
        if (plan == null) {
            throw new IllegalArgumentException("plan must not be null");
        }
        if (rca == null) {
            throw new IllegalArgumentException("rca must not be null");
        }
        RemediationPlanMessage message = new RemediationPlanMessage(
                plan.planId(),
                plan.agentId(),
                plan.alertId(),
                plan.serviceId(),
                serializeActions(plan.actions()),
                rca.confidenceScore(),
                rca.rootCause(),
                false,
                critical,
                0
        );
        publish(message);
        return message;
    }

    /**
     * Publishes a pre-built remediation plan message synchronously with a
     * bounded timeout.
     *
     * @param message the message to publish
     */
    public void publish(RemediationPlanMessage message) {
        if (message == null) {
            throw new IllegalArgumentException("message must not be null");
        }
        String key = (message.serviceId() != null && !message.serviceId().isBlank())
                ? message.serviceId()
                : message.planId().toString();

        LOG.info("Publishing remediation plan: planId={}, agent={}, service={}, topic={}",
                message.planId(), message.agentId(), message.serviceId(), plansTopic);

        var future = kafkaTemplate.send(plansTopic, key, message);
        try {
            SendResult<String, RemediationPlanMessage> result =
                    future.get(PUBLISH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            LOG.info("Remediation plan {} published to topic {} partition {} offset {}",
                    message.planId(),
                    result.getRecordMetadata().topic(),
                    result.getRecordMetadata().partition(),
                    result.getRecordMetadata().offset());
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted while publishing remediation plan " + message.planId(), e);
        } catch (ExecutionException | TimeoutException e) {
            future.cancel(true);
            LOG.error("Failed to publish remediation plan {}: {}",
                    message.planId(), e.getMessage(), e);
            throw new IllegalStateException(
                    "Failed to publish remediation plan " + message.planId(), e);
        }
    }

    private String serializeActions(List<RemediationPlan.RemediationAction> actions) {
        try {
            return objectMapper.writeValueAsString(actions != null ? actions : List.of());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize remediation actions", e);
        }
    }
}
