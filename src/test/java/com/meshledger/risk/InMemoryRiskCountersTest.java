package com.meshledger.risk;

import com.meshledger.risk.RiskCounters.Event;
import com.meshledger.risk.RiskCounters.Seen;
import org.junit.jupiter.api.Test;

import static com.meshledger.risk.RiskCounters.DAY;
import static com.meshledger.risk.RiskCounters.HOUR;
import static org.junit.jupiter.api.Assertions.*;

class InMemoryRiskCountersTest {

    private final InMemoryRiskCounters counters = new InMemoryRiskCounters();
    private static final long T = 1_000 * DAY;

    private Seen pay(String from, String to, String place, long at) {
        return counters.see(new Event(from, to, place, at, false));
    }

    @Test
    void theFirstPaymentSeesNothing() {
        assertEquals(new Seen(0, 0, 0, 0, 0, 0), pay("a", "b", "bridge-1", T));
    }

    @Test
    void countsOnlyPaymentsSignedBeforeWithinTheirWindows() {
        pay("a", "b", "bridge-1", T);
        pay("a", "c", "bridge-2", T + 10 * 60_000);
        pay("a", "c", "bridge-1", T - 2 * HOUR); // in the day, not the hour
        Seen seen = pay("a", "d", "bridge-1", T + 30 * 60_000);
        assertEquals(2, seen.senderLastHour());
        assertEquals(1, seen.senderOtherPlaces()); // bridge-2; bridge-1 is where this one came in
        assertEquals(2, seen.senderPayees());      // b and c
        Seen muchLater = pay("a", "e", "bridge-1", T + 2 * DAY);
        assertEquals(new Seen(0, 0, 0, 0, 0, 0), muchLater);
    }

    // Offline payments arrive out of order: one signed earlier but delivered later counts by when it was signed.
    @Test
    void aLateArrivalCountsByWhenItWasSigned() {
        pay("a", "b", "bridge-1", T + 30 * 60_000);
        Seen early = pay("a", "c", "bridge-1", T);
        assertEquals(0, early.senderLastHour(), "the other one was signed after it");
        Seen later = pay("a", "d", "bridge-1", T + 40 * 60_000);
        assertEquals(2, later.senderLastHour());
    }

    @Test
    void fanInReversePairsAndFlags() {
        pay("s1", "m", "x", T);
        pay("s2", "m", "y", T + 1);
        assertEquals(2, pay("s3", "m", "z", T + 2).receiverPayers());
        assertEquals(1, pay("m", "s1", "x", T + 3).reversePairs());
        counters.see(new Event("o", "b", "x", T, true));
        counters.see(new Event("o", "b", "x", T + DAY * 3, true));
        assertEquals(2, pay("o", "c", "x", T + DAY * 5).senderFlags(), "flags are kept beyond the windows");
    }
}
