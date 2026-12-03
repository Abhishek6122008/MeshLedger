package com.meshledger;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.model.Transaction;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.IdempotencyStore;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.service.SettlementService;
import com.meshledger.support.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Fineract lesson 1's change: a mesh packet is the only copy of its payment,
 * so a claim whose holder fails must not block it for 24 hours.
 */
@SpringBootTest
class LeaseTest {

    /** Settlement that crashes on the next N calls, like a server falling over mid-payment. */
    static class CrashingSettlement extends SettlementService {
        private final AtomicInteger crashes = new AtomicInteger();

        // Methods, not the field: the bean injected is a transactional proxy, whose own fields are empty.
        public void crashNext(int n) { crashes.set(n); }

        @Override
        @Transactional
        public Transaction settle(PaymentInstruction i, String hash, String bridge, int hops) {
            if (crashes.getAndUpdate(n -> Math.max(0, n - 1)) > 0) throw new IllegalStateException("server fell over");
            return super.settle(i, hash, bridge, hops);
        }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary MovableClock movableClock() { return new MovableClock(); }
        @Bean @Primary CrashingSettlement crashingSettlement() { return new CrashingSettlement(); }
    }

    @Autowired private MovableClock clock;
    @Autowired private CrashingSettlement settlement;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private IdempotencyStore claims;
    @Autowired private HybridCryptoService crypto;

    @AfterEach
    void reset() {
        clock.reset();
        settlement.crashNext(0);
    }

    private MeshPacket packet() throws Exception {
        return demo.createPacket("carol@demo", "alice@demo", new BigDecimal("2.00"), "1234", 5);
    }

    // The roadmap's test: crash after the claim, and the packet still settles later.
    @Test
    void aPacketWhoseSettlementCrashedSettlesOnItsNextCopy() throws Exception {
        MeshPacket p = packet();
        settlement.crashNext(1);
        IngestResult first = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.INVALID, first.outcome());
        assertEquals(Reason.INTERNAL_ERROR, first.reason());
        assertEquals(Outcome.SETTLED, bridge.ingest(p, "bridge-b", 1).outcome()); // released at once: no wait
    }

    // A server that dies outright never gets to release its claim; the lease frees it.
    @Test
    void aClaimWhoseHolderDiedLapsesAfterTheLease() throws Exception {
        MeshPacket p = packet();
        assertEquals(true, claims.claim(crypto.fingerprint(crypto.decodeCanonical(p.getCiphertext())))); // claimed, then the holder "dies"

        IngestResult meanwhile = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.DUPLICATE, meanwhile.outcome());
        assertEquals(Reason.IN_PROGRESS, meanwhile.reason());

        clock.move(Duration.ofSeconds(29));
        assertEquals(Outcome.DUPLICATE, bridge.ingest(p, "bridge-b", 1).outcome());
        clock.move(Duration.ofSeconds(2));
        assertEquals(Outcome.SETTLED, bridge.ingest(p, "bridge-c", 1).outcome());
    }

    @Test
    void anAnsweredClaimDoesNotLapse() throws Exception {
        MeshPacket p = packet();
        IngestResult first = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.SETTLED, first.outcome());
        clock.move(Duration.ofHours(1));
        IngestResult later = bridge.ingest(p, "bridge-b", 1);
        assertEquals(Outcome.DUPLICATE, later.outcome());
        assertEquals(Outcome.SETTLED, later.original());
        assertEquals(first.transactionId(), later.transactionId());
    }
}
