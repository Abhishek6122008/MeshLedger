package com.meshledger.sim;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Day 27's headline, on worlds the models never trained on (seeds 2 and 3): losses against honest payments declined,
 * for each defence and threshold. Each seed runs twice: as trained (a double-spend is one payment of 80% of the
 * allowance per basement, easy to spot) and harder (the same 80% in six honest-sized payments per basement). Prints a
 * table and writes bench/results/headline/headline-seed&lt;n&gt;-&lt;world&gt;.csv.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.sim.HeadlineCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher [--out=bench/results/headline]
 */
public final class HeadlineCli {

    static final double[] THRESHOLDS = {0.1, 0.2, 0.3, 0.35, 0.4, 0.45, 0.5, 0.7};

    public static void main(String[] args) throws IOException {
        Path out = Path.of("bench/results/headline");
        for (String a : args) if (a.startsWith("--out=")) out = Path.of(a.substring(6));
        Files.createDirectories(out);
        LogisticModel model = LogisticModel.receiver();
        for (long seed : new long[] {2, 3}) for (int pieces : new int[] {1, 6}) {
            FraudSimulator.Config config = EvaluateReceiverCli.cli(seed).withDoubleSpendPieces(pieces);
            String world = pieces == 1 ? "one-payment" : pieces + "-pieces";
            List<Payment> log = new FraudSimulator(config).run();
            List<Headline.Result> results = Headline.run(log, config.days(), model, THRESHOLDS);
            System.out.printf("seed %d, double-spend in %s: %d payments, 7 days%n", seed, world, log.size());
            System.out.println("  defence             t     honest declined   loss (Rs)   lost payments   of which double-spend (Rs)   fraud declined");
            List<String> csv = new ArrayList<>();
            csv.add("defence,threshold,honest,honest_declined,honest_declined_pct,loss_rupees,loss_payments,"
                    + "double_spend_loss_rupees,fraud,fraud_declined");
            for (Headline.Result r : results) {
                System.out.printf("  %-17s %5s   %6d (%5.2f%%)  %10s   %13d   %26s   %5d / %d%n", r.defence(),
                        Double.isNaN(r.threshold()) ? "" : Double.toString(r.threshold()), r.honestDeclined(),
                        100 * r.honestDeclinedShare(), r.lossRupees().toPlainString(), r.lossPayments(),
                        r.doubleSpendLossRupees().toPlainString(), r.fraudDeclined(), r.fraud());
                csv.add(String.join(",", r.defence(), Double.isNaN(r.threshold()) ? "" : Double.toString(r.threshold()),
                        Long.toString(r.honest()), Long.toString(r.honestDeclined()),
                        String.format("%.4f", 100 * r.honestDeclinedShare()), r.lossRupees().toPlainString(),
                        Long.toString(r.lossPayments()), r.doubleSpendLossRupees().toPlainString(), Long.toString(r.fraud()),
                        Long.toString(r.fraudDeclined())));
            }
            Files.write(out.resolve("headline-seed" + seed + "-" + world + ".csv"), csv);
        }
    }
}
