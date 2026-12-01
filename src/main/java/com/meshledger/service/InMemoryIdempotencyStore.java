package com.meshledger.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The default claim store, inside this JVM. ConcurrentHashMap.putIfAbsent is
 * the JVM-local equivalent of Redis SETNX, so it keeps the IdempotencyStore
 * contract for one server, but not across replicas.
 */
@Service
@ConditionalOnProperty(name = "upi.mesh.idempotency.store", havingValue = "memory", matchIfMissing = true)
public class InMemoryIdempotencyStore implements IdempotencyStore {

    @Autowired private Clock clock;

    private final Map<String, Instant> seen = new ConcurrentHashMap<>();

    @Value("${upi.mesh.idempotency-ttl-seconds:86400}")
    private long ttlSeconds;

    @Override
    public boolean claim(String packetHash) {
        Instant now = Instant.now(clock);
        Instant prev = seen.putIfAbsent(packetHash, now);
        return prev == null;
    }

    @Override
    public long size() {
        return seen.size();
    }

    /** Periodically evict entries past their TTL so the map doesn't grow forever. */
    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant cutoff = Instant.now(clock).minusSeconds(ttlSeconds);
        seen.entrySet().removeIf(e -> e.getValue().isBefore(cutoff));
    }

    @Override
    public void clear() {
        seen.clear();
    }
}
