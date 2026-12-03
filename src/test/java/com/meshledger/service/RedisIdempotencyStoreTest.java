package com.meshledger.service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

/** The exact command the Redis store sends, without a Redis server. */
class RedisIdempotencyStoreTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisIdempotencyStore store;

    RedisIdempotencyStoreTest() {
        when(redis.opsForValue()).thenReturn(values);
        store = new RedisIdempotencyStore(redis, 86400, 30);
    }

    @Test
    void claimIsOneSetNxWithTheLease() {
        when(values.setIfAbsent("meshledger:claim:abc", "1", Duration.ofSeconds(30))).thenReturn(true);
        assertTrue(store.claim("abc"));
        verify(values).setIfAbsent("meshledger:claim:abc", "1", Duration.ofSeconds(30));
    }

    @Test
    void anAlreadyClaimedHashIsADuplicate() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);
        assertFalse(store.claim("abc"));
    }

    // Inside a pipeline or transaction the template answers null; that must not count as a win.
    @Test
    void noAnswerIsNotAClaim() {
        when(values.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(null);
        assertFalse(store.claim("abc"));
    }

    @Test
    void anAnswerIsReadBackButAClaimInProgressHasNone() {
        when(values.get("meshledger:claim:abc")).thenReturn("SETTLED||42");
        when(values.get("meshledger:claim:new")).thenReturn("1");
        assertEquals("SETTLED||42", store.answer("abc"));
        assertNull(store.answer("new"));
        assertNull(store.answer("gone"));
    }
}
