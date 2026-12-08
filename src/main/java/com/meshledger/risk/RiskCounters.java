package com.meshledger.risk;

/**
 * What the server remembers about who paid whom, for the Day 24 features. Everything is counted by when a payment was
 * signed, not when it arrived: offline payments reach the server late and out of order, and counting by arrival would
 * blur a burst of spending into a trickle (the reason Gratis's WINCR exists).
 *
 * {@link #see} answers from the payments signed before this one that the server has already been told about, then
 * remembers this one. A payment that arrives after later ones still counts for them from then on.
 */
public interface RiskCounters {

    /**
     * One payment. {@code place} is where it entered the network as far as the server can tell, the bridge that
     * delivered it. {@code flagged} means it went past its hold: it counts towards the sender's repeat overspends.
     */
    record Event(String sender, String receiver, String place, long signedAtMillis, boolean flagged) {}

    /**
     * The counts before {@code event}: the sender's payments in the hour before, other places they paid from in the day
     * before, different people they paid and different people who paid the receiver in the day before, earlier payments
     * the other way (receiver to sender), and the sender's earlier flagged payments.
     */
    record Seen(int senderLastHour, int senderOtherPlaces, int senderPayees, int receiverPayers, int reversePairs,
                int senderFlags) {}

    Seen see(Event event);

    long HOUR = 3_600_000L, DAY = 24 * HOUR;
}
