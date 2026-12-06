package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class SplitTest {

    private final List<Payment> log = new FraudSimulator(FraudSimulator.Config.small(7)).run();

    private static Set<String> groups(List<Payment> side) {
        return side.stream().map(Payment::group).collect(Collectors.toSet());
    }

    // The roadmap's rule: no ring (or user) is on both sides.
    @Test
    void noGroupIsOnBothSides() {
        Split.TrainTest s = Split.byGroup(log, 0.3, 1);
        Set<String> both = new HashSet<>(groups(s.train()));
        both.retainAll(groups(s.test()));
        assertTrue(both.isEmpty(), "on both sides: " + both);
        assertEquals(log.size(), s.train().size() + s.test().size());
    }

    @Test
    void aboutTheShareAskedForAndTheSameEveryTime() {
        Split.TrainTest s = Split.byGroup(log, 0.3, 1);
        double share = (double) groups(s.test()).size() / groups(log).size();
        assertTrue(share > 0.25 && share < 0.35, "test share of groups was " + share);
        assertEquals(s, Split.byGroup(log, 0.3, 1));
    }

    @Test
    void bothSidesHaveFraudToLearnFromAndToJudge() {
        Split.TrainTest s = Split.byGroup(log, 0.3, 1);
        assertTrue(s.train().stream().anyMatch(Payment::fraud));
        assertTrue(s.test().stream().anyMatch(Payment::fraud));
        assertTrue(s.test().stream().anyMatch(p -> p.kind() == Kind.MULE), "a whole ring should be held out for test");
    }
}
