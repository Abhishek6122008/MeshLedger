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
}
