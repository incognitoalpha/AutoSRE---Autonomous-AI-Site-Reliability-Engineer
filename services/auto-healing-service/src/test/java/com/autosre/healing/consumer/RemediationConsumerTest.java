package com.autosre.healing.consumer;

import com.autosre.healing.audit.AuditLogService;
import com.autosre.healing.model.HealingOutcomeEvent;
import com.autosre.healing.producer.FeedbackProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemediationConsumerTest {

    private RecordingAuditLogService auditLogService;
    private RecordingFeedbackProducer feedbackProducer;

    @BeforeEach
    void setUp() {
        auditLogService = new RecordingAuditLogService();
        feedbackProducer = new RecordingFeedbackProducer();
    }

    private RemediationConsumer consumerWithNoExecutors() {
        return new RemediationConsumer(
                Map.of(), auditLogService, feedbackProducer, new ObjectMapper());
    }

    @Test
    @DisplayName("Unknown action type records failure audit and failure feedback")
    void consumeUnknownActionTypeAuditsFailure() {
        RemediationConsumer consumer = consumerWithNoExecutors();
        String message = """
                {"planId":"plan-456","agentId":"ScalingAgent","confidenceScore":0.8,\
                "approvedAt":1798115376000,"actions":[{"actionType":"NOTIFY_ONCALL",\
                "target":"payment-service","parameters":{}}]}""";

        consumer.consume(message);

        assertEquals(1, auditLogService.calls.size());
        AuditCall audit = auditLogService.calls.get(0);
        assertEquals("plan-456", audit.planId());
        assertEquals("NOTIFY_ONCALL", audit.actionType());
        assertEquals("payment-service", audit.target());
        assertEquals("FAILURE", audit.outcome());
        assertEquals(0L, audit.durationMs());
        assertEquals("Unknown action type: NOTIFY_ONCALL", audit.errorMessage());

        assertEquals(1, feedbackProducer.events.size());
        HealingOutcomeEvent feedback = feedbackProducer.events.get(0);
        assertFalse(feedback.success());
        assertEquals("plan-456", feedback.planId());
        assertEquals("Unknown action type: NOTIFY_ONCALL", feedback.errorMessage());
    }

    @Test
    @DisplayName("Malformed message is ignored without audit or feedback")
    void consumeSkipsMalformedJson() {
        RemediationConsumer consumer = consumerWithNoExecutors();

        consumer.consume("{not-valid-json");
        consumer.consume("   ");

        assertTrue(auditLogService.calls.isEmpty());
        assertTrue(feedbackProducer.events.isEmpty());
    }

    @Test
    @DisplayName("Message without actions is ignored without audit or feedback")
    void consumeSkipsEmptyActions() {
        RemediationConsumer consumer = consumerWithNoExecutors();

        consumer.consume("{\"planId\":\"plan-999\",\"actions\":[]}");

        assertTrue(auditLogService.calls.isEmpty());
        assertTrue(feedbackProducer.events.isEmpty());
    }

    @Test
    @DisplayName("Test outcome event builder creates success outcome")
    void testSuccessOutcome() {
        HealingOutcomeEvent outcome = HealingOutcomeEvent.builder()
                .planId("plan-123")
                .actionType("SCALE_DEPLOYMENT")
                .target("api-service")
                .success(true)
                .preMetricValue(2.0)
                .postMetricValue(5.0)
                .executedAt(System.currentTimeMillis())
                .durationMs(100)
                .build();

        assertTrue(outcome.success());
        assertEquals("plan-123", outcome.planId());
        assertEquals("SCALE_DEPLOYMENT", outcome.actionType());
        assertEquals("api-service", outcome.target());
        assertEquals(2.0, outcome.preMetricValue());
        assertEquals(5.0, outcome.postMetricValue());
    }

    @Test
    @DisplayName("Test outcome event builder creates failure outcome")
    void testFailureOutcome() {
        HealingOutcomeEvent outcome = HealingOutcomeEvent.builder()
                .planId("plan-456")
                .actionType("SCALE_DEPLOYMENT")
                .target("api-service")
                .success(false)
                .executedAt(System.currentTimeMillis())
                .durationMs(50)
                .errorMessage("Pod not found")
                .build();

        assertFalse(outcome.success());
        assertEquals("Pod not found", outcome.errorMessage());
        assertNull(outcome.preMetricValue());
        assertNull(outcome.postMetricValue());
    }

    private static final class AuditCall {
        private final String planId;
        private final String actionType;
        private final String target;
        private final String outcome;
        private final long durationMs;
        private final String errorMessage;

        private AuditCall(String planId, String actionType, String target,
                          String outcome, long durationMs, String errorMessage) {
            this.planId = planId;
            this.actionType = actionType;
            this.target = target;
            this.outcome = outcome;
            this.durationMs = durationMs;
            this.errorMessage = errorMessage;
        }

        private String planId() {
            return planId;
        }

        private String actionType() {
            return actionType;
        }

        private String target() {
            return target;
        }

        private String outcome() {
            return outcome;
        }

        private long durationMs() {
            return durationMs;
        }

        private String errorMessage() {
            return errorMessage;
        }
    }

    private static final class RecordingAuditLogService extends AuditLogService {
        private final List<AuditCall> calls = new ArrayList<>();

        private RecordingAuditLogService() {
            super(null);
        }

        @Override
        public void logAction(String planId, String actionType, String target,
                              String outcome, long durationMs, String errorMessage) {
            calls.add(new AuditCall(planId, actionType, target, outcome, durationMs, errorMessage));
        }
    }

    private static final class RecordingFeedbackProducer extends FeedbackProducer {
        private final List<HealingOutcomeEvent> events = new ArrayList<>();

        private RecordingFeedbackProducer() {
            super(null, null);
        }

        @Override
        public void publish(HealingOutcomeEvent outcome) {
            events.add(outcome);
        }
    }
}
