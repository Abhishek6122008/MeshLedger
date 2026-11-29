package com.meshledger.service;

/** Why a packet was {@link Outcome#REJECTED} or {@link Outcome#INVALID}. */
public enum Reason {
    /** The sender's balance is below the amount. */
    INSUFFICIENT_FUNDS,
    /** The ciphertext isn't Base64, or isn't the canonical spelling of its bytes. */
    BAD_ENCODING,
    /** The ciphertext doesn't open with the server's key: tampered, truncated or junk. */
    DECRYPTION_FAILED,
    /** Signed longer ago than the freshness window allows. */
    STALE_PACKET,
    /** Signed more than the allowed clock skew in the future. */
    FUTURE_DATED,
    /** The sender or the receiver has no account here. */
    UNKNOWN_ACCOUNT,
    /** Not a payable amount: zero or less, more than 2 decimal places, or over the per-payment limit. */
    BAD_AMOUNT,
    /** A nonce longer than 64 characters, or none at all. */
    BAD_NONCE,
    /** The ledger already has this payment: same fingerprint, or same sender and nonce. */
    ALREADY_IN_LEDGER,
    /** Anything not foreseen. */
    INTERNAL_ERROR
}
