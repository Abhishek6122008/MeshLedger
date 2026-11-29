package com.meshledger.idempotency;

/** The answer to a claim: this caller is first, or the record an earlier caller left. */
public record ClaimResult(boolean first, ClaimRecord existing) {

    /** This caller is first: its claim is now IN_PROGRESS. */
    public static final ClaimResult FIRST = new ClaimResult(true, null);

    public static ClaimResult taken(ClaimRecord existing) {
        return new ClaimResult(false, existing);
    }
}
