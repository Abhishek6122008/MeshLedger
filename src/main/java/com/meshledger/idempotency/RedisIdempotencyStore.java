package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Claims in Redis (or anything that speaks its protocol, such as Gratis), shared by every replica. Each claim is one
 * string key, {@code meshledger:claim:<fingerprint>}, holding a {@link ClaimRecord} in its text form. The commands:
 * <ul>
 *   <li>claim: {@code SET <key> IN_PROGRESS EX <ttl> NX}. {@code OK} means first; nil means taken, so then
 *       {@code GET <key>} reads the record. If that GET finds nothing, the claim expired in between: claim again.</li>
 *   <li>complete: {@code SET <key> "DONE <outcome> <reason> <txId>" EX <ttl>}</li>
 *   <li>release: {@code DEL <key>}</li>
 * </ul>
 * Lettuce writes SET's options in that order (EX before NX); Redis accepts them in any order.
 */
@Component
@ConditionalOnProperty(name = "upi.mesh.idempotency.store", havingValue = "redis")
public class RedisIdempotencyStore implements IdempotencyStore, DisposableBean {

    static final String PREFIX = "meshledger:claim:";

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final RedisCommands<String, String> redis;

    public RedisIdempotencyStore(@Value("${upi.mesh.redis.url:redis://localhost:6379}") String url) {
        client = RedisClient.create(url);
        connection = client.connect(); // thread-safe: every request thread shares it
        redis = connection.sync();
    }

    @Override
    public ClaimResult claim(String key, Duration ttl) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if ("OK".equals(redis.set(PREFIX + key, ClaimRecord.IN_PROGRESS.encode(), SetArgs.Builder.ex(ttl).nx()))) {
                return ClaimResult.FIRST;
            }
            String held = redis.get(PREFIX + key);
            if (held != null) return ClaimResult.taken(ClaimRecord.decode(held));
        }
        throw new IllegalStateException("claim on " + key + " kept expiring between SET NX and GET");
    }

    @Override
    public void complete(String key, Outcome outcome, Reason reason, Long transactionId, Duration ttl) {
        redis.set(PREFIX + key, ClaimRecord.done(outcome, reason, transactionId).encode(), SetArgs.Builder.ex(ttl));
    }

    @Override
    public void release(String key) {
        redis.del(PREFIX + key);
    }

    /** Not counted: DBSIZE would count every key in the database, and SCAN over all of them is too slow here. */
    @Override
    public long size() {
        return -1;
    }

    /** Not done: other replicas share these claims, and deleting them would let a packet settle twice. */
    @Override
    public boolean clear() {
        return false;
    }

    @Override
    public void destroy() {
        connection.close();
        client.shutdown();
    }
}
