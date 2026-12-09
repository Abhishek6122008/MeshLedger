package com.meshledger.risk;

import com.meshledger.GratisContainers;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static com.meshledger.risk.RiskCounters.DAY;
import static com.meshledger.risk.RiskCounters.HOUR;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** The same contract on a real Gratis, shared by two replicas' worth of connections. Skipped without Docker. */
@Testcontainers(disabledWithoutDocker = true)
class GratisRiskCountersTest extends RiskCountersContract {

    @Container
    static final GenericContainer<?> GRATIS = GratisContainers.gratis();

    private static GratisRiskCounters counters, otherReplica;

    @BeforeAll
    static void connect() {
        counters = new GratisRiskCounters(GratisContainers.url(GRATIS));
        otherReplica = new GratisRiskCounters(GratisContainers.url(GRATIS));
    }

    @AfterAll
    static void disconnect() {
        counters.destroy();
        otherReplica.destroy();
    }

    @Override
    RiskCounters counters() {
        return counters;
    }

    // The point of Gratis: a payment taken by one replica counts for the next one, taken by another.
    @Test
    void replicasShareTheCounts() {
        counters.see(new RiskCounters.Event(who("a"), who("b"), "bridge-1", T, false));
        RiskCounters.Seen seen = otherReplica.see(new RiskCounters.Event(who("a"), who("c"), "bridge-2", T + 1, false));
        assertEquals(1, seen.senderLastHour());
        assertEquals(1, seen.senderOtherPlaces());
        assertEquals(1, seen.senderPayees());
    }

    // On Gratis the day is the UTC day it was signed in: a set per person per day.
    @Test
    void theDayIsTheCalendarDay() {
        long midnight = 1_000 * DAY;
        pay("a", "b", "bridge-1", midnight - HOUR);
        assertEquals(0, pay("a", "c", "bridge-1", midnight + HOUR).senderPayees());
    }

    @Test
    void aPaymentTooOldForTheWindowStillAnswers() {
        pay("a", "b", "bridge-1", T + 10 * DAY);
        assertEquals(0, pay("a", "c", "bridge-1", T).senderLastHour());
    }
}
