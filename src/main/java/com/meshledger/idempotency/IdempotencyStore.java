package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;

import java.time.Duration;

/**
 * The "seen it" list: one claim per packet fingerprint, so that of all the copies the mesh delivers, one is
 * processed and the rest get its answer.
 *
 * <p>A claim is a record, not a flag (Fineract's {@code Idempotency-Key}, lesson 1). It starts {@code IN_PROGRESS}
 * and becomes {@code DONE} with the final outcome, so a copy that arrives later learns what happened to the payment.
 *
 * <p>Which store runs is set by {@code upi.mesh.idempotency.store}: {@code memory} (the default, one JVM) or
 * {@code redis} (shared by every replica).
 */
public interface IdempotencyStore {

    /**
     * Claims a key for {@code ttl}, atomically: of any number of callers at once, exactly one is first. The first
     * caller's claim is now {@code IN_PROGRESS}; everyone else gets the record that is there.
     */
    ClaimResult claim(String key, Duration ttl);

    /** Records the final answer for a key this caller claimed. Copies that arrive within {@code ttl} get it back. */
    void complete(String key, Outcome outcome, Reason reason, Long transactionId, Duration ttl);

    /** Drops a claim after a failure that must not block the packet, so its next copy can be processed. */
    void release(String key);

    /** How many claims are held, or -1 if this store can't count them cheaply. */
    long size();

    /** Forgets every claim (the demo's reset). Returns false if this store doesn't do that. */
    boolean clear();
}
