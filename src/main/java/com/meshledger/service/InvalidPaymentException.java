package com.meshledger.service;

/**
 * A payment that breaks a rule and can never settle, such as one naming an account that doesn't exist. It is a
 * business answer, not a crash, so the bridge gets {@link Outcome#INVALID} with this reason.
 */
public class InvalidPaymentException extends RuntimeException {

    private final Reason reason;

    public InvalidPaymentException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
