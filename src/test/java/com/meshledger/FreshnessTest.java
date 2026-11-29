package com.meshledger;

import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The freshness window reads the injected clock, so a test can make a packet a day old without waiting a day. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:freshness")
class FreshnessTest {

    @TestConfiguration
    static class Config {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.parse("2026-11-29T10:00:00Z"));
        }
    }

    @Autowired private MutableClock clock;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @Test
    void aPacketOlderThanTheWindowIsStale() throws Exception {
        MeshPacket packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("5.00"), "1234", 3);
        clock.advance(Duration.ofSeconds(86_401));

        IngestResult r = bridge.ingest(packet, "bridge-a", 1);

        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.STALE_PACKET, r.reason());
    }

    @Test
    void aPacketSignedInTheFutureIsRefused() throws Exception {
        clock.advance(Duration.ofMinutes(10));
        MeshPacket packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("5.00"), "1234", 3);
        clock.advance(Duration.ofMinutes(-10));

        IngestResult r = bridge.ingest(packet, "bridge-a", 1);

        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.FUTURE_DATED, r.reason());
    }
}
