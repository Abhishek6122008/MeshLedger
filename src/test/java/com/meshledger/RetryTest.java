package com.meshledger;

import com.meshledger.model.Account;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.model.Transaction;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.service.SettlementService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Fineract lesson 2: a write collision is retried, not reported as a failure.
 *
 * The natural collision (two payments on one account racing on @Version, 24 of
 * 40 in Day 16's storm) is gone since settlement locks accounts in order, so
 * this settlement throws the same exceptions Spring raises for one.
 */
@SpringBootTest
class RetryTest {

    static class CollidingSettlement extends SettlementService {
        private final AtomicInteger collisions = new AtomicInteger();
        private final AtomicInteger calls = new AtomicInteger();
        private volatile Supplier<RuntimeException> collision = () -> null;

        // Methods, not fields: the bean injected is a transactional proxy.
        public void collideNext(int n, Supplier<RuntimeException> kind) { collisions.set(n); collision = kind; calls.set(0); }
        public int calls() { return calls.get(); }

        @Override
        @Transactional
        public Transaction settle(PaymentInstruction i, String hash, String bridge, int hops) {
            calls.incrementAndGet();
            if (collisions.getAndUpdate(n -> Math.max(0, n - 1)) > 0) throw collision.get();
            return super.settle(i, hash, bridge, hops);
        }
    }

    @TestConfiguration
    static class Config {
        @Bean @Primary CollidingSettlement collidingSettlement() { return new CollidingSettlement(); }
    }

    @Autowired private CollidingSettlement settlement;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @AfterEach
    void reset() { settlement.collideNext(0, () -> null); }

    private MeshPacket packet() throws Exception {
        return demo.createPacket("bob@demo", "dave@demo", new BigDecimal("1.50"), "1234", 5);
    }

    private static RuntimeException versionConflict() {
        return new ObjectOptimisticLockingFailureException(Account.class, "bob@demo");
    }

    @Test
    void aVersionConflictIsRetriedAndThePaymentSettles() throws Exception {
        settlement.collideNext(2, RetryTest::versionConflict);
        assertEquals(Outcome.SETTLED, bridge.ingest(packet(), "bridge-a", 1).outcome());
        assertEquals(3, settlement.calls());
    }

    @Test
    void aLockTimeoutIsRetriedToo() throws Exception {
        settlement.collideNext(1, () -> new CannotAcquireLockException("lock wait timeout"));
        assertEquals(Outcome.SETTLED, bridge.ingest(packet(), "bridge-a", 1).outcome());
        assertEquals(2, settlement.calls());
    }

    // Past the last attempt it fails, but releases the claim, so the packet's next copy settles.
    @Test
    void pastTheLastAttemptTheClaimIsReleased() throws Exception {
        MeshPacket p = packet();
        settlement.collideNext(3, RetryTest::versionConflict);
        IngestResult first = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.INVALID, first.outcome());
        assertEquals(Reason.INTERNAL_ERROR, first.reason());
        assertEquals(3, settlement.calls());
        assertEquals(Outcome.SETTLED, bridge.ingest(p, "bridge-b", 1).outcome());
    }

    @Test
    void otherFailuresAreNotRetried() throws Exception {
        settlement.collideNext(1, () -> new IllegalStateException("not a collision"));
        assertEquals(Reason.INTERNAL_ERROR, bridge.ingest(packet(), "bridge-a", 1).reason());
        assertEquals(1, settlement.calls());
    }
}
