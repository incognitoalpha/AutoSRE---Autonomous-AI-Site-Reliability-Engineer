package com.autosre.recommendation.gate;

import static com.autosre.recommendation.gate.ApprovalGate.RemediationPlanWrapper;

import com.autosre.recommendation.producer.RemediationProducer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Scheduled task that scans Redis for async approval plans whose approval
 * window has elapsed and publishes them to the remediation topic unless vetoed.
 * Uses SCAN instead of KEYS to avoid blocking production Redis instances.
 *
 * <p>Bounded context: {@code recommendation-service}</p>
 */
@Component
public final class AsyncApprovalPoller {

    private static final Logger LOG = LoggerFactory.getLogger(AsyncApprovalPoller.class);
    private static final String REDIS_KEY_PREFIX = "autosre:pending:async:";
    private static final int SCAN_COUNT = 100;

    private final RedisTemplate<String, Object> redisTemplate;
    private final RemediationProducer producer;

    /**
     * Creates the async approval poller.
     *
     * @param redisTemplate template used to scan pending plans
     * @param producer publisher for approved plans
     */
    public AsyncApprovalPoller(
            RedisTemplate<String, Object> redisTemplate,
            RemediationProducer producer) {
        this.redisTemplate = redisTemplate;
        this.producer = producer;
    }

    /**
     * Scans for due pending plans every 30 seconds.
     * Plans remain in Redis until their deadline passes so that the poller can
     * find and publish them; the deadline is stored in a companion key.
     */
    @Scheduled(fixedDelayString = "${autosre.async.poll-interval-ms:30000}")
    public void pollExpiredPlans() {
        LOG.debug("Scanning for async approval plans past their deadline");

        ScanOptions options = ScanOptions.scanOptions()
                .match(REDIS_KEY_PREFIX + "*")
                .count(SCAN_COUNT)
                .build();

        List<String> dueKeys = new ArrayList<>();
        long now = System.currentTimeMillis();

        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                String key = cursor.next();
                if (key.contains(":veto:") || key.contains(":deadline:")) {
                    continue;
                }
                UUID planId = AsyncApprovalKeys.parsePendingKey(key);
                if (planId == null) {
                    LOG.warn("Invalid plan ID in key: {}", key);
                    continue;
                }
                try {
                    if (isDue(key, planId, now)) {
                        dueKeys.add(key);
                    }
                } catch (Exception e) {
                    LOG.error("Error checking deadline for key {}: {}", key, e.getMessage());
                }
            }
        } catch (Exception e) {
            LOG.error("Failed to scan pending async approval plans: {}", e.getMessage(), e);
            return;
        }

        for (String key : dueKeys) {
            UUID planId = AsyncApprovalKeys.parsePendingKey(key);
            if (planId != null) {
                publishIfNotVetoed(planId, key);
            }
        }

        if (!dueKeys.isEmpty()) {
            LOG.info("Processed {} async approval plans past their deadline", dueKeys.size());
        }
    }

    private boolean isDue(String planKey, UUID planId, long nowEpochMs) {
        Object deadlineValue = redisTemplate.opsForValue().get(AsyncApprovalKeys.deadlineKey(planId));
        if (deadlineValue instanceof Number number) {
            return number.longValue() <= nowEpochMs;
        }
        // Legacy fallback for plans stored without an explicit deadline key.
        Long ttl = redisTemplate.getExpire(planKey);
        return ttl != null && ttl <= 0;
    }

    private void publishIfNotVetoed(UUID planId, String planKey) {
        String vetoKey = AsyncApprovalKeys.vetoKey(planId);
        String deadlineKey = AsyncApprovalKeys.deadlineKey(planId);
        if (Boolean.TRUE.equals(redisTemplate.hasKey(vetoKey))) {
            LOG.info("Plan {} was vetoed, not publishing", planId);
            redisTemplate.delete(planKey);
            redisTemplate.delete(deadlineKey);
            return;
        }

        Object value = redisTemplate.opsForValue().get(planKey);
        if (!(value instanceof RemediationPlanWrapper)) {
            LOG.warn("Plan {} not found or invalid type, skipping", planId);
            redisTemplate.delete(planKey);
            redisTemplate.delete(deadlineKey);
            return;
        }

        RemediationPlanWrapper plan = (RemediationPlanWrapper) value;
        try {
            producer.publishApproved(plan);
            redisTemplate.delete(planKey);
            redisTemplate.delete(deadlineKey);
            LOG.info("Published expired async plan: planId={}", planId);
        } catch (Exception e) {
            LOG.error("Failed to publish expired plan {}: {}", planId, e.getMessage(), e);
        }
    }
}
