package com.autosre.healing.consumer;

import com.autosre.healing.audit.AuditLogService;
import com.autosre.healing.executor.HealingActionExecutor;
import com.autosre.healing.executor.KubernetesScaleExecutor;
import com.autosre.healing.model.HealingOutcomeEvent;
import com.autosre.healing.producer.FeedbackProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RemediationConsumerRoutingTest {

    @Test
    @DisplayName("Routes actions by executor actionType even when map is keyed by bean name")
    void routesByExecutorActionType() {
        KubernetesScaleExecutor scaleExecutor = mock(KubernetesScaleExecutor.class);
        when(scaleExecutor.actionType()).thenReturn("SCALE_DEPLOYMENT");
        when(scaleExecutor.execute(any())).thenReturn(HealingOutcomeEvent.builder()
                .planId("plan-1")
                .actionType("SCALE_DEPLOYMENT")
                .target("payment-deployment")
                .success(true)
                .durationMs(120)
                .executedAt(System.currentTimeMillis())
                .build());
        AuditLogService auditLogService = mock(AuditLogService.class);
        FeedbackProducer feedbackProducer = mock(FeedbackProducer.class);

        RemediationConsumer consumer = new RemediationConsumer(
                Map.<String, HealingActionExecutor>of("kubernetesScaleExecutor", scaleExecutor),
                auditLogService,
                feedbackProducer,
                new ObjectMapper());

        String json = """
                {
                  "planId": "plan-1",
                  "agentId": "ScalingAgent",
                  "actions": [
                    {"type": "SCALE_DEPLOYMENT", "target": "payment-deployment",
                     "parameters": {"planId": "plan-1", "replicas": "3"}}
                  ],
                  "approvalTier": "AUTO",
                  "confidenceScore": 0.95
                }
                """;

        consumer.consume(json);

        verify(scaleExecutor).execute(any());
        verify(auditLogService).logAction(
                eq("plan-1"), eq("SCALE_DEPLOYMENT"), eq("payment-deployment"),
                eq("SUCCESS"), eq(120L), isNull());
        verify(feedbackProducer).publish(any(HealingOutcomeEvent.class));
    }

    @Test
    @DisplayName("Routes SCALE_BROKERS alias to the deployment scaling executor")
    void routesScaleBrokersAlias() {
        KubernetesScaleExecutor scaleExecutor = mock(KubernetesScaleExecutor.class);
        when(scaleExecutor.actionType()).thenReturn("SCALE_DEPLOYMENT");
        when(scaleExecutor.execute(any())).thenReturn(HealingOutcomeEvent.builder()
                .planId("plan-2")
                .actionType("SCALE_DEPLOYMENT")
                .target("kafka-brokers")
                .success(true)
                .durationMs(50)
                .executedAt(System.currentTimeMillis())
                .build());
        AuditLogService auditLogService = mock(AuditLogService.class);
        FeedbackProducer feedbackProducer = mock(FeedbackProducer.class);

        RemediationConsumer consumer = new RemediationConsumer(
                Map.<String, HealingActionExecutor>of("kubernetesScaleExecutor", scaleExecutor),
                auditLogService,
                feedbackProducer,
                new ObjectMapper());

        String json = """
                {
                  "planId": "plan-2",
                  "actions": [
                    {"actionType": "SCALE_BROKERS", "target": "kafka-brokers",
                     "parameters": [{"name": "planId", "value": "plan-2"}]}
                  ]
                }
                """;

        consumer.consume(json);

        verify(scaleExecutor).execute(any());
        verify(feedbackProducer).publish(any(HealingOutcomeEvent.class));
    }

    @Test
    @DisplayName("Unknown action type records failure audit and feedback")
    void unknownActionTypeAuditsFailure() {
        AuditLogService auditLogService = mock(AuditLogService.class);
        FeedbackProducer feedbackProducer = mock(FeedbackProducer.class);
        RemediationConsumer consumer = new RemediationConsumer(
                Map.of(),
                auditLogService,
                feedbackProducer,
                new ObjectMapper());

        String json = """
                {
                  "planId": "plan-3",
                  "actions": [
                    {"type": "UNKNOWN_ACTION", "target": "some-target", "parameters": {}}
                  ]
                }
                """;

        consumer.consume(json);

        verify(auditLogService).logAction(
                eq("plan-3"), eq("UNKNOWN_ACTION"), eq("some-target"),
                eq("FAILURE"), eq(0L), anyString());
        verify(feedbackProducer).publish(any(HealingOutcomeEvent.class));
    }

    @Test
    @DisplayName("Propagates outer planId into feedback when executor reports unknown planId")
    void propagatesOuterPlanIdIntoFeedback() {
        KubernetesScaleExecutor scaleExecutor = mock(KubernetesScaleExecutor.class);
        when(scaleExecutor.actionType()).thenReturn("SCALE_DEPLOYMENT");
        when(scaleExecutor.execute(any())).thenReturn(HealingOutcomeEvent.builder()
                .planId("unknown")
                .actionType("SCALE_DEPLOYMENT")
                .target("payment-service")
                .success(true)
                .preMetricValue(1.0)
                .postMetricValue(2.0)
                .durationMs(4507L)
                .executedAt(System.currentTimeMillis())
                .build());
        AuditLogService auditLogService = mock(AuditLogService.class);
        FeedbackProducer feedbackProducer = mock(FeedbackProducer.class);

        RemediationConsumer consumer = new RemediationConsumer(
                Map.<String, HealingActionExecutor>of("kubernetesScaleExecutor", scaleExecutor),
                auditLogService,
                feedbackProducer,
                new ObjectMapper());

        String json = """
                {
                  "planId": "plan-4",
                  "agentId": "ScalingAgent",
                  "actions": [
                    {"actionType": "SCALE_DEPLOYMENT", "target": "payment-service",
                     "parameters": [{"name": "replicas", "value": "2"}]}
                  ],
                  "approvalTier": "ASYNC",
                  "confidenceScore": 0.93,
                  "approvedAt": "2026-12-24T12:00:00Z"
                }
                """;

        consumer.consume(json);

        verify(auditLogService).logAction(
                eq("plan-4"), eq("SCALE_DEPLOYMENT"), eq("payment-service"),
                eq("SUCCESS"), eq(4507L), isNull());
        ArgumentCaptor<HealingOutcomeEvent> captor =
                ArgumentCaptor.forClass(HealingOutcomeEvent.class);
        verify(feedbackProducer).publish(captor.capture());
        HealingOutcomeEvent feedback = captor.getValue();
        assertEquals("plan-4", feedback.planId());
        assertEquals("SCALE_DEPLOYMENT", feedback.actionType());
        assertTrue(feedback.success());
        assertEquals(1.0, feedback.preMetricValue());
        assertEquals(2.0, feedback.postMetricValue());
    }
}
