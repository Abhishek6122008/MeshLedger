package com.meshledger.idempotency;

import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;

/** What a claim holds: still being processed, or done with its outcome. */
public record ClaimRecord(State state, Outcome outcome, Reason reason, Long transactionId) {

    public enum State { IN_PROGRESS, DONE }

    public static final ClaimRecord IN_PROGRESS = new ClaimRecord(State.IN_PROGRESS, null, null, null);

    public static ClaimRecord done(Outcome outcome, Reason reason, Long transactionId) {
        return new ClaimRecord(State.DONE, outcome, reason, transactionId);
    }

    /** One line of text, for stores that keep strings: {@code IN_PROGRESS}, or {@code DONE SETTLED - 42}. */
    public String encode() {
        if (state == State.IN_PROGRESS) return "IN_PROGRESS";
        return "DONE " + outcome + " " + (reason == null ? "-" : reason) + " " + (transactionId == null ? "-" : transactionId);
    }

    public static ClaimRecord decode(String text) {
        if (text.equals("IN_PROGRESS")) return IN_PROGRESS;
        String[] parts = text.split(" ");
        if (parts.length != 4 || !parts[0].equals("DONE")) throw new IllegalArgumentException("not a claim record: " + text);
        return done(Outcome.valueOf(parts[1]),
                parts[2].equals("-") ? null : Reason.valueOf(parts[2]),
                parts[3].equals("-") ? null : Long.valueOf(parts[3]));
    }
}
