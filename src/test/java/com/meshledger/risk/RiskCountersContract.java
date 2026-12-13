package com.meshledger.risk;

import com.meshledger.risk.RiskCounters.Event;
import com.meshledger.risk.RiskCounters.Seen;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.meshledger.risk.RiskCounters.DAY;
import static com.meshledger.risk.RiskCounters.HOUR;
import static org.junit.jupiter.api.Assertions.*;

/** What every RiskCounters must do: in memory or on Gratis, the same counts for the same payments. */
abstract class RiskCountersContract {

    abstract RiskCounters counters();

    static final long T = 1_000 * DAY + 6 * HOUR;
    // Fresh names in every test, so tests sharing a Gratis don't see each other's payments.
    private final String run = UUID.randomUUID().toString().substring(0, 8);

    String who(String name) {
        return name + "-" + run;
    }

    Seen pay(String from, String to, String place, long at) {
        return counters().see(new Event(who(from), who(to), place, at, false));
    }

    @Test
    void theFirstPaymentSeesNothing() {
        assertEquals(new Seen(0, 0, 0, 0, 0, 0), pay("a", "b", "bridge-1", T));
    }

    @Test
    void countsThePaymentsBeforeItInTheHourAndTheDay() {
        pay("a", "b", "bridge-1", T);
        pay("a", "c", "bridge-2", T + 10 * 60_000);
        pay("a", "c", "bridge-1", T - 2 * HOUR); // in the day, not the hour
        Seen seen = pay("a", "d", "bridge-1", T + 30 * 60_000);
        assertEquals(2, seen.senderLastHour());
        assertEquals(1, seen.senderOtherPlaces()); // bridge-2; bridge-1 is where this one came in
        assertEquals(2, seen.senderPayees());      // b and c
        assertEquals(new Seen(0, 0, 0, 0, 0, 0), pay("a", "e", "bridge-1", T + 2 * DAY));
    }

    // Offline payments arrive out of order: one signed earlier but delivered later counts by when it was signed.
    @Test
    void aLateArrivalCountsByWhenItWasSignedInTheHour() {
        pay("a", "b", "bridge-1", T + 30 * 60_000);
        assertEquals(0, pay("a", "c", "bridge-1", T).senderLastHour(), "the other one was signed after it");
        assertEquals(2, pay("a", "d", "bridge-1", T + 40 * 60_000).senderLastHour());
    }

    @Test
    void fanInReversePairsAndFlags() {
        pay("s1", "m", "x", T);
        pay("s2", "m", "y", T + 1);
        assertEquals(2, pay("s3", "m", "z", T + 2).receiverPayers());
        assertEquals(1, pay("m", "s1", "x", T + 3).reversePairs());
        counters().see(new Event(who("o"), who("b"), "x", T, true));
        counters().see(new Event(who("o"), who("b"), "x", T + DAY * 3, true));
        assertEquals(2, pay("o", "c", "x", T + DAY * 5).senderFlags(), "flags are kept beyond the windows");
    }

    // The day is the 24 hours before the payment, as in training, so it reaches back across midnight.
    @Test
    void theDayIsTheTwentyFourHoursBefore() {
        long midnight = 1_000 * DAY;
        pay("a", "b", "bridge-1", midnight - 3 * HOUR);
        pay("a", "c", "bridge-1", midnight - 30 * HOUR); // over a day before: not counted
        assertEquals(1, pay("a", "d", "bridge-1", midnight + 3 * HOUR).senderPayees());
    }
}
