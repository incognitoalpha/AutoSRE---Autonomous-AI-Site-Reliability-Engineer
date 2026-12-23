package com.autosre.agent.consumer;

import com.autosre.agent.agent.AgentOrchestrator;
import com.autosre.agent.agent.RootCauseAgent;
import com.autosre.agent.model.RemediationPlan;
import com.autosre.agent.model.RemediationPlan.ActionType;
import com.autosre.agent.model.RemediationPlan.RemediationAction;
import com.autosre.agent.model.RiskLevel;
import com.autosre.agent.model.RootCauseAnalysis;
import com.autosre.agent.producer.RemediationPlanPublisher;
import com.autosre.common.model.AnomalyAlert;
import com.autosre.common.model.Severity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AnomalyAlertConsumerTest {

    @Mock
    private RootCauseAgent rootCauseAgent;

    @Mock
    private AgentOrchestrator agentOrchestrator;

    @Mock
    private RemediationPlanPublisher planPublisher;

    private AnomalyAlertConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new AnomalyAlertConsumer(rootCauseAgent, agentOrchestrator, planPublisher);
    }

    @Test
    @DisplayName("publishes every produced remediation plan with RCA data")
    void publishesProducedPlans() {
        UUID alertId = UUID.randomUUID();
        AnomalyAlert alert = new AnomalyAlert(
                alertId,
                "payment-service",
                Severity.CRITICAL,
                "cpu_usage",
                98.0,
                new AnomalyAlert.BaselineStats(40.0, 10.0, 38.0, 5.0),
                "ZSCORE",
                0.95,
                Instant.now(),
                "trace-1",
                List.of("payment-service"));

        RootCauseAnalysis rca = new RootCauseAnalysis(
                "CPU saturation",
                List.of("payment-service"),
                0.9,
                List.of("scale"),
                "high cpu",
                alertId.toString(),
                "payment-service",
                Severity.CRITICAL,
                Instant.now());

        RemediationPlan plan = RemediationPlan.create(
                "ScalingAgent",
                alertId.toString(),
                "payment-service",
                List.of(new RemediationAction(
                        ActionType.SCALE_DEPLOYMENT,
                        "payment-deployment",
                        List.of(),
                        "scale up")),
                RiskLevel.MEDIUM,
                "lower cpu");

        when(rootCauseAgent.analyze(eq(alertId.toString()), eq("payment-service"),
                eq(Severity.CRITICAL), anyString())).thenReturn(rca);
        when(agentOrchestrator.orchestrate(eq(alertId.toString()), eq("payment-service"),
                eq(Severity.CRITICAL), eq("ZSCORE"), anyString(), eq("CPU saturation")))
                .thenReturn(List.of(plan));

        consumer.consume(alert);

        verify(planPublisher).publish(plan, rca, true);
    }

    @Test
    @DisplayName("ignores null alert")
    void ignoresNullAlert() {
        assertDoesNotThrow(() -> consumer.consume(null));
        verifyNoInteractions(rootCauseAgent, agentOrchestrator, planPublisher);
    }
}
