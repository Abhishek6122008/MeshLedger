package com.meshledger;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** The Redis the tests run against: redis:8-alpine, pinned by digest (the same image as Gratis's benchmarks). */
public final class RedisContainers {

    public static final DockerImageName REDIS_8 =
            DockerImageName.parse("redis@sha256:7958cfbb9d152f87dadfbc89f1b0b15938f0b81ff8982feb327476f4911935c3");

    private RedisContainers() {
    }

    @SuppressWarnings("resource") // stopped by Testcontainers at the end of the run
    public static GenericContainer<?> redis8() {
        return new GenericContainer<>(REDIS_8).withExposedPorts(6379);
    }

    public static String url(GenericContainer<?> redis) {
        return "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379);
    }
}
