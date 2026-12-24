package com.autosre.healing.consumer;

import com.autosre.healing.audit.AuditLogService;
import com.autosre.healing.executor.HealingActionExecutor;
import com.autosre.healing.model.HealingOutcomeEvent;
import com.autosre.healing.model.RemediationAction;
import com.autosre.healing.producer.FeedbackProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Consumes remediation actions from Kafka and executes them.
 * After execution, persists audit LOG and publishes feedback to Kafka.
 *
 * <p>Bounded context: {@code auto-healing-service}</p>
 */
@Component
public class RemediationConsumer {

    private static final Logger LOG = LoggerFactory.getLogger(RemediationConsumer.class);

    private final Map<String, HealingActionExecutor> executorRegistry;
    private final AuditLogService auditLogService;
    private final FeedbackProducer feedbackProducer;
    private final ObjectMapper objectMapper;

    public RemediationConsumer(
            Map<String, HealingActionExecutor> executorRegistry,
            AuditLogService auditLogService,
            FeedbackProducer feedbackProducer,
            ObjectMapper objectMapper) {
        this.executorRegistry = normalizeRegistry(executorRegistry);
        this.auditLogService = auditLogService;
        this.feedbackProducer = feedbackProducer;
        this.objectMapper = objectMapper;
    }

    /**
     * Normalizes an injected executor map so lookups use each executor's
     * declared action type rather than Spring bean names. Spring's collection
     * injection for {@code Map<String, HealingActionExecutor>} keys entries by
     * bean name, so keying by {@link HealingActionExecutor#actionType()} is
     * required for reliable dispatch.
     */
    private static Map<String, HealingActionExecutor> normalizeRegistry(
            Map<String, HealingActionExecutor> provided) {
        Map<String, HealingActionExecutor> normalized = new java.util.LinkedHashMap<>();
        if (provided != null) {
            for (HealingActionExecutor executor : provided.values()) {
                if (executor == null) {
                    continue;
                }
                String type = executor.actionType();
                if (type != null && !type.isBlank()) {
                    normalized.put(type, executor);
                }
            }
        }
        HealingActionExecutor scaleExecutor = normalized.get("SCALE_DEPLOYMENT");
        if (scaleExecutor != null) {
            normalized.putIfAbsent("SCALE_BROKERS", scaleExecutor);
        }
        return Map.copyOf(normalized);
    }

    /**
     * Consumes remediation actions from Kafka and executes them.
     *
     * @param message the JSON message containing the remediation action
     */
    @KafkaListener(
            topics = "${autosre.kafka.topics.remediation:autosre.actions.remediation}",
            groupId = "${autosre.kafka.consumer-groups.healing-service:auto-healing-consumer-group}",
            containerFactory = "remediationListenerFactory"
    )
    public void consume(String message) {
        LOG.info("Received remediation action message");
        if (message == null || message.isBlank()) {
            LOG.warn("Ignoring empty remediation action message");
            return;
        }

        RemediationAction action;
        try {
            action = objectMapper.readValue(message, RemediationAction.class);
        } catch (Exception e) {
            LOG.error("Failed to deserialize remediation action: {}", message, e);
            return;
        }

        if (action == null) {
            LOG.warn("Deserialized remediation action was null");
            return;
        }

        String planId = action.planId() != null ? action.planId() : "unknown";
        LOG.info("Processing planId={}, approvalTier={}, confidenceScore={}",
                planId, action.approvalTier(), action.confidenceScore());

        List<RemediationAction.Action> actions = action.actions();
        if (actions == null || actions.isEmpty()) {
            LOG.warn("No actions present in remediation message for planId={}", planId);
            return;
        }

        for (RemediationAction.Action nextAction : actions) {
            if (nextAction == null) {
                LOG.warn("Skipping null action for planId={}", planId);
                continue;
            }
            executeAction(planId, nextAction);
        }
    }

    private void executeAction(String planId, RemediationAction.Action action) {
        String actionType = action.type();
        String target = action.target();
        HealingActionExecutor executor = actionType == null ? null : executorRegistry.get(actionType);

        if (executor == null) {
            LOG.warn("No executor found for action type: {}. Available types: {}",
                    actionType, executorRegistry.keySet());
            String error = "Unknown action type: " + actionType;
            HealingOutcomeEvent outcome = HealingOutcomeEvent.builder()
                    .planId(planId)
                    .actionType(actionType)
                    .target(target)
                    .success(false)
                    .executedAt(System.currentTimeMillis())
                    .durationMs(0)
                    .errorMessage(error)
                    .build();
            safeAudit(planId, actionType, target, "FAILURE", 0, error);
            publishFeedback(outcome);
            return;
        }

        LOG.info("Routing action: type={}, target={}", actionType, target);
        try {
            HealingOutcomeEvent outcome = executor.execute(action);
            if (outcome == null) {
                throw new IllegalStateException("Executor returned null outcome for " + actionType);
            }
            outcome = ensurePlanId(outcome, planId);
            safeAudit(
                    planId,
                    actionType,
                    target,
                    outcome.success() ? "SUCCESS" : "FAILURE",
                    outcome.durationMs(),
                    outcome.errorMessage()
            );
            publishFeedback(outcome);
        } catch (Exception e) {
            LOG.error("Executor failed: type={}, target={}", actionType, target, e);
            HealingOutcomeEvent outcome = HealingOutcomeEvent.builder()
                    .planId(planId)
                    .actionType(actionType)
                    .target(target)
                    .success(false)
                    .executedAt(System.currentTimeMillis())
                    .durationMs(0)
                    .errorMessage(e.getMessage())
                    .build();
            safeAudit(planId, actionType, target, "ERROR", 0, e.getMessage());
            publishFeedback(outcome);
        }
    }

    /**
     * Ensures the outcome event carries the remediation plan identifier from
     * the consumed message. Executors fall back to an {@code unknown} plan ID
     * when the action parameters do not include one, which would break
     * correlation of the feedback loop metric with the original plan.
     */
    private static HealingOutcomeEvent ensurePlanId(HealingOutcomeEvent outcome, String planId) {
        if (planId == null || planId.isBlank() || planId.equals(outcome.planId())) {
            return outcome;
        }
        return new HealingOutcomeEvent(
                planId,
                outcome.actionType(),
                outcome.target(),
                outcome.success(),
                outcome.preMetricValue(),
                outcome.postMetricValue(),
                outcome.executedAt(),
                outcome.durationMs(),
                outcome.errorMessage()
        );
    }

    private void safeAudit(String planId, String actionType, String target,
                           String outcome, long durationMs, String errorMessage) {
        try {
            auditLogService.logAction(planId, actionType, target, outcome, durationMs, errorMessage);
        } catch (Exception e) {
            LOG.error("Failed to persist audit log: planId={}, actionType={}", planId, actionType, e);
        }
    }

    private void publishFeedback(HealingOutcomeEvent outcome) {
        try {
            feedbackProducer.publish(outcome);
            LOG.info("Feedback published: planId={}, success={}",
                    outcome.planId(), outcome.success());
        } catch (Exception e) {
            LOG.error("Failed to publish feedback: planId={}", outcome.planId(), e);
        }
    }
}
