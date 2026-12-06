package com.meshledger.crypto;

import com.meshledger.model.PaymentInstruction;

import java.math.BigDecimal;
import java.security.PublicKey;

/**
 * What a receiver's phone checks, offline, before handing over the goods. It
 * needs only the server's public key (fetched once, while online), the sender's
 * signed snapshot, and the payment. No network, no Spring: a phone could run it.
 *
 * It answers whether the payment is backed by real, reserved money, as far as
 * one receiver can tell. It can't see payments the sender made to other people
 * against the same hold, so a sender can still spend one allowance in two
 * basements; only the server sees that (Day 20's spend tags narrow it).
 */
public final class OfflineVerifier {

    public enum Verdict {
        /** Backed: the server reserved at least this much for this device, and it signed this payment. */
        ACCEPT,
        /** The snapshot wasn't signed by the server, or was changed. */
        BAD_SNAPSHOT,
        /** The payment wasn't signed by the device the snapshot names, or was changed after signing. */
        BAD_SIGNATURE,
        /** The payment is from another account, or against another hold, than the snapshot. */
        WRONG_HOLD,
        /** The hold had run out when the payment was signed, or has by now. */
        EXPIRED,
        /** With what this receiver already took against the hold, the payment exceeds the allowance. */
        OVER_ALLOWANCE
    }

    private final PublicKey serverKey;

    public OfflineVerifier(PublicKey serverKey) {
        this.serverKey = serverKey;
    }

    /**
     * @param alreadyAccepted what this receiver already accepted from the same hold (the phone keeps the tally)
     * @param nowMillis       the receiver's own clock
     */
    public Verdict check(Allowance snapshot, String snapshotSignature, PaymentInstruction payment,
                         BigDecimal alreadyAccepted, long nowMillis) {
        if (!snapshot.verify(serverKey, snapshotSignature)) return Verdict.BAD_SNAPSHOT;
        if (!snapshot.accountVpa().equals(payment.getSenderVpa()) || !snapshot.deviceId().equals(payment.getDeviceId())
                || payment.getHoldSeq() == null || snapshot.seq() != payment.getHoldSeq()) {
            return Verdict.WRONG_HOLD;
        }
        if (payment.getDeviceSignature() == null || !DeviceKeys.verify(DeviceKeys.decode(snapshot.devicePublicKey()),
                payment.signedText(), payment.getDeviceSignature())) {
            return Verdict.BAD_SIGNATURE;
        }
        if (payment.getSignedAt() > snapshot.validUntilMillis() || nowMillis > snapshot.validUntilMillis()) {
            return Verdict.EXPIRED;
        }
        if (alreadyAccepted.add(payment.getAmount()).compareTo(snapshot.allowance()) > 0) return Verdict.OVER_ALLOWANCE;
        return Verdict.ACCEPT;
    }
}
