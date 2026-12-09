package com.meshledger.risk;

import org.junit.jupiter.api.Test;

import static com.meshledger.risk.RiskCounters.DAY;
import static com.meshledger.risk.RiskCounters.HOUR;
import static org.junit.jupiter.api.Assertions.assertEquals;

class InMemoryRiskCountersTest extends RiskCountersContract {

    private final InMemoryRiskCounters counters = new InMemoryRiskCounters();

    @Override
    RiskCounters counters() {
        return counters;
    }

    // In memory the day is the 24 hours before the payment, as in training, so it reaches back across midnight.
    @Test
    void theDayIsTheTwentyFourHoursBefore() {
        long midnight = 1_000 * DAY;
        pay("a", "b", "bridge-1", midnight - HOUR);
        assertEquals(1, pay("a", "c", "bridge-1", midnight + HOUR).senderPayees());
    }
}
