package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Claims in a ConcurrentHashMap: the default, and right for one server. Each replica would have its own map, so
 * replicas need the Redis store. {@code compute} runs atomically per key, which makes it the JVM's {@code SET NX}.
 */
@Component
@ConditionalOnProperty(name = "upi.mesh.idempotency.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryIdempotencyStore implements IdempotencyStore {

    private record Held(ClaimRecord record, Instant expiresAt) {}

    private final Map<String, Held> claims = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryIdempotencyStore(Clock clock) {
        this.clock = clock;
    }

    @Override
    public ClaimResult claim(String key, Duration ttl) {
        Instant now = clock.instant();
        boolean[] first = {false};
        Held held = claims.compute(key, (k, old) -> {
            if (old != null && now.isBefore(old.expiresAt())) return old;
            first[0] = true;
            return new Held(ClaimRecord.IN_PROGRESS, now.plus(ttl));
        });
        return first[0] ? ClaimResult.FIRST : ClaimResult.taken(held.record());
    }

    @Override
    public void complete(String key, Outcome outcome, Reason reason, Long transactionId, Duration ttl) {
        claims.put(key, new Held(ClaimRecord.done(outcome, reason, transactionId), clock.instant().plus(ttl)));
    }

    @Override
    public void release(String key) {
        claims.remove(key);
    }

    @Override
    public long size() {
        return claims.size();
    }

    @Override
    public boolean clear() {
        claims.clear();
        return true;
    }

    /** Drops expired claims every minute so the map doesn't grow forever. */
    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant now = clock.instant();
        claims.values().removeIf(held -> !now.isBefore(held.expiresAt()));
    }
}
