package com.meshledger.service;

/** Why a packet was {@link Outcome#REJECTED} or {@link Outcome#INVALID}. */
public enum Reason {
    /** The sender's balance is below the amount. */
    INSUFFICIENT_FUNDS,
    /** The ciphertext doesn't open with the server's key: tampered, truncated or junk. */
    DECRYPTION_FAILED,
    /** Signed longer ago than the freshness window allows. */
    STALE_PACKET,
    /** Signed more than the allowed clock skew in the future. */
    FUTURE_DATED,
    /** Anything not foreseen. */
    INTERNAL_ERROR
}
