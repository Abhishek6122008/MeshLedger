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

    /** When a hash was claimed, the answer it got (null while in progress), and when an unanswered claim lapses. */
    record Entry(Instant claimedAt, String answer, Instant leaseUntil) {
        boolean lapsed(Instant now) { return answer == null && !now.isBefore(leaseUntil); }
    }

    private final Map<String, Entry> seen = new ConcurrentHashMap<>();

    @Value("${upi.mesh.idempotency-ttl-seconds:86400}")
    private long ttlSeconds;

    @Value("${upi.mesh.claim-lease-seconds:30}")
    private long leaseSeconds;

    @Override
    public boolean claim(String packetHash) {
        Instant now = Instant.now(clock);
        Entry mine = new Entry(now, null, now.plusSeconds(leaseSeconds));
        // Atomic per key: a new hash, or one whose holder's lease ran out, becomes ours; anything else stays.
        Entry after = seen.compute(packetHash, (hash, e) -> e == null || e.lapsed(now) ? mine : e);
        return after == mine;
    }

    @Override
    public void release(String packetHash) {
        seen.computeIfPresent(packetHash, (hash, e) -> e.answer() == null ? null : e);
    }

    @Override
    public void record(String packetHash, String answer) {
        Instant now = Instant.now(clock);
        seen.computeIfPresent(packetHash, (hash, e) -> new Entry(now, answer, e.leaseUntil()));
    }

    @Override
    public String answer(String packetHash) {
        Entry e = seen.get(packetHash);
        return e == null ? null : e.answer();
    }

    @Override
    public long size() {
        return seen.size();
    }

    /** Periodically evict entries past their TTL so the map doesn't grow forever. */
    @Scheduled(fixedDelay = 60_000)
    public void evictExpired() {
        Instant cutoff = Instant.now(clock).minusSeconds(ttlSeconds);
        Instant now = Instant.now(clock);
        seen.entrySet().removeIf(e -> e.getValue().claimedAt().isBefore(cutoff) || e.getValue().lapsed(now));
    }

    @Override
    public void clear() {
        seen.clear();
    }
}
