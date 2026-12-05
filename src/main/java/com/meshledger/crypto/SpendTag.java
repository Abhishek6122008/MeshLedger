package com.meshledger.crypto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * A clear-text label gossiped next to every sealed payment, so phones that can't open the seal can still see how much
 * one sender has spent from one allowance. It covers the range (cumulative − amount, cumulative] of the hold: an honest
 * device's tags for one hold are back to back and never overlap. Two tags whose ranges overlap mean the same money was
 * spent twice.
 *
 * The sender is a pseudonym, the first 16 hex digits of SHA-256 of the device's public key: phones can tell its tags
 * apart without learning the account. The device signs the tag, and the key travels with it, so anyone can check the
 * tag is the device's own and a stranger can't frame a sender with made-up conflicting tags.
 */
public record SpendTag(String devicePublicKey, long seq, BigDecimal amount, BigDecimal cumulative, String packetId,
                       String signature) {

    public static String pseudonymOf(String devicePublicKey) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(devicePublicKey.getBytes(StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(h, 0, 8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public String pseudonym() {
        return pseudonymOf(devicePublicKey);
    }

    /** The text the device signs: everything but the signature. */
    public String signedText() {
        return String.join("|", "meshledger-spend-tag-v1", devicePublicKey, Long.toString(seq),
                amount.setScale(2).toPlainString(), cumulative.setScale(2).toPlainString(), packetId);
    }

    /** A device tags a payment it is sending: amount, and its running total for the hold after it. */
    public static SpendTag sign(KeyPair device, long seq, BigDecimal amount, BigDecimal cumulative, String packetId) {
        SpendTag unsigned = new SpendTag(DeviceKeys.encode(device.getPublic()), seq, amount, cumulative, packetId, null);
        return new SpendTag(unsigned.devicePublicKey, seq, amount, cumulative, packetId,
                DeviceKeys.sign(device.getPrivate(), unsigned.signedText()));
    }

    /** The device whose key it carries signed it, and its numbers make sense. */
    public boolean valid() {
        return signature != null && amount.signum() > 0 && cumulative.compareTo(amount) >= 0
                && DeviceKeys.verify(DeviceKeys.decode(devicePublicKey), signedText(), signature);
    }

    /**
     * Two tags of the same sender and hold, for different packets, whose ranges of the allowance overlap: the same
     * money spent twice.
     */
    public boolean conflictsWith(SpendTag other) {
        if (!pseudonym().equals(other.pseudonym()) || seq != other.seq || packetId.equals(other.packetId)) return false;
        BigDecimal from = cumulative.subtract(amount), otherFrom = other.cumulative.subtract(other.amount);
        return from.compareTo(other.cumulative) < 0 && otherFrom.compareTo(cumulative) < 0;
    }
}
