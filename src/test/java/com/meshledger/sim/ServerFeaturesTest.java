package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ServerFeaturesTest {

    private static Payment pay(long id, long minute, int basement, String from, String to, String amount,
                               String cumulative) {
        return new Payment(id, minute, basement, from, to, new BigDecimal(amount), 1, new BigDecimal(cumulative),
                new BigDecimal("100.00"), false, Kind.HONEST, from);
    }

    @Test
    void theFirstFiveMeanWhatTheReceiversDo() {
        assertArrayEquals(java.util.Arrays.copyOf(ReceiverFeatures.NAMES, 3), java.util.Arrays.copyOf(ServerFeatures.NAMES, 3));
        double[] x = ServerFeatures.of(List.of(pay(1, 0, 0, "a", "b", "50.00", "150.00"))).get(0).x();
        assertEquals(0.5, x[0], 1e-9);
        assertEquals(1.5, x[1], 1e-9);
        assertEquals(1, x[2]);
        assertEquals(ServerFeatures.NAMES.length, x.length);
    }

    // The receiver can't see a double-spend across basements (ReceiverFeaturesTest); the server can.
    @Test
    void aConflictIsSeenAcrossBasements() {
        List<ReceiverFeatures.Row> rows = ServerFeatures.of(List.of(
                pay(1, 0, 0, "a", "b", "80.00", "80.00"),
                pay(2, 0, 7, "a", "c", "80.00", "80.00")));
        assertEquals(0, rows.get(0).x()[3]);
        assertEquals(1, rows.get(1).x()[3]);
        assertEquals(Math.log1p(1), rows.get(1).x()[5], 1e-9); // a paid from another basement today
    }

    @Test
    void fanInFanOutAndTheWindows() {
        List<ReceiverFeatures.Row> rows = ServerFeatures.of(List.of(
                pay(1, 0, 0, "s1", "m", "10.00", "10.00"),
                pay(2, 5, 1, "s2", "m", "10.00", "10.00"),
                pay(3, 10, 2, "s3", "m", "10.00", "10.00"),
                pay(4, 20, 0, "s1", "x", "10.00", "20.00"),
                pay(5, 30, 0, "m", "s1", "10.00", "10.00"),
                pay(6, 2000, 0, "s4", "m", "10.00", "10.00")));
        assertEquals(Math.log1p(2), rows.get(2).x()[7], 1e-9); // m was paid by s1 and s2 before s3
        assertEquals(Math.log1p(1), rows.get(3).x()[6], 1e-9); // s1 had paid one person
        assertEquals(Math.log1p(1), rows.get(3).x()[4], 1e-9); // and once in the hour
        assertEquals(Math.log1p(1), rows.get(4).x()[8], 1e-9); // s1 paid m before: m paying s1 is the reverse
        assertEquals(0, rows.get(5).x()[7], 1e-9);             // over a day later m's window is empty
    }

    @Test
    void aRepeatOverspenderIsRemembered() {
        List<ReceiverFeatures.Row> rows = ServerFeatures.of(List.of(
                pay(1, 0, 0, "a", "b", "90.00", "190.00"),
                new Payment(2, 3000, 0, "a", "c", new BigDecimal("10.00"), 2, new BigDecimal("10.00"),
                        new BigDecimal("100.00"), false, Kind.HONEST, "a")));
        assertEquals(0, rows.get(0).x()[9]);
        assertEquals(Math.log1p(1), rows.get(1).x()[9], 1e-9); // the next day's hold, but the same sender
        assertEquals(0, rows.get(1).x()[2]);
    }
}
