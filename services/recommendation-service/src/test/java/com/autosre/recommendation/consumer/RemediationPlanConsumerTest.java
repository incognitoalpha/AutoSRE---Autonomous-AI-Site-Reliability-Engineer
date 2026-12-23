package com.autosre.recommendation.consumer;

import com.autosre.recommendation.gate.AsyncApprovalGate;
import com.autosre.recommendation.gate.AsyncVetoChecker;
import com.autosre.recommendation.gate.AutoApprovalGate;
import com.autosre.recommendation.gate.SyncApprovalGate;
import com.autosre.recommendation.model.PendingApproval;
import com.autosre.recommendation.model.RemediationPlanMessage;
import com.autosre.recommendation.model.RemediationRecommendation;
import com.autosre.recommendation.producer.RemediationProducer;
import com.autosre.recommendation.repository.PendingApprovalRepository;
import com.autosre.recommendation.scoring.ConfidenceScoringService;
import com.autosre.recommendation.scoring.RiskLevelClassifier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.RedisTemplate;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RemediationPlanConsumerTest {

    @Test
    @DisplayName("Deserializes isCritical JSON property from producer contract")
    void deserializesIsCriticalProperty() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        String json = """
                {
                  "planId": "11111111-1111-1111-1111-111111111111",
                  "agentId": "ScalingAgent",
                  "alertId": "alert-1",
                  "serviceId": "payment-service",
                  "actionsJson": "[]",
                  "confidenceScore": 0.9,
                  "rootCause": "CPU saturation",
                  "hasRunbookMatch": false,
                  "isCritical": true,
                  "similarIncidentCount": 2
                }
                """;

        RemediationPlanMessage message = mapper.readValue(json, RemediationPlanMessage.class);

        assertTrue(message.isCritical());
        assertEquals(2, message.similarIncidentCount());
    }

    @Test
    @DisplayName("Routes low-risk plan through AutoApprovalGate and publishes")
    void routesLowRiskThroughAutoGate() {
        ConfidenceScoringService scoringService = mock(ConfidenceScoringService.class);
        RiskLevelClassifier riskClassifier = mock(RiskLevelClassifier.class);
        RemediationProducer producer = mock(RemediationProducer.class);
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        AutoApprovalGate autoGate = new AutoApprovalGate(producer);
        AsyncApprovalGate asyncGate = new AsyncApprovalGate(
                redisTemplate, producer, new AsyncVetoChecker(redisTemplate));
        SyncApprovalGate syncGate = new SyncApprovalGate(mock(PendingApprovalRepository.class), producer);
        RemediationPlanConsumer consumer = new RemediationPlanConsumer(
                scoringService, riskClassifier, autoGate, asyncGate, syncGate, new ObjectMapper());

        UUID planId = UUID.randomUUID();
        String actionsJson = "[{\"actionType\":\"RESTART_POD\",\"target\":\"pod-1\",\"parameters\":[]}]";
        RemediationPlanMessage message = new RemediationPlanMessage(
                planId,
                "ScalingAgent",
                "alert-1",
                "payment-service",
                actionsJson,
                0.92,
                "memory pressure",
                true,
                false,
                3);

        when(scoringService.computeScore(eq(0.92), eq("memory pressure"), eq(true), eq(false), eq(3)))
                .thenReturn(0.95);
        when(riskClassifier.classify(eq(planId.toString()), eq(Set.of("RESTART_POD")), eq(1)))
                .thenReturn(RemediationRecommendation.RiskLevel.LOW);

        consumer.consume(message);

        ArgumentCaptor<com.autosre.recommendation.gate.ApprovalGate.RemediationPlanWrapper> captor =
                ArgumentCaptor.forClass(
                        com.autosre.recommendation.gate.ApprovalGate.RemediationPlanWrapper.class);
        verify(producer).publishApproved(captor.capture());
        assertEquals(planId, captor.getValue().planId());
        assertEquals("payment-service", captor.getValue().serviceId());
        assertEquals(0.95, captor.getValue().confidenceScore());
        assertEquals(RemediationRecommendation.ApprovalTier.AUTO, captor.getValue().tier());
    }

    @Test
    @DisplayName("Routes high-risk plan to SyncApprovalGate and stores pending approval")
    void routesHighRiskToSyncGate() {
        ConfidenceScoringService scoringService = mock(ConfidenceScoringService.class);
        RiskLevelClassifier riskClassifier = mock(RiskLevelClassifier.class);
        PendingApprovalRepository repository = mock(PendingApprovalRepository.class);
        RemediationProducer producer = mock(RemediationProducer.class);
        RedisTemplate<String, Object> redisTemplate = mock(RedisTemplate.class);
        AutoApprovalGate autoGate = new AutoApprovalGate(producer);
        AsyncApprovalGate asyncGate = new AsyncApprovalGate(
                redisTemplate, producer, new AsyncVetoChecker(redisTemplate));
        SyncApprovalGate syncGate = new SyncApprovalGate(repository, producer);
        RemediationPlanConsumer consumer = new RemediationPlanConsumer(
                scoringService, riskClassifier, autoGate, asyncGate, syncGate, new ObjectMapper());

        UUID planId = UUID.randomUUID();
        RemediationPlanMessage message = new RemediationPlanMessage(
                planId,
                "SecurityAgent",
                "alert-2",
                "auth-service",
                "[{\"actionType\":\"QUARANTINE_POD\",\"target\":\"pod-2\"}]",
                0.7,
                "unusual access",
                false,
                true,
                0);

        when(scoringService.computeScore(eq(0.7), eq("unusual access"), eq(false), eq(true), eq(0)))
                .thenReturn(0.75);
        when(riskClassifier.classify(anyString(), any(), anyInt()))
                .thenReturn(RemediationRecommendation.RiskLevel.HIGH);

        consumer.consume(message);

        verify(repository).save(any(PendingApproval.class));
    }
}
