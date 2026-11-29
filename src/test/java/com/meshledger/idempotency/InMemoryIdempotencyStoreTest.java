package com.meshledger.idempotency;

import com.meshledger.MutableClock;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryIdempotencyStoreTest extends IdempotencyStoreContract {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-29T10:00:00Z"));
    private final InMemoryIdempotencyStore store = new InMemoryIdempotencyStore(clock);

    @Override
    IdempotencyStore store() {
        return store;
    }

    @Test
    void aClaimLastsItsTtlAndNoLonger() {
        String key = newKey();
        store.claim(key, Duration.ofSeconds(60));

        clock.advance(Duration.ofSeconds(59));
        assertFalse(store.claim(key, Duration.ofSeconds(60)).first());
        clock.advance(Duration.ofSeconds(1));
        assertTrue(store.claim(key, Duration.ofSeconds(60)).first());
    }

    @Test
    void evictionDropsOnlyExpiredClaims() {
        store.claim("old", Duration.ofSeconds(10));
        store.claim("new", Duration.ofSeconds(100));
        clock.advance(Duration.ofSeconds(50));

        store.evictExpired();

        assertEquals(1, store.size());
    }
}
