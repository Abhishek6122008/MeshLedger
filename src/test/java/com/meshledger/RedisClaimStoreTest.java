package com.meshledger;

import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.service.IdempotencyStore;
import com.meshledger.service.RedisIdempotencyStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every IdempotencyConcurrencyTest case again, with claims in a real Redis
 * (or any RESP server: -Dclaimstore.image=gratis:abc1234 runs them on Gratis).
 * Skipped when Docker isn't available.
 */
@Testcontainers(disabledWithoutDocker = true)
class RedisClaimStoreTest extends IdempotencyConcurrencyTest {

    @Container
    static final GenericContainer<?> server =
            new GenericContainer<>(System.getProperty("claimstore.image", "redis:8.2.2")).withExposedPorts(6379);

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("upi.mesh.idempotency.store", () -> "redis");
        registry.add("spring.data.redis.host", server::getHost);
        registry.add("spring.data.redis.port", () -> server.getMappedPort(6379));
    }

    @Autowired private IdempotencyStore store;
    @Autowired private StringRedisTemplate redis;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @Test
    void theRedisStoreIsTheOneInUse() {
        assertInstanceOf(RedisIdempotencyStore.class, store);
    }

    @Test
    void theAnswerIsKeptForTheFullTtl() throws Exception {
        MeshPacket p = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("2.00"), "1234", 5);
        BridgeIngestionService.IngestResult r = bridge.ingest(p, "bridge-a", 1);
        String key = "meshledger:claim:" + r.packetHash();
        // Claimed with a 30 s lease, then the answer replaces it for 24 hours.
        assertEquals("SETTLED||" + r.transactionId(), redis.opsForValue().get(key));
        Long ttl = redis.getExpire(key);
        assertTrue(ttl != null && ttl > 86_000 && ttl <= 86_400, "TTL was " + ttl);
        assertEquals(Outcome.SETTLED, bridge.ingest(p, "bridge-b", 1).original());
    }
}
