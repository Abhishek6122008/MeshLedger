package com.meshledger.blocklist;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The roadmap's Day 26 measure: false-positive rate against filter size, held to what the filter promises. */
class BlocklistFalsePositiveTest {

    @Test
    void filledToCapacityItStaysNearItsTarget() {
        for (double target : new double[] {0.1, 0.01, 0.001}) {
            EvaluateBlocklistCli.Row r = EvaluateBlocklistCli.measure(10_000, target, 10_000);
            assertTrue(r.measured() < 1.5 * target, "target " + target + ", measured " + r.measured());
        }
    }

    // Sized as the service sizes it, for twice the accounts, it does much better than its target.
    @Test
    void halfFullItIsWellUnderItsTarget() {
        EvaluateBlocklistCli.Row r = EvaluateBlocklistCli.measure(5_000, 0.01, 10_000);
        assertTrue(r.measured() < 0.003, "measured " + r.measured());
        assertTrue(r.bytes() < 12_100, r.bytes() + " bytes for 5,000 accounts");
    }
}
