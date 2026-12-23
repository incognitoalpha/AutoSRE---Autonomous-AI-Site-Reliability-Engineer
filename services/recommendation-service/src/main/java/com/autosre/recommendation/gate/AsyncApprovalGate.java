package com.autosre.recommendation.gate;

import com.autosre.recommendation.model.RemediationRecommendation;
import com.autosre.recommendation.producer.RemediationProducer;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Approval gate for medium-risk remediation plans.
 * Stores a plan in Redis together with an approval deadline. The
 * {@link AsyncApprovalPoller} publishes the plan once the deadline passes
 * unless a veto has been registered.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 */
@Component
public final class AsyncApprovalGate implements ApprovalGate {

    private static final Logger LOG = LoggerFactory.getLogger(AsyncApprovalGate.class);
    private static final Duration APPROVAL_WINDOW = Duration.ofMinutes(5);
    private static final Duration RETENTION_TTL = Duration.ofMinutes(35);

    private final RedisTemplate<String, Object> redisTemplate;
    private final RemediationProducer producer;
    private final AsyncVetoChecker vetoChecker;

    /**
     * Creates the async approval gate.
     *
     * @param redisTemplate template for pending plans and deadlines
     * @param producer publisher used after the approval window
     * @param vetoChecker checker consulted before publishing
     */
    public AsyncApprovalGate(
            RedisTemplate<String, Object> redisTemplate,
            RemediationProducer producer,
            AsyncVetoChecker vetoChecker) {
        this.redisTemplate = redisTemplate;
        this.producer = producer;
        this.vetoChecker = vetoChecker;
    }

    @Override
    public boolean supports(RemediationRecommendation.RiskLevel riskLevel) {
        return riskLevel == RemediationRecommendation.RiskLevel.MEDIUM;
    }

    @Override
    public ApprovalDecision process(RemediationPlanWrapper plan) {
        LOG.info("AsyncApprovalGate processing plan: planId={}, confidence={}, window={}",
                plan.planId(), plan.confidenceScore(), APPROVAL_WINDOW);

        String planKey = AsyncApprovalKeys.pendingKey(plan.planId());
        String deadlineKey = AsyncApprovalKeys.deadlineKey(plan.planId());

        try {
            long deadlineEpochMs = Instant.now().plus(APPROVAL_WINDOW).toEpochMilli();
            redisTemplate.opsForValue().set(planKey, plan, RETENTION_TTL);
            redisTemplate.opsForValue().set(deadlineKey, deadlineEpochMs, RETENTION_TTL);
            LOG.info("Plan {} stored in Redis; auto-publish eligible at {}",
                    plan.planId(), Instant.ofEpochMilli(deadlineEpochMs));

            return ApprovalDecision.PENDING;

        } catch (Exception e) {
            LOG.error("Failed to store plan {} in Redis: {}", plan.planId(), e.getMessage(), e);
            try {
                redisTemplate.delete(planKey);
                redisTemplate.delete(deadlineKey);
            } catch (Exception cleanupError) {
                LOG.warn("Failed to clean up partial async approval state for plan {}: {}",
                        plan.planId(), cleanupError.getMessage());
            }
            return ApprovalDecision.REJECTED;
        }
    }

    /**
     * Checks if a veto has been registered for this plan.
     *
     * @param planId the plan identifier
     * @return true if a veto exists
     */
    public boolean isVetoed(UUID planId) {
        return vetoChecker.hasVeto(planId.toString());
    }

    /**
     * Registers a veto for a pending plan.
     *
     * @param planId the plan identifier
     * @param reason human-readable veto reason
     */
    public void registerVeto(UUID planId, String reason) {
        String key = AsyncApprovalKeys.vetoKey(planId);
        redisTemplate.opsForValue().set(key, reason, Duration.ofHours(1));
        LOG.info("Veto registered for plan {}: {}", planId, reason);
    }

    /**
     * Retrieves the pending plan from Redis.
     *
     * @param planId the plan identifier
     * @return the pending plan, or null when absent
     */
    public RemediationPlanWrapper getPendingPlan(UUID planId) {
        String key = AsyncApprovalKeys.pendingKey(planId);
        Object value = redisTemplate.opsForValue().get(key);
        return value instanceof RemediationPlanWrapper ? (RemediationPlanWrapper) value : null;
    }

    /**
     * Publishes a plan if not vetoed and the approval window has elapsed.
     *
     * @param planId the plan identifier
     */
    public void checkAndPublish(UUID planId) {
        if (isVetoed(planId)) {
            LOG.info("Plan {} was vetoed, not publishing", planId);
            return;
        }

        RemediationPlanWrapper plan = getPendingPlan(planId);
        if (plan == null) {
            LOG.warn("Plan {} not found in Redis, may have expired", planId);
            return;
        }

        try {
            producer.publishApproved(plan);
            redisTemplate.delete(AsyncApprovalKeys.pendingKey(planId));
            redisTemplate.delete(AsyncApprovalKeys.deadlineKey(planId));
            LOG.info("Plan {} published after async wait", planId);
        } catch (Exception e) {
            LOG.error("Failed to publish plan {}: {}", planId, e.getMessage(), e);
        }
    }
}
