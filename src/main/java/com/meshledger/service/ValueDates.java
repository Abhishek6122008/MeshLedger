package com.meshledger.service;

import com.meshledger.model.Hold;
import com.meshledger.model.PaymentInstruction;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;

/**
 * Every offline payment is backdated by design: it happened when it was signed
 * (its value date) and is booked when a bridge uploads it, maybe hours later.
 * Fineract lesson 9: how far back is allowed is decided in one place, here.
 *
 *   - Any payment signed more than 5 minutes in the future is refused.
 *   - A demo payment (unsigned by a device) must be younger than
 *     upi.mesh.packet-max-age-seconds, as before.
 *   - A device-signed payment must have been signed while its hold was valid.
 *     How long ago that was doesn't matter: the hold is the promise.
 */
@Component
public class ValueDates {

    static final long FUTURE_TOLERANCE_MILLIS = 5 * 60_000;

    @Autowired private Clock clock;

    @Value("${upi.mesh.packet-max-age-seconds:86400}")
    private long maxAgeSeconds;

    /** The reason the payment's value date isn't allowed, or null if it is. Checked before the hold is known. */
    public Reason check(PaymentInstruction p) {
        long now = Instant.now(clock).toEpochMilli();
        if (p.getSignedAt() == null) return Reason.STALE_PACKET;
        if (p.getSignedAt() > now + FUTURE_TOLERANCE_MILLIS) return Reason.FUTURE_DATED;
        if (!p.deviceSigned() && now - p.getSignedAt() > maxAgeSeconds * 1000) return Reason.STALE_PACKET;
        return null;
    }

    /** For a device-signed payment: was it signed while the hold it names was valid? */
    public boolean withinHold(PaymentInstruction p, Hold hold) {
        // In milliseconds, the precision a phone signs with and the snapshot carries: a hold placed at .229710 and a
        // payment signed at .229 in the same millisecond is inside it.
        long signed = p.getSignedAt();
        return signed >= hold.getPlacedAt().toEpochMilli() && signed <= hold.getValidUntil().toEpochMilli();
    }
}
