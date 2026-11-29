package com.meshledger;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** The three-bridges test again, with the claims in a real redis:8. Skipped where Docker isn't running. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = {
        "upi.mesh.idempotency.store=redis",
        "spring.datasource.url=jdbc:h2:mem:redisclaims"})
class RedisIdempotencyConcurrencyTest extends IdempotencyConcurrencyTest {

    @Container
    static final GenericContainer<?> REDIS = RedisContainers.redis8();

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("upi.mesh.redis.url", () -> RedisContainers.url(REDIS));
    }
}
