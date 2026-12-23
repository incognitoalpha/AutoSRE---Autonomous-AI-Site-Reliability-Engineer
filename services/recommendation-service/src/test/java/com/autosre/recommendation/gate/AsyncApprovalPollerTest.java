package com.autosre.recommendation.gate;

import com.autosre.recommendation.model.RemediationRecommendation;
import com.autosre.recommendation.producer.RemediationProducer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.ValueOperations;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AsyncApprovalPollerTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @Mock
    private RemediationProducer producer;

    @InjectMocks
    private AsyncApprovalPoller poller;

    private UUID planId1;
    private UUID planId2;
    private ApprovalGate.RemediationPlanWrapper plan1;

    @BeforeEach
    void setUp() {
        planId1 = UUID.randomUUID();
        planId2 = UUID.randomUUID();
        plan1 = new ApprovalGate.RemediationPlanWrapper(
                planId1, "agent-1", "alert-1", "service-1", "[]",
                RemediationRecommendation.RiskLevel.MEDIUM, 0.85, RemediationRecommendation.ApprovalTier.ASYNC
        );
    }

    @Test
    void testPollExpiredPlansNoKeys() {
        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(false);
        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        poller.pollExpiredPlans();

        verify(redisTemplate, never()).getExpire(anyString());
        verify(producer, never()).publishApproved(any());
    }

    @Test
    void testPollExpiredPlansWithExpiredAndNotExpired() {
        String key1 = "autosre:pending:async:" + planId1;
        String key2 = "autosre:pending:async:" + planId2;
        String deadlineKey1 = "autosre:pending:async:deadline:" + planId1;
        String deadlineKey2 = "autosre:pending:async:deadline:" + planId2;

        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn(key1, key2);

        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        long now = System.currentTimeMillis();
        when(valueOperations.get(deadlineKey1)).thenReturn(now - 1000L);
        when(valueOperations.get(deadlineKey2)).thenReturn(now + 60_000L);

        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId1)).thenReturn(false);
        when(valueOperations.get(key1)).thenReturn(plan1);

        poller.pollExpiredPlans();

        verify(producer).publishApproved(plan1);
        verify(redisTemplate).delete(key1);
        verify(redisTemplate).delete(deadlineKey1);
        verify(redisTemplate, never()).delete(key2);
    }

    @Test
    void testPollExpiredPlansVetoed() {
        String key1 = "autosre:pending:async:" + planId1;
        String deadlineKey1 = "autosre:pending:async:deadline:" + planId1;

        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(key1);

        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(deadlineKey1)).thenReturn(System.currentTimeMillis() - 1000L);
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId1)).thenReturn(true);

        poller.pollExpiredPlans();

        verify(producer, never()).publishApproved(any());
        verify(redisTemplate).delete(key1);
    }

    @Test
    void testPollExpiredPlansInvalidType() {
        String key1 = "autosre:pending:async:" + planId1;
        String deadlineKey1 = "autosre:pending:async:deadline:" + planId1;

        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(key1);

        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(deadlineKey1)).thenReturn(System.currentTimeMillis() - 1000L);
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId1)).thenReturn(false);
        when(valueOperations.get(key1)).thenReturn("Not a plan");

        poller.pollExpiredPlans();

        verify(producer, never()).publishApproved(any());
        verify(redisTemplate).delete(key1);
    }

    @Test
    void testPollExpiredPlansExceptionOnPublish() {
        String key1 = "autosre:pending:async:" + planId1;
        String deadlineKey1 = "autosre:pending:async:deadline:" + planId1;

        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(key1);

        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get(deadlineKey1)).thenReturn(System.currentTimeMillis() - 1000L);
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId1)).thenReturn(false);
        when(valueOperations.get(key1)).thenReturn(plan1);

        doThrow(new RuntimeException("Kafka error")).when(producer).publishApproved(plan1);

        poller.pollExpiredPlans();

        verify(producer).publishApproved(plan1);
        verify(redisTemplate, never()).delete(key1);
    }

    @Test
    void testPollExpiredPlansInvalidUuid() {
        String keyInvalid = "autosre:pending:async:invalid-uuid";

        Cursor<String> cursor = mock(Cursor.class);
        when(cursor.hasNext()).thenReturn(true, false);
        when(cursor.next()).thenReturn(keyInvalid);

        when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);

        poller.pollExpiredPlans();

        verify(redisTemplate, never()).hasKey(anyString());
        verify(producer, never()).publishApproved(any());
    }
}
