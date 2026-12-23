package com.autosre.recommendation.gate;

import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.RedisTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AsyncVetoCheckerTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    private AsyncVetoChecker vetoChecker;

    @BeforeEach
    void setUp() {
        vetoChecker = new AsyncVetoChecker(redisTemplate);
    }

    @Test
    void returnsTrueWhenVetoKeyExists() {
        UUID planId = UUID.randomUUID();
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId)).thenReturn(true);

        assertTrue(vetoChecker.hasVeto(planId.toString()));
    }

    @Test
    void returnsFalseWhenVetoKeyMissing() {
        UUID planId = UUID.randomUUID();
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId)).thenReturn(false);

        assertFalse(vetoChecker.hasVeto(planId.toString()));
    }

    @Test
    void returnsFalseForMalformedPlanId() {
        assertFalse(vetoChecker.hasVeto("not-a-uuid"));
        assertFalse(vetoChecker.hasVeto(null));
    }

    @Test
    void failsClosedWhenRedisUnavailable() {
        UUID planId = UUID.randomUUID();
        when(redisTemplate.hasKey("autosre:pending:async:veto:" + planId))
                .thenThrow(new RuntimeException("Redis down"));

        assertTrue(vetoChecker.hasVeto(planId.toString()));
    }
}
