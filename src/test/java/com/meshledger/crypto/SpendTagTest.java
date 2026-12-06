package com.meshledger.crypto;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPair;

import static org.junit.jupiter.api.Assertions.*;

class SpendTagTest {

    private final KeyPair alice = DeviceKeys.generate();

    private SpendTag tag(String amount, String cumulative, String packet) {
        return SpendTag.sign(alice, 7, new BigDecimal(amount), new BigDecimal(cumulative), packet);
    }

    @Test
    void anHonestSendersTagsAreBackToBack() {
        SpendTag first = tag("30.00", "30.00", "p1"), second = tag("50.00", "80.00", "p2");
        assertTrue(first.valid() && second.valid());
        assertFalse(first.conflictsWith(second));
        assertFalse(second.conflictsWith(first));
    }

    // Alice has 100 held. She pays Bob 80 and Carol 80, tagging both as her first spend: 0-80 twice.
    @Test
    void spendingTheSameMoneyTwiceOverlaps() {
        SpendTag toBob = tag("80.00", "80.00", "p-bob"), toCarol = tag("80.00", "80.00", "p-carol");
        assertTrue(toBob.conflictsWith(toCarol));
        SpendTag partial = tag("30.00", "100.00", "p-dave"); // 70-100 overlaps 0-80
        assertTrue(toBob.conflictsWith(partial));
    }

    @Test
    void theSamePacketSeenTwiceIsNotAConflict() {
        assertFalse(tag("80.00", "80.00", "p1").conflictsWith(tag("80.00", "80.00", "p1")));
    }

    @Test
    void anotherHoldOrAnotherSenderIsNotAConflict() {
        SpendTag mine = tag("80.00", "80.00", "p1");
        SpendTag nextHold = SpendTag.sign(alice, 8, new BigDecimal("80.00"), new BigDecimal("80.00"), "p2");
        SpendTag someoneElse = SpendTag.sign(DeviceKeys.generate(), 7, new BigDecimal("80.00"), new BigDecimal("80.00"), "p3");
        assertFalse(mine.conflictsWith(nextHold));
        assertFalse(mine.conflictsWith(someoneElse));
    }

    // A stranger can't frame Alice: a tag with her key but not her signature isn't valid.
    @Test
    void aTagTheDeviceDidntSignIsInvalid() {
        SpendTag real = tag("80.00", "80.00", "p1");
        SpendTag forged = new SpendTag(real.devicePublicKey(), 7, real.amount(), real.cumulative(), "p-forged",
                real.signature());
        assertFalse(forged.valid());
        SpendTag nonsense = SpendTag.sign(alice, 7, new BigDecimal("80.00"), new BigDecimal("10.00"), "p2");
        assertFalse(nonsense.valid(), "a running total below the payment is nonsense");
    }

    @Test
    void thePseudonymHidesTheAccountButIsStable() {
        String p = tag("1.00", "1.00", "a").pseudonym();
        assertEquals(16, p.length());
        assertEquals(p, tag("2.00", "3.00", "b").pseudonym());
    }
}
