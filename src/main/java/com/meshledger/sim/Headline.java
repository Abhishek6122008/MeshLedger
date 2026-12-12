package com.meshledger.sim;

import com.meshledger.blocklist.GratisBloom;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Day 27's headline: what the risk layer saves, and what it costs honest people. Each offline payment is decided by the
 * receiver, who either hands the goods over (accept) or doesn't (refuse, or wait for a check: both are a decline). A
 * payment the receiver accepted but the server can't settle, because the sender's real running total for that hold
 * passed the allowance, is a loss: the receiver gave goods for money that never arrives. Losses are counted in rupees.
 * The cost is the share of honest users' payments declined (kind HONEST: not the fraudsters' own ordinary payments,
 * which declining costs nobody honest).
 *
 * The defences, each on top of the last line's protocol check:
 * <ul>
 *   <li>{@code protocol}: refuse a spend tag whose running total passes the allowance (all v2 does without risk);</li>
 *   <li>{@code rules}: the Day 20 rules, confirm or refuse;</li>
 *   <li>{@code model@t}: the Day 23 receiver model, decline at a score of t or more;</li>
 *   <li>{@code blocklist}: the Day 26 blocklist, every sender the server couldn't settle on an earlier day, in a 1%
 *       Bloom filter downloaded at each day's sync;</li>
 *   <li>{@code model@t+blocklist}: both.</li>
 * </ul>
 */
public final class Headline {
    private Headline() {}

    public record Result(String defence, double threshold, long honest, long honestDeclined, BigDecimal lossRupees,
                         long lossPayments, BigDecimal doubleSpendLossRupees, long fraudDeclined, long fraud) {
        public double honestDeclinedShare() {
            return honest == 0 ? 0 : (double) honestDeclined / honest;
        }
    }

    /** For each payment: would the server fail to settle it? Its sender's real total for the hold, in log order. */
    static boolean[] unsettleable(List<Payment> log) {
        Map<String, BigDecimal> spent = new HashMap<>();
        boolean[] out = new boolean[log.size()];
        for (int i = 0; i < log.size(); i++) {
            Payment p = log.get(i);
            BigDecimal total = spent.merge(p.sender() + "|" + p.seq(), p.amount(), BigDecimal::add);
            if (total.compareTo(p.allowance()) > 0) {
                out[i] = true;
                spent.merge(p.sender() + "|" + p.seq(), p.amount().negate(), BigDecimal::add); // refused: not spent
            }
        }
        return out;
    }

    /** Each day's blocklist: the senders the server couldn't settle on any earlier day, as a 1% filter. */
    static List<Predicate<String>> blocklists(List<Payment> log, boolean[] unsettleable, int days) {
        List<Predicate<String>> lists = new ArrayList<>();
        Set<String> caught = new HashSet<>();
        int i = 0;
        for (int day = 0; day < days; day++) {
            GratisBloom f = new GratisBloom(0.01, Math.max(1_000, 2L * caught.size()));
            for (String s : caught) f.add(s);
            lists.add(f::mightContain);
            for (; i < log.size() && log.get(i).minute() < (day + 1) * 24L * 60; i++) {
                if (unsettleable[i]) caught.add(log.get(i).sender());
            }
        }
        return lists;
    }

    public static List<Result> run(List<Payment> log, int days, LogisticModel model, double[] thresholds) {
        List<ReceiverFeatures.Row> rows = ReceiverFeatures.of(log);
        boolean[] lost = unsettleable(log);
        List<Predicate<String>> blocked = blocklists(log, lost, days);
        double[] score = new double[rows.size()];
        for (int i = 0; i < rows.size(); i++) score[i] = model.score(rows.get(i).x());

        List<Result> out = new ArrayList<>();
        out.add(tally("protocol", Double.NaN, rows, lost, i -> false));
        out.add(tally("rules", Double.NaN, rows, lost, i -> Evaluation.rules(rows.get(i).x()) >= 0.5));
        out.add(tally("blocklist", Double.NaN, rows, lost, i -> onList(blocked, rows.get(i).payment())));
        for (double t : thresholds) {
            out.add(tally("model", t, rows, lost, i -> score[i] >= t));
            out.add(tally("model+blocklist", t, rows, lost, i -> score[i] >= t || onList(blocked, rows.get(i).payment())));
        }
        return out;
    }

    private static boolean onList(List<Predicate<String>> blocked, Payment p) {
        return blocked.get((int) (p.minute() / (24 * 60))).test(p.sender());
    }

    private static Result tally(String defence, double t, List<ReceiverFeatures.Row> rows, boolean[] lost,
                                java.util.function.IntPredicate declines) {
        long honest = 0, honestDeclined = 0, lossPayments = 0, fraud = 0, fraudDeclined = 0;
        BigDecimal loss = BigDecimal.ZERO, doubleSpendLoss = BigDecimal.ZERO;
        for (int i = 0; i < rows.size(); i++) {
            Payment p = rows.get(i).payment();
            // The protocol check is always there: a tag whose own running total passes the allowance is refused.
            boolean declined = rows.get(i).x()[2] == 1 || declines.test(i);
            if (p.fraud()) {
                fraud++;
                if (declined) fraudDeclined++;
            } else if (p.kind() == Kind.HONEST) {
                honest++;
                if (declined) honestDeclined++;
            }
            if (!declined && lost[i]) {
                lossPayments++;
                loss = loss.add(p.amount());
                if (p.kind() == Kind.DOUBLE_SPENDER) doubleSpendLoss = doubleSpendLoss.add(p.amount());
            }
        }
        return new Result(defence, t, honest, honestDeclined, loss, lossPayments, doubleSpendLoss, fraudDeclined, fraud);
    }
}
