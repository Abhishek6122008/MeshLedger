package com.meshledger.crypto;

import com.meshledger.crypto.OfflineVerifier.Verdict;
import com.meshledger.model.PaymentInstruction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.security.KeyPairGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The receiver's offline check, with no server: a server key pair stands in for the bank's. */
class OfflineVerifierTest {

    private static final long NOW = 1_765_000_000_000L;
    private final KeyPair bank = rsa(), phone = DeviceKeys.generate();
    private final Allowance snapshot = new Allowance("alice-phone", "alice@demo", DeviceKeys.encode(phone.getPublic()),
            new BigDecimal("100.00"), 7, NOW + 3_600_000);
    private final String snapshotSig = snapshot.sign(bank.getPrivate());
    private final OfflineVerifier verifier = new OfflineVerifier(bank.getPublic());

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
        PaymentInstruction p = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal(amount), "pin", "n-" + amount, NOW);
        p.setDeviceId("alice-phone");
        p.setHoldSeq(7L);
        p.setDeviceSignature(DeviceKeys.sign(phone.getPrivate(), p.signedText()));
        return p;
    }

    private Verdict check(PaymentInstruction p, String alreadyAccepted) {
        return verifier.check(snapshot, snapshotSig, p, new BigDecimal(alreadyAccepted), NOW + 60_000);
    }

    @Test
    void aBackedPaymentIsAccepted() {
        assertEquals(Verdict.ACCEPT, check(pay("40.00"), "0"));
        assertEquals(Verdict.ACCEPT, check(pay("40.00"), "60.00")); // exactly the allowance
    }

    @Test
    void theReceiverKeepsATallyAgainstTheAllowance() {
        assertEquals(Verdict.OVER_ALLOWANCE, check(pay("40.00"), "60.01"));
    }

    @Test
    void aSnapshotTheBankDidntSignIsRefused() {
        Allowance raised = new Allowance("alice-phone", "alice@demo", snapshot.devicePublicKey(), new BigDecimal("1000.00"),
                7, snapshot.validUntilMillis());
        assertEquals(Verdict.BAD_SNAPSHOT, verifier.check(raised, snapshotSig, pay("500.00"), BigDecimal.ZERO, NOW));
        String selfSigned = snapshot.sign(rsa().getPrivate());
        assertEquals(Verdict.BAD_SNAPSHOT, verifier.check(snapshot, selfSigned, pay("10.00"), BigDecimal.ZERO, NOW));
    }

    @Test
    void anAlteredOrForgedPaymentIsRefused() {
        PaymentInstruction altered = pay("10.00");
        altered.setAmount(new BigDecimal("10.01"));
        assertEquals(Verdict.BAD_SIGNATURE, check(altered, "0"));
        PaymentInstruction forged = pay("10.00");
        forged.setDeviceSignature(DeviceKeys.sign(DeviceKeys.generate().getPrivate(), forged.signedText()));
        assertEquals(Verdict.BAD_SIGNATURE, check(forged, "0"));
    }

    @Test
    void aPaymentAgainstAnotherHoldOrAccountIsRefused() {
        PaymentInstruction otherHold = pay("10.00");
        otherHold.setHoldSeq(6L);
        otherHold.setDeviceSignature(DeviceKeys.sign(phone.getPrivate(), otherHold.signedText()));
        assertEquals(Verdict.WRONG_HOLD, check(otherHold, "0"));
        PaymentInstruction otherAccount = pay("10.00");
        otherAccount.setSenderVpa("carol@demo");
        assertEquals(Verdict.WRONG_HOLD, check(otherAccount, "0"));
    }

    @Test
    void anExpiredHoldIsRefused() {
        assertEquals(Verdict.EXPIRED,
                verifier.check(snapshot, snapshotSig, pay("10.00"), BigDecimal.ZERO, snapshot.validUntilMillis() + 1));
    }
}
