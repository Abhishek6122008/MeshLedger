package com.meshledger.sim;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Day 23's verdict: PR-AUC of the bundled receiver model against the Day 20 rules, on rings it never saw (seed 1's
 * test split, the model having trained on its train split) and on whole new worlds (other seeds).
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.sim.EvaluateReceiverCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher
 */
public final class EvaluateReceiverCli {

    public static void main(String[] args) {
        LogisticModel model = LogisticModel.receiver();
        System.out.println("PR-AUC (average precision), higher is better; share of fraud = what knowing nothing scores");
        for (long seed : new long[] {1, 2, 3}) {
            List<Payment> log = new FraudSimulator(cli(seed)).run();
            List<ReceiverFeatures.Row> rows = ReceiverFeatures.of(log);
            String name;
            if (seed == 1) { // trained on seed 1's train split: judge on its test split only
                Set<Long> test = new HashSet<>();
                for (Payment p : Split.byGroup(log, 0.3, seed).test()) test.add(p.id());
                rows = rows.stream().filter(r -> test.contains(r.payment().id())).toList();
                name = "seed 1, held-out rings";
            } else {
                name = "seed " + seed + ", new world";
            }
            Evaluation.Report r = Evaluation.compare(name, rows, model);
            System.out.printf("  %-24s %6d payments, %4d fraud (%.1f%%)   model %.3f   rules %.3f%n", r.name(),
                    r.payments(), r.fraud(), 100.0 * r.fraud() / r.payments(), r.model(), r.rules());
            if (seed == 1) {
                for (String line : Evaluation.recallByKind(rows, model, 0.5)) System.out.println("      at 0.5: " + line);
            }
        }
    }

    static FraudSimulator.Config cli(long seed) {
        return new FraudSimulator.Config(seed, 5_000, 100, 7, 0.03, 0.02, 25, 4); // SimulateCli's defaults
    }
}
