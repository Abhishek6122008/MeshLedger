package com.meshledger.service;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.OfflineVerifier;
import com.meshledger.crypto.SpendTag;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.service.OfflinePolicy.Decision;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rule-based baseline, one rule at a time. */
class OfflinePolicyTest {

    private static final long NOW = 1_765_000_000_000L;
    private final KeyPair bank = rsa(), phone = DeviceKeys.generate();
    private final Allowance snapshot = new Allowance("alice-phone", "alice@demo", DeviceKeys.encode(phone.getPublic()),
            new BigDecimal("5000.00"), 3, NOW + 3_600_000);
    private final String snapshotSig = snapshot.sign(bank.getPrivate());
    private final OfflinePolicy policy = new OfflinePolicy(new OfflineVerifier(bank.getPublic()), OfflinePolicy.Limits.DEFAULT);
    private final SpendTagBook book = new SpendTagBook();

    private static KeyPair rsa() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
            g.initialize(2048);
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private PaymentInstruction pay(String amount) {
        PaymentInstruction p = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal(amount), "pin",
                UUID.randomUUID().toString(), NOW);
        p.setDeviceId("alice-phone");
        p.setHoldSeq(3L);
        p.setDeviceSignature(DeviceKeys.sign(phone.getPrivate(), p.signedText()));
        return p;
    }

    private SpendTag tag(String amount, String cumulative) {
        return SpendTag.sign(phone, 3, new BigDecimal(amount), new BigDecimal(cumulative), UUID.randomUUID().toString());
    }

    private OfflinePolicy.Verdict decide(PaymentInstruction p, SpendTag t) {
        return policy.decide(snapshot, snapshotSig, p, t, book, BigDecimal.ZERO, NOW + 1000);
    }

    @Test
    void anOrdinaryPaymentIsAccepted() {
        assertEquals(Decision.ACCEPT, decide(pay("100.00"), tag("100.00", "100.00")).decision());
    }

    @Test
    void rule1APaymentThatDoesntVerifyIsRefused() {
        PaymentInstruction p = pay("100.00");
        p.setAmount(new BigDecimal("101.00"));
        var v = decide(p, tag("101.00", "101.00"));
        assertEquals(Decision.REFUSE, v.decision());
        assertTrue(v.rule().startsWith("1:"), v.rule());
    }

    @Test
    void rule2NoTagOrAMismatchedOneIsRefused() {
        assertEquals("2: missing or mismatched spend tag", decide(pay("100.00"), null).rule());
        assertEquals(Decision.REFUSE, decide(pay("100.00"), tag("90.00", "90.00")).decision());
    }

    @Test
    void rule3ARunningTotalPastTheAllowanceIsRefused() {
        assertEquals("3: running total past the allowance", decide(pay("100.00"), tag("100.00", "5000.01")).rule());
    }

    @Test
    void rule4ASenderSeenDoubleSpendingIsRefused() {
        book.see(tag("80.00", "80.00"));
        var v = decide(pay("80.00"), tag("80.00", "80.00")); // the same 0-80 again
        assertEquals(Decision.REFUSE, v.decision());
        assertEquals("4: double-spend seen in the mesh", v.rule());
    }

    // Day 26: a sender on the blocklist downloaded at sync is confirmed first; the filter can be wrong about an honest
    // sender, so it never refuses.
    @Test
    void rule5ASenderOnTheBlocklistWaitsForConfirmation() {
        com.meshledger.blocklist.GratisBloom blocklist = new com.meshledger.blocklist.GratisBloom(0.01, 1000);
        blocklist.add("alice@demo");
        OfflinePolicy cautious = new OfflinePolicy(new OfflineVerifier(bank.getPublic()), OfflinePolicy.Limits.DEFAULT,
                blocklist::mightContain);
        OfflinePolicy.Verdict v = cautious.decide(snapshot, snapshotSig, pay("100.00"), tag("100.00", "100.00"), book,
                BigDecimal.ZERO, NOW + 1000);
        assertEquals(Decision.CONFIRM, v.decision());
        assertEquals("5: sender on the blocklist", v.rule());
        assertEquals(Decision.ACCEPT, decide(pay("100.00"), tag("100.00", "200.00")).decision(), "without the list");
    }

    @Test
    void rule6ABigPaymentWaitsForConfirmation() {
        assertEquals(Decision.CONFIRM, decide(pay("2000.01"), tag("2000.01", "2000.01")).decision());
    }

    @Test
    void rule7ABurstFromOneSenderWaitsForConfirmation() {
        BigDecimal total = BigDecimal.ZERO;
        Decision last = null;
        for (int i = 0; i < 6; i++) {
            total = total.add(new BigDecimal("10.00"));
            last = decide(pay("10.00"), tag("10.00", total.toPlainString())).decision();
            if (i < 5) assertEquals(Decision.ACCEPT, last, "payment " + (i + 1));
        }
        assertEquals(Decision.CONFIRM, last);
    }
}
