package com.meshledger.sim;

import java.math.BigDecimal;

/**
 * One line of the labelled event log: an offline payment as the mesh would see it, plus the answer only the simulator
 * knows. The spend-tag fields are what a phone could read in clear text; {@code fraud}, {@code kind} and {@code group}
 * are the labels.
 *
 * @param seq        the sender's hold (allowance) number, one per simulated day
 * @param cumulative the sender's running total for that hold after this payment, as its spend tag claims
 * @param allowance  what the hold reserved
 * @param group      who goes to train or test together: the ring for mules, the user for everyone else
 */
public record Payment(long id, long minute, int basement, String sender, String receiver, BigDecimal amount, long seq,
                      BigDecimal cumulative, BigDecimal allowance, boolean fraud, Kind kind, String group) {

    /** One CSV line, in the order of {@link #CSV_HEADER}. */
    public String csv() {
        return id + "," + minute + "," + basement + "," + sender + "," + receiver + "," + amount.toPlainString() + ","
                + seq + "," + cumulative.toPlainString() + "," + allowance.toPlainString() + "," + (fraud ? 1 : 0) + ","
                + kind + "," + group;
    }

    public static final String CSV_HEADER =
            "id,minute,basement,sender,receiver,amount,seq,cumulative,allowance,fraud,kind,group";
}
