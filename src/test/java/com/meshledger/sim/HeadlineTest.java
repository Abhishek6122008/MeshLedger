package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Day 27's headline, held as tests so its conclusions can't quietly change. Seed 2, never trained on. */
class HeadlineTest {

    private static Headline.Result find(List<Headline.Result> rs, String defence, double t) {
        return rs.stream().filter(r -> r.defence().equals(defence) && (Double.isNaN(t) ? Double.isNaN(r.threshold())
                : r.threshold() == t)).findFirst().orElseThrow();
    }

    private static List<Headline.Result> world(int pieces) {
        FraudSimulator.Config c = EvaluateReceiverCli.cli(2).withDoubleSpendPieces(pieces);
        return Headline.run(new FraudSimulator(c).run(), c.days(), LogisticModel.receiver(), new double[] {0.35});
    }

    // Without the risk layer the losses are the double-spends: the protocol already refuses every tag past its allowance.
    @Test
    void withoutTheRiskLayerTheLossesAreDoubleSpends() {
        Headline.Result protocol = find(world(1), "protocol", Double.NaN);
        assertTrue(protocol.lossRupees().compareTo(new BigDecimal("300000")) > 0, protocol.toString());
        assertEquals(protocol.lossRupees(), protocol.doubleSpendLossRupees());
        assertEquals(0, protocol.honestDeclined());
    }

    // The blocklist cuts losses by over 80% in both worlds and declines no honest payment.
    @Test
    void theBlocklistCutsLossesInBothWorlds() {
        for (int pieces : new int[] {1, 6}) {
            List<Headline.Result> rs = world(pieces);
            Headline.Result protocol = find(rs, "protocol", Double.NaN), blocklist = find(rs, "blocklist", Double.NaN);
            double kept = blocklist.lossRupees().doubleValue() / protocol.lossRupees().doubleValue();
            assertTrue(kept < 0.2, pieces + " pieces: " + kept + " of the loss left");
            assertEquals(0, blocklist.honestDeclined(), pieces + " pieces");
        }
    }

    // The receiver model's win depends on the simulator's tell: it stops one big double-spend, not one in pieces.
    @Test
    void theReceiverModelOnlyStopsTheEasyKind() {
        Headline.Result easy = find(world(1), "model", 0.35), hard = find(world(6), "model", 0.35);
        assertEquals(BigDecimal.ZERO, easy.lossRupees().stripTrailingZeros());
        Headline.Result hardProtocol = find(world(6), "protocol", Double.NaN);
        assertEquals(hardProtocol.lossRupees(), hard.lossRupees(), "in pieces it saves nothing");
    }
}
