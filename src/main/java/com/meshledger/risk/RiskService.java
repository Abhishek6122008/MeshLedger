package com.meshledger.risk;

import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.model.Transaction;
import com.meshledger.sim.LogisticModel;
import com.meshledger.sim.ServerFeatures;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The server's risk check (Day 24): after a payment is settled or rejected, describe it with the Day 24 features, score
 * it with the server model, and open a case if the score reaches {@code upi.mesh.risk.case-at}. It runs after the money
 * has moved, so it never changes a payment's answer; the case is for a person to look at.
 *
 * Only payments a device signed against a hold are scored: the model learned on offline payments, whose features are
 * shares of the hold. Every payment, online ones too, still goes into the counters.
 *
 * What the live features can and can't know, against the simulator's: the place is the bridge that delivered the
 * payment, since the server never learns which basement it was signed in. The server has no spend tags, so
 * {@code conflictAnywhere} is 0; a double-spend shows instead as its second half going past the hold, which is what
 * {@code overAllowance} carries, from the hold's real running total rather than a tag's claim.
 */
@Service
public class RiskService {

    private static final Logger log = LoggerFactory.getLogger(RiskService.class);
    static final String MODEL = "server-v1";

    private final LogisticModel model = LogisticModel.server();
    private final RiskCounters counters;
    private final RiskCaseRepository cases;
    private final HoldRepository holds;
    private final Clock clock;
    private final double caseAt;

    private final AtomicLong observed = new AtomicLong(), scored = new AtomicLong(), opened = new AtomicLong(),
            nanos = new AtomicLong();

    public RiskService(RiskCounters counters, RiskCaseRepository cases, HoldRepository holds, Clock clock,
                       @Value("${upi.mesh.risk.case-at:0.5}") double caseAt) {
        this.counters = counters;
        this.cases = cases;
        this.holds = holds;
        this.clock = clock;
        this.caseAt = caseAt;
    }

    /** Looks at one ledger row; the case it opened, if any. */
    public Optional<RiskCase> observe(PaymentInstruction payment, Transaction tx) {
        long t0 = System.nanoTime();
        try {
            Hold hold = payment.deviceSigned() && payment.getHoldSeq() != null
                    ? holds.findByDeviceIdAndSeq(payment.getDeviceId(), payment.getHoldSeq()).orElse(null) : null;
            BigDecimal amount = tx.getAmount();
            // The hold's running total with this payment in it: already counted if it settled, not if it was refused.
            BigDecimal total = hold == null ? BigDecimal.ZERO
                    : tx.getStatus() == Transaction.Status.SETTLED ? hold.getUsed() : hold.getUsed().add(amount);
            boolean over = hold != null && total.compareTo(hold.getAmount()) > 0;
            RiskCounters.Seen seen = counters.see(new RiskCounters.Event(tx.getSenderVpa(), tx.getReceiverVpa(),
                    tx.getBridgeNodeId(), tx.getSignedAt().toEpochMilli(), over));
            if (hold == null) return Optional.empty();

            double[] x = features(amount, total, hold.getAmount(), over, seen);
            double score = model.score(x);
            scored.incrementAndGet();
            if (score < caseAt) return Optional.empty();
            RiskCase c = cases.save(new RiskCase(tx.getId(), tx.getSenderVpa(), tx.getReceiverVpa(), score,
                    String.join(",", model.reasons(x, 3)), MODEL, Instant.now(clock)));
            opened.incrementAndGet();
            log.info("RISK case {} for transaction {} ({} to {}): score {} because {}", c.getId(), tx.getId(),
                    tx.getSenderVpa(), tx.getReceiverVpa(), String.format("%.3f", score), c.getReasons());
            return Optional.of(c);
        } finally {
            nanos.addAndGet(System.nanoTime() - t0);
            observed.incrementAndGet();
        }
    }

    /** In ServerFeatures' order. */
    static double[] features(BigDecimal amount, BigDecimal total, BigDecimal allowance, boolean over,
                             RiskCounters.Seen seen) {
        double[] x = {
                ratio(amount, allowance),
                ratio(total, allowance),
                over ? 1 : 0,
                0, // conflictAnywhere: the server has no spend tags (see the class comment)
                Math.log1p(seen.senderLastHour()),
                Math.log1p(seen.senderOtherPlaces()),
                Math.log1p(seen.senderPayees()),
                Math.log1p(seen.receiverPayers()),
                Math.log1p(seen.reversePairs()),
                Math.log1p(seen.senderFlags()),
        };
        assert x.length == ServerFeatures.NAMES.length;
        return x;
    }

    private static double ratio(BigDecimal a, BigDecimal b) {
        return b.signum() == 0 ? 0 : a.divide(b, MathContext.DECIMAL64).doubleValue();
    }

    /** Payments scored, cases opened, and the average time observe() took per ledger row, in microseconds. */
    public record Stats(long observed, long scored, long cases, double averageMicros) {}

    public Stats stats() {
        long n = observed.get();
        return new Stats(n, scored.get(), opened.get(), n == 0 ? 0 : nanos.get() / 1e3 / n);
    }
}
