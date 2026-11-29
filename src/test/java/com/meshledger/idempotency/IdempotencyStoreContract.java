package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What every claim store must do. Each store's test extends this with its own store. */
abstract class IdempotencyStoreContract {

    static final Duration TTL = Duration.ofHours(24);

    abstract IdempotencyStore store();

    static String newKey() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    @Test
    void ofManyCallersAtOnceExactlyOneIsFirst() throws Exception {
        String key = newKey();
        int callers = 64;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ClaimResult>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return store().claim(key, TTL);
            }));
        }
        start.countDown();
        int first = 0;
        for (Future<ClaimResult> r : results) {
            ClaimResult claim = r.get(10, TimeUnit.SECONDS);
            if (claim.first()) first++;
            else assertEquals(ClaimRecord.State.IN_PROGRESS, claim.existing().state());
        }
        pool.shutdown();
        assertEquals(1, first);
    }

    @Test
    void aLaterCallerGetsTheRecordedAnswer() {
        String key = newKey();
        assertTrue(store().claim(key, TTL).first());
        store().complete(key, Outcome.SETTLED, null, 42L, TTL);

        ClaimResult again = store().claim(key, TTL);

        assertFalse(again.first());
        assertEquals(ClaimRecord.done(Outcome.SETTLED, null, 42L), again.existing());
    }

    @Test
    void aRecordedRefusalKeepsItsReason() {
        String key = newKey();
        store().claim(key, TTL);
        store().complete(key, Outcome.INVALID, Reason.UNKNOWN_ACCOUNT, null, TTL);

        assertEquals(ClaimRecord.done(Outcome.INVALID, Reason.UNKNOWN_ACCOUNT, null), store().claim(key, TTL).existing());
    }

    @Test
    void aReleasedClaimLetsTheNextCopyIn() {
        String key = newKey();
        assertTrue(store().claim(key, TTL).first());
        store().release(key);

        assertTrue(store().claim(key, TTL).first());
    }
}
