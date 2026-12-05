package com.meshledger.idempotency;

import com.meshledger.RedisContainers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The same contract as the in-memory store, on a real redis:8. Skipped where Docker isn't running. */
@Testcontainers(disabledWithoutDocker = true)
class RedisIdempotencyStoreTest extends IdempotencyStoreContract {

    @Container
    static final GenericContainer<?> REDIS = RedisContainers.redis8();

    private static RedisIdempotencyStore store;

    @BeforeAll
    static void connect() {
        store = new RedisIdempotencyStore(RedisContainers.url(REDIS));
    }

    @AfterAll
    static void disconnect() {
        store.destroy();
    }

    @Override
    IdempotencyStore store() {
        return store;
    }
}
