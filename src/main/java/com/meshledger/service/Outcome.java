package com.meshledger.service;

/** What happened to one delivered copy of a packet. */
public enum Outcome {
    /** Kafka acknowledged the delivery. Settlement is still pending. */
    ACCEPTED,
    /** Money moved: the debit, the credit and a {@code SETTLED} row in the ledger. */
    SETTLED,
    /** A final no that the ledger records as a {@code REJECTED} row, such as a sender who can't cover the amount. */
    REJECTED,
    /** This packet was already handled; the result carries its original answer. No money moved for this copy. */
    DUPLICATE,
    /** Another copy of this packet is being processed right now. Send it again later (Fineract's 425 Too Early). */
    IN_PROGRESS,
    /** The packet can never settle: it doesn't open, it's stale, or the payment breaks a rule. No money moved. */
    INVALID,
    /** Something broke before an answer was reached. Nothing moved and the claim was released: send it again. */
    ERROR
}
