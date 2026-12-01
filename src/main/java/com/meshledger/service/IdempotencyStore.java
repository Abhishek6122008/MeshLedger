package com.meshledger.service;

/**
 * The "seen it" list: which packet hashes have already been claimed.
 *
 * The contract every store keeps:
 *   - claim(hash) returns true on the first call and false on every call after
 *     it, until the hash's TTL runs out;
 *   - it is atomic: if 100 threads (or 3 servers) claim the same hash at once,
 *     exactly one gets true.
 *
 * This is what stops "three bridges deliver at once" from moving money three
 * times. The ingestion code only sees this interface, so the store can live in
 * memory or in Redis without it caring which.
 */
public interface IdempotencyStore {

    /** True if this caller is the first to claim the hash; false for a duplicate. */
    boolean claim(String packetHash);

    /**
     * Remembers the answer a claimed packet got, for the rest of the claim's
     * TTL, so a duplicate can be told what happened to the original.
     */
    void record(String packetHash, String answer);

    /**
     * The answer recorded for a claimed hash, or null while the first caller
     * is still working on it (or if the claim has expired).
     */
    String answer(String packetHash);

    /** How many hashes are remembered right now (for the dashboard). */
    long size();

    /** Forget every claim. Test and demo helper. */
    void clear();
}
