package com.meshledger.crypto;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;

/**
 * The server's signed promise to one device: "account A has reserved
 * {@code allowance} for device D, hold number {@code seq}, until
 * {@code validUntil}". It carries the device's public key, so a receiver
 * holding only the server's public key can check, offline, both this snapshot
 * and a payment the device signed against it.
 *
 * Signed with SHA256withRSA by the server key every replica shares, over a
 * fixed text form, so any party can rebuild exactly the signed bytes.
 */
public record Allowance(String deviceId, String accountVpa, String devicePublicKey, BigDecimal allowance, long seq,
                        long validUntilMillis) {

    public String canonical() {
        return String.join("|", "meshledger-allowance-v1", deviceId, accountVpa, devicePublicKey,
                allowance.setScale(2).toPlainString(), Long.toString(seq), Long.toString(validUntilMillis));
    }

    public String sign(PrivateKey serverKey) {
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initSign(serverKey);
            s.update(canonical().getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(s.sign());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** True only if the server signed exactly this snapshot; never throws. */
    public boolean verify(PublicKey serverKey, String signatureBase64) {
        try {
            Signature s = Signature.getInstance("SHA256withRSA");
            s.initVerify(serverKey);
            s.update(canonical().getBytes(StandardCharsets.UTF_8));
            return s.verify(Base64.getDecoder().decode(signatureBase64));
        } catch (Exception e) {
            return false;
        }
    }

    /** What a device signs to ask for an allowance, so only the phone holding the key can place holds for it. */
    public static String syncRequest(String deviceId, BigDecimal allowance, long requestedAtMillis) {
        return String.join("|", "meshledger-sync-v1", deviceId, allowance.setScale(2).toPlainString(),
                Long.toString(requestedAtMillis));
    }
}
