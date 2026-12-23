package com.autosre.recommendation.gate;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Checks for veto flags in Redis for async approval gates.
 * A veto is stored under the same key layout used by {@link AsyncApprovalGate}.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 */
@Component
public class AsyncVetoChecker {

    private static final Logger LOG = LoggerFactory.getLogger(AsyncVetoChecker.class);

    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * Creates the veto checker backed by Redis.
     *
     * @param redisTemplate template used to read veto keys
     */
    public AsyncVetoChecker(RedisTemplate<String, Object> redisTemplate) {
        if (redisTemplate == null) {
            throw new IllegalArgumentException("redisTemplate must not be null");
        }
        this.redisTemplate = redisTemplate;
    }

    /**
     * Returns true when a veto flag exists for the given plan identifier.
     * Fails closed (returns true) if Redis cannot be queried so that a
     * potentially vetoed plan is never auto-published.
     *
     * @param planId string representation of the plan UUID
     * @return true if the plan has been vetoed or veto status cannot be verified
     */
    public boolean hasVeto(String planId) {
        if (planId == null || planId.isBlank()) {
            return false;
        }
        UUID parsedPlanId;
        try {
            parsedPlanId = UUID.fromString(planId);
        } catch (IllegalArgumentException e) {
            LOG.warn("Invalid planId for veto check: {}", planId);
            return false;
        }
        try {
            boolean vetoed = Boolean.TRUE.equals(redisTemplate.hasKey(AsyncApprovalKeys.vetoKey(parsedPlanId)));
            LOG.debug("Veto check for plan {}: vetoed={}", planId, vetoed);
            return vetoed;
        } catch (Exception e) {
            LOG.error("Failed to check veto for plan {}: {}", planId, e.getMessage(), e);
            return true;
        }
    }
}
