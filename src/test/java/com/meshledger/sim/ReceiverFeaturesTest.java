package com.meshledger.sim;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReceiverFeaturesTest {

    private static Payment pay(long id, long minute, int basement, String from, String to, String amount,
                               String cumulative, String allowance) {
        return new Payment(id, minute, basement, from, to, new BigDecimal(amount), 1, new BigDecimal(cumulative),
                new BigDecimal(allowance), false, Kind.HONEST, from);
    }

    @Test
    void ratiosAndTheAllowance() {
        double[] x = ReceiverFeatures.of(List.of(pay(1, 0, 0, "a", "b", "50.00", "150.00", "100.00"))).get(0).x();
        assertEquals(0.5, x[0], 1e-9);
        assertEquals(1.5, x[1], 1e-9);
        assertEquals(1, x[2]);
    }

    // A double-spend is only visible where both payments met.
    @Test
    void aConflictIsSeenOnlyInTheBasementWhereBothTagsAre() {
        List<ReceiverFeatures.Row> sameBasement = ReceiverFeatures.of(List.of(
                pay(1, 0, 0, "a", "b", "80.00", "80.00", "100.00"),
                pay(2, 10, 0, "a", "c", "80.00", "80.00", "100.00")));
        assertEquals(0, sameBasement.get(0).x()[3]);
        assertEquals(1, sameBasement.get(1).x()[3]);
        List<ReceiverFeatures.Row> twoBasements = ReceiverFeatures.of(List.of(
                pay(1, 0, 0, "a", "b", "80.00", "80.00", "100.00"),
                pay(2, 10, 7, "a", "c", "80.00", "80.00", "100.00")));
        assertEquals(0, twoBasements.get(1).x()[3]);
    }

    @Test
    void onlyEarlierPaymentsCountAndOnlyWithinTheHour() {
        List<ReceiverFeatures.Row> rows = ReceiverFeatures.of(List.of(
                pay(1, 0, 0, "a", "b", "10.00", "10.00", "100.00"),
                pay(2, 30, 0, "a", "b", "10.00", "20.00", "100.00"),
                pay(3, 50, 0, "b", "a", "10.00", "10.00", "100.00"),
                pay(4, 120, 0, "a", "b", "10.00", "30.00", "100.00")));
        assertEquals(0, rows.get(0).x()[4]);                 // nothing seen before the first
        assertEquals(Math.log1p(1), rows.get(1).x()[4], 1e-9); // one payment from a in the last hour
        assertEquals(Math.log1p(1), rows.get(1).x()[5], 1e-9); // a has paid b once before
        assertEquals(Math.log1p(2), rows.get(2).x()[6], 1e-9); // b sees a paid it twice: the reverse pair
        assertEquals(0, rows.get(3).x()[4]);                 // the earlier ones are over an hour old
    }
}
