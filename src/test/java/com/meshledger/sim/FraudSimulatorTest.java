package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FraudSimulatorTest {

    private static List<Payment> run(long seed) {
        return new FraudSimulator(FraudSimulator.Config.small(seed)).run();
    }

    // The roadmap's proof: the same seed gives the same log.
    @Test
    void theSameSeedGivesTheSameLog() {
        List<Payment> a = run(42), b = run(42);
        assertFalse(a.isEmpty());
        assertEquals(a, b);
        assertNotEquals(a, run(43));
    }

    @Test
    void paymentsAreBetweenTwoPeopleAndInTimeOrder() {
        List<Payment> log = run(1);
        long last = -1;
        for (Payment p : log) {
            assertNotEquals(p.sender(), p.receiver());
            assertTrue(p.minute() >= last);
            last = p.minute();
        }
    }

    @Test
    void honestUsersStayWithinTheirAllowance() {
        for (Payment p : run(2)) {
            if (p.kind() == Kind.HONEST) {
                assertFalse(p.fraud());
                assertTrue(p.cumulative().compareTo(p.allowance()) <= 0, p.toString());
            }
        }
    }

    @Test
    void everyKindOfFraudShowsUpAndIsLabelled() {
        List<Payment> log = run(3);
        java.util.Map<Kind, Long> fraud = new java.util.EnumMap<>(Kind.class);
        for (Payment p : log) {
            if (p.fraud()) {
                assertNotEquals(Kind.HONEST, p.kind(), "a fraud line must name its kind: " + p);
                fraud.merge(p.kind(), 1L, Long::sum);
            }
        }
        assertTrue(fraud.getOrDefault(Kind.OVERSPENDER, 0L) > 0, fraud.toString());
        assertTrue(fraud.getOrDefault(Kind.DOUBLE_SPENDER, 0L) > 0, fraud.toString());
        assertTrue(fraud.getOrDefault(Kind.MULE, 0L) > 0, fraud.toString());
    }

    @Test
    void anOverspendGoesPastTheAllowance() {
        for (Payment p : run(4)) {
            if (p.fraud() && p.kind() == Kind.OVERSPENDER) {
                assertTrue(p.cumulative().compareTo(p.allowance()) > 0, p.toString());
            }
        }
    }

    // The second payment of a pair reuses the first's range of the allowance, in a different basement.
    @Test
    void aDoubleSpendReusesTheSameRangeInAnotherBasement() {
        List<Payment> log = run(5);
        int checked = 0;
        for (Payment second : log) {
            if (!second.fraud() || second.kind() != Kind.DOUBLE_SPENDER) continue;
            Payment first = log.stream()
                    .filter(p -> p.sender().equals(second.sender()) && p.seq() == second.seq() && p.id() < second.id()
                            && !p.fraud() && p.cumulative().equals(second.cumulative()) && p.amount().equals(second.amount()))
                    .reduce((x, y) -> y).orElseThrow(() -> new AssertionError("no first payment for " + second));
            assertNotEquals(first.basement(), second.basement());
            checked++;
        }
        assertTrue(checked > 0);
    }

    @Test
    void aRingPassesMoneyRoundACircleOfItsOwnMembers() {
        List<Payment> log = run(6);
        java.util.Map<String, java.util.Set<String>> senders = new java.util.HashMap<>(), receivers = new java.util.HashMap<>();
        for (Payment p : log) {
            if (p.kind() != Kind.MULE) continue;
            assertTrue(p.fraud());
            assertTrue(p.group().startsWith("ring-"));
            senders.computeIfAbsent(p.group(), g -> new java.util.HashSet<>()).add(p.sender());
            receivers.computeIfAbsent(p.group(), g -> new java.util.HashSet<>()).add(p.receiver());
        }
        assertFalse(senders.isEmpty());
        senders.forEach((ring, s) -> assertEquals(s, receivers.get(ring), ring + " should pay only its own members"));
    }

    // Day 27's harder world: each half of a double-spend as six honest-sized payments, the same 80% in total.
    @Test
    void aDoubleSpendCanComeInPieces() {
        FraudSimulator.Config one = FraudSimulator.Config.small(5), six = one.withDoubleSpendPieces(6);
        java.util.List<Payment> big = new FraudSimulator(one).run(), small = new FraudSimulator(six).run();
        java.util.function.Function<java.util.List<Payment>, java.util.List<Payment>> halves = log -> log.stream()
                .filter(p -> p.kind() == Kind.DOUBLE_SPENDER && p.fraud()).toList();
        assertTrue(halves.apply(small).size() > 4 * halves.apply(big).size(), "about six payments where there was one");
        for (Payment p : halves.apply(small)) {
            assertTrue(p.amount().compareTo(p.allowance().multiply(new java.math.BigDecimal("0.14"))) < 0, p.toString());
        }
        assertEquals(1, one.doubleSpendPieces());
    }
}
