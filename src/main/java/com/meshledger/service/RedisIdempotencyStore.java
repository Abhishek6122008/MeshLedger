package com.meshledger.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.RedisStringCommands.SetOption;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.types.Expiration;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * A claim store every replica shares, in Redis or anything that speaks its
 * protocol (Gratis included). Chosen with upi.mesh.idempotency.store=redis.
 *
 * A claim is one command, so it is atomic on the server:
 *
 *   SET meshledger:claim:{packetHash} 1 EX 86400 NX
 *
 * "OK" means this caller is first; nil means the hash is already claimed. EX
 * makes the key free itself after the TTL, so no eviction job is needed.
 *
 * When the first caller is done, it replaces the "1" with the answer, keeping
 * the TTL, so duplicates can read what happened:
 *
 *   SET meshledger:claim:{packetHash} {answer} XX KEEPTTL
 */
@Service
@ConditionalOnProperty(name = "upi.mesh.idempotency.store", havingValue = "redis")
public class RedisIdempotencyStore implements IdempotencyStore {

    static final String PREFIX = "meshledger:claim:";
    static final String IN_PROGRESS = "1";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public RedisIdempotencyStore(StringRedisTemplate redis,
                                 @Value("${upi.mesh.idempotency-ttl-seconds:86400}") long ttlSeconds) {
        this.redis = redis;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    @Override
    public boolean claim(String packetHash) {
        // Boolean.TRUE, not just non-null: a failed call must never count as a win.
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(PREFIX + packetHash, IN_PROGRESS, ttl));
    }

    @Override
    public void record(String packetHash, String answer) {
        byte[] key = (PREFIX + packetHash).getBytes(StandardCharsets.UTF_8);
        byte[] value = answer.getBytes(StandardCharsets.UTF_8);
        redis.execute((RedisCallback<Boolean>) c ->
                c.stringCommands().set(key, value, Expiration.keepTtl(), SetOption.ifPresent()));
    }

    @Override
    public String answer(String packetHash) {
        String value = redis.opsForValue().get(PREFIX + packetHash);
        return value == null || value.equals(IN_PROGRESS) ? null : value;
    }

    /** Not tracked: counting would mean scanning the keyspace on every dashboard poll. */
    @Override
    public long size() {
        return -1;
    }

    /** Deletes every claim key. Uses KEYS, so it is for the demo reset and tests only. */
    @Override
    public void clear() {
        var keys = redis.keys(PREFIX + "*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
    }
}
