package com.meshledger;

import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Every BooksTest case on Postgres, with the schema built by the same
 * Liquibase changesets and checked by Hibernate's validate. Skipped without Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@ActiveProfiles("postgres")
class PostgresBooksTest extends BooksTest {

    @Container
    static final GenericContainer<?> postgres = new GenericContainer<>("postgres:17.6")
            .withEnv("POSTGRES_DB", "meshledger")
            .withEnv("POSTGRES_USER", "meshledger")
            .withEnv("POSTGRES_PASSWORD", "meshledger")
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2));

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",
                () -> "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/meshledger");
    }
}
