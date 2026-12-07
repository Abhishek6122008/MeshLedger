package com.meshledger.sim;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** How well a score separates fraud from honest payments, without picking a threshold. */
public final class Evaluation {
    private Evaluation() {}

    /**
     * PR-AUC as average precision: rank payments by score, highest first, and average the precision at each fraud
     * payment's rank. 1.0 means every fraud ranks above every honest payment; a score that knows nothing gets about
     * the share of fraud. Tied scores count as one step, so a rule with three levels is judged fairly.
     */
    public static double averagePrecision(double[] scores, boolean[] fraud) {
        Integer[] order = new Integer[scores.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, Comparator.comparingDouble((Integer i) -> -scores[i]));
        int positives = 0;
        for (boolean f : fraud) if (f) positives++;
        if (positives == 0) return Double.NaN;
        double ap = 0;
        int seen = 0, hits = 0;
        for (int i = 0; i < order.length; ) {
            int j = i, tiedHits = 0;
            while (j < order.length && scores[order[j]] == scores[order[i]]) {
                if (fraud[order[j]]) tiedHits++;
                j++;
            }
            seen += j - i;
            hits += tiedHits;
            ap += tiedHits * ((double) hits / seen);
            i = j;
        }
        return ap / positives;
    }

    /**
     * The Day 20 rules on the receiver's features (or the server's, whose first five mean the same), as a score: 1 refuse (running total past the allowance, or a
     * conflicting tag seen), 0.5 confirm (more than 5 payments from the sender in the window the features carry, an
     * hour), 0 accept. The one-payment-over-2,000 rule never fires in the simulator, whose payments stay under 1,300.
     */
    public static double rules(double[] x) {
        if (x[2] == 1 || x[3] == 1) return 1;
        if (x[4] > Math.log1p(5)) return 0.5;
        return 0;
    }

    public record Report(String name, int payments, int fraud, double model, double rules) {}

    public static Report compare(String name, List<ReceiverFeatures.Row> rows, LogisticModel model) {
        double[] m = new double[rows.size()], r = new double[rows.size()];
        boolean[] f = new boolean[rows.size()];
        int frauds = 0;
        for (int i = 0; i < rows.size(); i++) {
            m[i] = model.score(rows.get(i).x());
            r[i] = rules(rows.get(i).x());
            f[i] = rows.get(i).payment().fraud();
            if (f[i]) frauds++;
        }
        return new Report(name, rows.size(), frauds, averagePrecision(m, f), averagePrecision(r, f));
    }

    /** Which share of each kind's fraud scores at or above the threshold, and of honest payments (false alarms). */
    public static List<String> recallByKind(List<ReceiverFeatures.Row> rows, LogisticModel model, double threshold) {
        List<String> out = new ArrayList<>();
        for (Kind k : Kind.values()) {
            long total = 0, caught = 0;
            for (ReceiverFeatures.Row row : rows) {
                boolean counts = k == Kind.HONEST ? !row.payment().fraud() : row.payment().fraud() && row.payment().kind() == k;
                if (!counts) continue;
                total++;
                if (model.score(row.x()) >= threshold) caught++;
            }
            out.add(String.format("%s %s %d/%d (%.1f%%)", k, k == Kind.HONEST ? "flagged" : "caught", caught, total,
                    100.0 * caught / Math.max(1, total)));
        }
        return out;
    }
}
