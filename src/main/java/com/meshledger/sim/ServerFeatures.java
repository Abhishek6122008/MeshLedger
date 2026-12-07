package com.meshledger.sim;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the server can know about a payment once bridges upload it (Day 24): the same payment, but seen against every
 * basement's uploads, not one basement's gossip. Each payment is described using only payments signed before it
 * (earlier in the log), keyed by when they were signed, not when they arrived, as {@code WINCR} counts them. This is
 * the best case, every earlier payment already uploaded; a slow bridge only makes the server see less.
 *
 * The first five features mean what ReceiverFeatures' do, over all basements, so the Day 20 rules score both.
 * <ul>
 *   <li>{@code amountRatio}, {@code cumulativeRatio}, {@code overAllowance}: as the receiver's</li>
 *   <li>{@code conflictAnywhere}: 1 if an earlier tag from the sender for the same hold, from any basement, overlaps
 *       this one</li>
 *   <li>{@code senderVelocity}: log(1 + the sender's payments in the hour before)</li>
 *   <li>{@code senderBasements}: log(1 + other basements the sender paid from in the day before)</li>
 *   <li>{@code senderFanOut}: log(1 + different people the sender paid in the day before)</li>
 *   <li>{@code receiverFanIn}: log(1 + different people who paid the receiver in the day before)</li>
 *   <li>{@code pairReverse}: log(1 + earlier payments the other way, receiver to sender)</li>
 *   <li>{@code senderFlags}: log(1 + the sender's earlier payments that passed the allowance or conflicted): a
 *       repeat overspender</li>
 * </ul>
 */
public final class ServerFeatures {
    private ServerFeatures() {}

    public static final String[] NAMES = {"amountRatio", "cumulativeRatio", "overAllowance", "conflictAnywhere",
            "senderVelocity", "senderBasements", "senderFanOut", "receiverFanIn", "pairReverse", "senderFlags"};

    static final long HOUR = 60, DAY = 24 * 60;

    public static List<ReceiverFeatures.Row> of(List<Payment> log) {
        Map<String, List<Payment>> tags = new HashMap<>();
        Map<String, Window> velocity = new HashMap<>(), basements = new HashMap<>(), fanOut = new HashMap<>(),
                fanIn = new HashMap<>();
        Map<String, Integer> pairs = new HashMap<>(), flags = new HashMap<>();
        List<ReceiverFeatures.Row> rows = new ArrayList<>(log.size());
        for (Payment p : log) {
            String hold = p.sender() + "|" + p.seq();
            boolean conflict = false;
            for (Payment earlier : tags.getOrDefault(hold, List.of())) {
                if (ReceiverFeatures.overlaps(earlier, p)) conflict = true;
            }
            boolean over = p.cumulative().compareTo(p.allowance()) > 0;
            Window v = velocity.computeIfAbsent(p.sender(), k -> new Window(HOUR));
            Window b = basements.computeIfAbsent(p.sender(), k -> new Window(DAY));
            Window out = fanOut.computeIfAbsent(p.sender(), k -> new Window(DAY));
            Window in = fanIn.computeIfAbsent(p.receiver(), k -> new Window(DAY));
            v.expire(p.minute());
            b.expire(p.minute());
            out.expire(p.minute());
            in.expire(p.minute());
            String here = Integer.toString(p.basement());
            double[] x = {
                    ReceiverFeatures.ratio(p.amount(), p.allowance()),
                    ReceiverFeatures.ratio(p.cumulative(), p.allowance()),
                    over ? 1 : 0,
                    conflict ? 1 : 0,
                    Math.log1p(v.size()),
                    Math.log1p(b.distinctExcept(here)),
                    Math.log1p(out.distinct()),
                    Math.log1p(in.distinct()),
                    Math.log1p(pairs.getOrDefault(p.receiver() + ">" + p.sender(), 0)),
                    Math.log1p(flags.getOrDefault(p.sender(), 0)),
            };
            rows.add(new ReceiverFeatures.Row(p, x));
            tags.computeIfAbsent(hold, k -> new ArrayList<>()).add(p);
            v.add(p.minute(), "");
            b.add(p.minute(), here);
            out.add(p.minute(), p.receiver());
            in.add(p.minute(), p.sender());
            pairs.merge(p.sender() + ">" + p.receiver(), 1, Integer::sum);
            if (over || conflict) flags.merge(p.sender(), 1, Integer::sum);
        }
        return rows;
    }

    /** Values seen in the last {@code span} minutes, oldest first, with how often each is in the window. */
    static final class Window {
        private final long span;
        private final Deque<Long> times = new ArrayDeque<>();
        private final Deque<String> values = new ArrayDeque<>();
        private final Map<String, Integer> counts = new HashMap<>();

        Window(long span) {
            this.span = span;
        }

        void expire(long now) {
            while (!times.isEmpty() && times.peekFirst() < now - span) {
                times.pollFirst();
                String gone = values.pollFirst();
                if (counts.merge(gone, -1, Integer::sum) == 0) counts.remove(gone);
            }
        }

        void add(long minute, String value) {
            times.addLast(minute);
            values.addLast(value);
            counts.merge(value, 1, Integer::sum);
        }

        int size() {
            return times.size();
        }

        int distinct() {
            return counts.size();
        }

        int distinctExcept(String value) {
            return counts.size() - (counts.containsKey(value) ? 1 : 0);
        }
    }
}
