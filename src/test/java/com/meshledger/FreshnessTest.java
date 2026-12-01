package com.meshledger;

import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.support.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The 24 h freshness window, checked by moving the clock rather than waiting a day. */
@SpringBootTest
class FreshnessTest {

    @TestConfiguration
    static class Config {
        @Bean @Primary
        MovableClock movableClock() { return new MovableClock(); }
    }

    @Autowired private MovableClock clock;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @AfterEach
    void reset() { clock.reset(); }

    private MeshPacket packet() throws Exception {
        return demo.createPacket("alice@demo", "bob@demo", new BigDecimal("1.00"), "1234", 5);
    }

    @Test
    void aPacketJustInsideTheWindowSettles() throws Exception {
        MeshPacket p = packet();
        clock.move(Duration.ofHours(23).plusMinutes(59));
        assertEquals(Outcome.SETTLED, bridge.ingest(p, "bridge-a", 1).outcome());
    }

    @Test
    void aPacketOlderThan24HoursIsStale() throws Exception {
        MeshPacket p = packet();
        clock.move(Duration.ofHours(24).plusMinutes(1));
        BridgeIngestionService.IngestResult r = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.STALE_PACKET, r.reason());
    }

    @Test
    void aPacketFromTheFutureIsRefused() throws Exception {
        MeshPacket p = packet();
        clock.move(Duration.ofMinutes(-10));
        assertEquals(Reason.FUTURE_DATED, bridge.ingest(p, "bridge-a", 1).reason());
    }
}
