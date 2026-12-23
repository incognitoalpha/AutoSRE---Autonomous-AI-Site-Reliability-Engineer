package com.autosre.agent.producer;

import com.autosre.agent.model.RemediationPlan;
import com.autosre.agent.model.RemediationPlan.ActionType;
import com.autosre.agent.model.RemediationPlan.RemediationAction;
import com.autosre.agent.model.RemediationPlan.RemediationAction.Parameter;
import com.autosre.agent.model.RemediationPlanMessage;
import com.autosre.agent.model.RiskLevel;
import com.autosre.agent.model.RootCauseAnalysis;
import com.autosre.common.model.Severity;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RemediationPlanPublisherTest {

    @Mock
    private KafkaTemplate<String, RemediationPlanMessage> kafkaTemplate;

    private RemediationPlanPublisher publisher;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        publisher = new RemediationPlanPublisher(kafkaTemplate, objectMapper, "autosre.remediation.plans");
    }

    private SendResult<String, RemediationPlanMessage> successfulSendResult() {
        SendResult<String, RemediationPlanMessage> result = mock(SendResult.class);
        RecordMetadata metadata = mock(RecordMetadata.class);
        when(metadata.topic()).thenReturn("autosre.remediation.plans");
        when(metadata.partition()).thenReturn(0);
        when(metadata.offset()).thenReturn(42L);
        when(result.getRecordMetadata()).thenReturn(metadata);
        return result;
    }

    @Test
    @DisplayName("publishes plan with serialized actions and RCA context")
    void publishesPlanWithRcaContext() {
        UUID planId = UUID.randomUUID();
        RemediationPlan plan = new RemediationPlan(
                planId,
                "ScalingAgent",
                "alert-1",
                "payment-service",
                List.of(new RemediationAction(
                        ActionType.SCALE_DEPLOYMENT,
                        "payment-deployment",
                        List.of(new Parameter("replicas", "3")),
                        "scale up")),
                RiskLevel.MEDIUM,
                "reduced latency",
                Instant.now());
        RootCauseAnalysis rca = new RootCauseAnalysis(
                "CPU saturation",
                List.of("payment-service"),
                0.88,
                List.of("scale deployment"),
                "cpu at 95%",
                "alert-1",
                "payment-service",
                Severity.CRITICAL,
                Instant.now());

        SendResult<String, RemediationPlanMessage> sendResult = successfulSendResult();
        when(kafkaTemplate.send(eq("autosre.remediation.plans"), eq("payment-service"),
                any(RemediationPlanMessage.class)))
                .thenReturn(CompletableFuture.completedFuture(sendResult));

        RemediationPlanMessage message = publisher.publish(plan, rca, true);

        assertEquals(planId, message.planId());
        assertEquals("ScalingAgent", message.agentId());
        assertEquals("alert-1", message.alertId());
        assertEquals("payment-service", message.serviceId());
        assertEquals(0.88, message.confidenceScore());
        assertEquals("CPU saturation", message.rootCause());
        assertTrue(message.isCritical());
        assertFalse(message.hasRunbookMatch());
        assertTrue(message.actionsJson().contains("\"actionType\":\"SCALE_DEPLOYMENT\""));
        assertTrue(message.actionsJson().contains("\"name\":\"replicas\""));
        assertTrue(message.actionsJson().contains("\"value\":\"3\""));

        ArgumentCaptor<RemediationPlanMessage> captor =
                ArgumentCaptor.forClass(RemediationPlanMessage.class);
        verify(kafkaTemplate).send(eq("autosre.remediation.plans"), eq("payment-service"), captor.capture());
        assertEquals(planId, captor.getValue().planId());
    }

    @Test
    @DisplayName("throws IllegalStateException when publish fails")
    void throwsWhenPublishFails() {
        UUID planId = UUID.randomUUID();
        RemediationPlanMessage message = new RemediationPlanMessage(
                planId, "agent", "alert", "service", "[]", 0.8, "cause", false, false, 0);
        when(kafkaTemplate.send(eq("autosre.remediation.plans"), eq("service"), any(RemediationPlanMessage.class)))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

        assertThrows(IllegalStateException.class, () -> publisher.publish(message));
    }

    @Test
    @DisplayName("rejects null message")
    void rejectsNullMessage() {
        assertThrows(IllegalArgumentException.class, () -> publisher.publish((RemediationPlanMessage) null));
    }
}
