package com.meshledger.sim;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Day 24's verdict: PR-AUC of the bundled server model against the Day 20 rules run on what the server sees, and
 * against the Day 23 receiver model, on the same payments: seed 1's held-out rings, and new worlds (seeds 2, 3). Then
 * what the server adds per payment: working out its features and scoring it.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.sim.EvaluateServerCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher
 */
public final class EvaluateServerCli {

    public static void main(String[] args) {
        LogisticModel server = LogisticModel.server(), receiver = LogisticModel.receiver();
        System.out.println("PR-AUC (average precision), higher is better; share of fraud = what knowing nothing scores");
        System.out.printf("  %-24s %15s %15s %8s %8s %8s%n", "", "payments", "fraud", "server", "rules", "receiver");
        for (long seed : new long[] {1, 2, 3}) {
            List<Payment> log = new FraudSimulator(EvaluateReceiverCli.cli(seed)).run();
            List<ReceiverFeatures.Row> seen = ServerFeatures.of(log), offline = ReceiverFeatures.of(log);
            String name = "seed " + seed + ", new world";
            if (seed == 1) { // trained on seed 1's train split: judge on its test split only
                Set<Long> test = new HashSet<>();
                for (Payment p : Split.byGroup(log, 0.3, seed).test()) test.add(p.id());
                seen = seen.stream().filter(r -> test.contains(r.payment().id())).toList();
                offline = offline.stream().filter(r -> test.contains(r.payment().id())).toList();
                name = "seed 1, held-out rings";
            }
            Evaluation.Report s = Evaluation.compare(name, seen, server);
            Evaluation.Report r = Evaluation.compare(name, offline, receiver);
            System.out.printf("  %-24s %15d %8d (%.1f%%) %8.4f %8.4f %8.4f%n", name, s.payments(), s.fraud(),
                    100.0 * s.fraud() / s.payments(), s.model(), s.rules(), r.model());
            if (seed == 1) {
                for (String line : Evaluation.recallByKind(seen, server, 0.5)) System.out.println("      at 0.5: " + line);
            }
        }
        System.out.printf("Time the server adds per payment (features from everything before it, then the score): %.2f us%n",
                microsPerPayment(new FraudSimulator(EvaluateReceiverCli.cli(1)).run(), server));
    }

    /** The best of 5 runs over the whole log, after 3 to warm up, divided by the payments in it. */
    static double microsPerPayment(List<Payment> log, LogisticModel model) {
        double best = Double.MAX_VALUE, sink = 0;
        for (int run = 0; run < 8; run++) {
            long t0 = System.nanoTime();
            for (ReceiverFeatures.Row row : ServerFeatures.of(log)) sink += model.score(row.x());
            long took = System.nanoTime() - t0;
            if (run >= 3) best = Math.min(best, took / 1e3 / log.size());
        }
        if (sink < 0) System.out.println(); // keep the scores from being optimised away
        return best;
    }
}
