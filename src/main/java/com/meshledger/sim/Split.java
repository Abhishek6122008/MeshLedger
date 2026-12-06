package com.meshledger.sim;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Splits a labelled log into training and test sets by group, never by payment: a mule ring, or any one user's
 * payments, land wholly on one side. Split by payment, a model could memorise a ring's members from training and
 * look clever on test without learning anything that carries over to a ring it has never seen.
 */
public final class Split {
    private Split() {}

    public record TrainTest(List<Payment> train, List<Payment> test) {}

    /** About {@code testShare} of the groups go to test; which ones is fixed by {@code seed}. */
    public static TrainTest byGroup(List<Payment> log, double testShare, long seed) {
        List<Payment> train = new ArrayList<>(), test = new ArrayList<>();
        for (Payment p : log) (inTest(p.group(), testShare, seed) ? test : train).add(p);
        return new TrainTest(train, test);
    }

    // Decided from the group's name and the seed alone, so a group always lands on the same side.
    static boolean inTest(String group, double testShare, long seed) {
        return new SplittableRandom(seed ^ group.hashCode() * 0x9E3779B97F4A7C15L).nextDouble() < testShare;
    }
}
