package com.meshledger.service;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.OfflineVerifier;
import com.meshledger.crypto.SpendTag;
import com.meshledger.model.PaymentInstruction;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The receiver's decision, offline, by fixed rules: the baseline the Day 23 model has to beat. It combines the
 * cryptographic check (OfflineVerifier), what this phone has seen in the mesh (its SpendTagBook), and a few limits.
 * The rules, in order, first match wins:
 *
 *   1. The payment doesn't verify against its snapshot ............................. REFUSE
 *   2. No spend tag, or one that isn't valid or doesn't match the payment ........... REFUSE
 *   3. The tag's running total goes past the snapshot's allowance ................... REFUSE
 *   4. This phone has seen the sender spend one allowance twice ..................... REFUSE
 *   5. More than maxPayment in one go ............................................... CONFIRM
 *   6. More than maxRecentTags tags from the sender seen in the last window ......... CONFIRM
 *   7. Otherwise ....................................................................... ACCEPT
 *
 * CONFIRM means "don't hand over the goods yet": wait until someone can check online.
 */
public final class OfflinePolicy {

    public enum Decision { ACCEPT, CONFIRM, REFUSE }

    public record Limits(BigDecimal maxPayment, int maxRecentTags, Duration window) {
        public static final Limits DEFAULT = new Limits(new BigDecimal("2000.00"), 5, Duration.ofMinutes(10));
    }

    public record Verdict(Decision decision, String rule) {}

    private final OfflineVerifier verifier;
    private final Limits limits;
    private final List<long[]> recent = new ArrayList<>(); // {pseudonym hash, seen at}, for rule 6

    public OfflinePolicy(OfflineVerifier verifier, Limits limits) {
        this.verifier = verifier;
        this.limits = limits;
    }

    public synchronized Verdict decide(Allowance snapshot, String snapshotSignature, PaymentInstruction payment,
                                       SpendTag tag, SpendTagBook seen, BigDecimal alreadyAccepted, long nowMillis) {
        OfflineVerifier.Verdict v = verifier.check(snapshot, snapshotSignature, payment, alreadyAccepted, nowMillis);
        if (v != OfflineVerifier.Verdict.ACCEPT) return new Verdict(Decision.REFUSE, "1: " + v);
        if (tag == null || !tag.valid() || !tag.devicePublicKey().equals(snapshot.devicePublicKey())
                || tag.seq() != snapshot.seq() || tag.amount().compareTo(payment.getAmount()) != 0) {
            return new Verdict(Decision.REFUSE, "2: missing or mismatched spend tag");
        }
        if (tag.cumulative().compareTo(snapshot.allowance()) > 0) {
            return new Verdict(Decision.REFUSE, "3: running total past the allowance");
        }
        seen.see(tag);
        if (seen.flagged(tag.pseudonym())) return new Verdict(Decision.REFUSE, "4: double-spend seen in the mesh");
        if (payment.getAmount().compareTo(limits.maxPayment()) > 0) {
            return new Verdict(Decision.CONFIRM, "5: over " + limits.maxPayment() + " in one payment");
        }
        long who = tag.pseudonym().hashCode();
        recent.removeIf(r -> r[1] < nowMillis - limits.window().toMillis());
        recent.add(new long[] {who, nowMillis});
        long count = recent.stream().filter(r -> r[0] == who).count();
        if (count > limits.maxRecentTags()) {
            return new Verdict(Decision.CONFIRM, "6: " + count + " payments from one sender in " + limits.window());
        }
        return new Verdict(Decision.ACCEPT, "7");
    }
}
