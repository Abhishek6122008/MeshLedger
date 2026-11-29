package com.meshledger.service;

/** What happened to one delivered copy of a packet. */
public enum Outcome {
    /** Money moved: the debit, the credit and a {@code SETTLED} row in the ledger. */
    SETTLED,
    /** A final no that the ledger records as a {@code REJECTED} row, such as a sender who can't cover the amount. */
    REJECTED,
    /** This packet was already handled. No money moved for this copy. */
    DUPLICATE,
    /** The packet can never settle: it doesn't open, it's stale, or the payment breaks a rule. No money moved. */
    INVALID
}
