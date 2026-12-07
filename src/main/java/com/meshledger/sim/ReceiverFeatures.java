package com.meshledger.sim;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a receiver's phone can know about a payment offline, as numbers a model can learn from (Day 23). Each payment
 * is described using only what was visible in its basement before it: the payment and its spend tag, and the
 * earlier payments gossiped there. Nothing from other basements, and no labels.
 *
 * <ul>
 *   <li>{@code amountRatio}: amount / allowance</li>
 *   <li>{@code cumulativeRatio}: the spend tag's running total / allowance</li>
 *   <li>{@code overAllowance}: 1 if that running total passes the allowance</li>
 *   <li>{@code conflictSeen}: 1 if an earlier tag from the sender for the same hold, seen in this basement, overlaps
 *       this one (the same money spent twice, where both payments met)</li>
 *   <li>{@code senderRecent}: log(1 + payments from the sender seen here in the last hour)</li>
 *   <li>{@code pairBefore}: log(1 + earlier payments from this sender to this receiver seen here)</li>
 *   <li>{@code pairReverse}: log(1 + earlier payments the other way, receiver to sender, seen here)</li>
 * </ul>
 */
public final class ReceiverFeatures {
    private ReceiverFeatures() {}

    public static final String[] NAMES = {"amountRatio", "cumulativeRatio", "overAllowance", "conflictSeen",
            "senderRecent", "pairBefore", "pairReverse"};

    public record Row(Payment payment, double[] x) {}

    public static List<Row> of(List<Payment> log) {
        // What each basement has seen so far: tags by sender and hold, recent payments by sender, payments by pair.
        Map<String, List<Payment>> tags = new HashMap<>();
        Map<String, Deque<Long>> recent = new HashMap<>();
        Map<String, Integer> pairs = new HashMap<>();
        List<Row> rows = new ArrayList<>(log.size());
        for (Payment p : log) {
            String hold = p.basement() + "|" + p.sender() + "|" + p.seq();
            boolean conflict = false;
            for (Payment earlier : tags.getOrDefault(hold, List.of())) {
                if (overlaps(earlier, p)) conflict = true;
            }
            Deque<Long> times = recent.computeIfAbsent(p.basement() + "|" + p.sender(), k -> new ArrayDeque<>());
            while (!times.isEmpty() && times.peekFirst() < p.minute() - 60) times.pollFirst();
            double[] x = {
                    ratio(p.amount(), p.allowance()),
                    ratio(p.cumulative(), p.allowance()),
                    p.cumulative().compareTo(p.allowance()) > 0 ? 1 : 0,
                    conflict ? 1 : 0,
                    Math.log1p(times.size()),
                    Math.log1p(pairs.getOrDefault(p.basement() + "|" + p.sender() + ">" + p.receiver(), 0)),
                    Math.log1p(pairs.getOrDefault(p.basement() + "|" + p.receiver() + ">" + p.sender(), 0)),
            };
            rows.add(new Row(p, x));
            // Now this payment is part of what the basement has seen.
            tags.computeIfAbsent(hold, k -> new ArrayList<>()).add(p);
            times.addLast(p.minute());
            pairs.merge(p.basement() + "|" + p.sender() + ">" + p.receiver(), 1, Integer::sum);
        }
        return rows;
    }

    // The same test as SpendTag.conflictsWith: two different payments whose ranges of the hold overlap.
    static boolean overlaps(Payment a, Payment b) {
        if (a.id() == b.id()) return false;
        BigDecimal aFrom = a.cumulative().subtract(a.amount()), bFrom = b.cumulative().subtract(b.amount());
        return aFrom.compareTo(b.cumulative()) < 0 && bFrom.compareTo(a.cumulative()) < 0;
    }

    static double ratio(BigDecimal a, BigDecimal b) {
        return b.signum() == 0 ? 0 : a.divide(b, MathContext.DECIMAL64).doubleValue();
    }

    /** Features, then the label and group, one line per payment. */
    public static List<String> csv(List<Row> rows) {
        return csv(NAMES, rows);
    }

    /** The same for rows of other features, such as ServerFeatures'. */
    public static List<String> csv(String[] names, List<Row> rows) {
        List<String> lines = new ArrayList<>(rows.size() + 1);
        lines.add(String.join(",", names) + ",fraud,kind,group");
        for (Row r : rows) {
            StringBuilder line = new StringBuilder();
            for (double v : r.x()) line.append(v).append(',');
            line.append(r.payment().fraud() ? 1 : 0).append(',').append(r.payment().kind()).append(',')
                    .append(r.payment().group());
            lines.add(line.toString());
        }
        return lines;
    }
}
