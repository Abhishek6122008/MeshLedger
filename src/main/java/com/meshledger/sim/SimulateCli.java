package com.meshledger.sim;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes a simulated, labelled log for the Day 23-27 models: train.csv and test.csv, split by group, into OUT, and
 * receiver-train.csv / receiver-test.csv: the same payments as the receiver's offline features (ReceiverFeatures),
 * and server-train.csv / server-test.csv: as the server sees them (ServerFeatures).
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.sim.SimulateCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher \
 *        --out=bench/results/sim --seed=1 --users=5000 --basements=100 --days=7
 */
public final class SimulateCli {

    public static void main(String[] args) throws IOException {
        Map<String, String> opt = new HashMap<>(Map.of("out", "bench/results/sim", "seed", "1", "users", "5000",
                "basements", "100", "days", "7", "overspenders", "0.03", "doubleSpenders", "0.02", "rings", "25",
                "ringSize", "4", "testShare", "0.3"));
        for (String a : args) {
            if (!a.startsWith("--") || !a.contains("=")) throw new IllegalArgumentException("expected --name=value: " + a);
            opt.put(a.substring(2, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
        }
        long seed = Long.parseLong(opt.get("seed"));
        FraudSimulator.Config config = new FraudSimulator.Config(seed, Integer.parseInt(opt.get("users")),
                Integer.parseInt(opt.get("basements")), Integer.parseInt(opt.get("days")),
                Double.parseDouble(opt.get("overspenders")), Double.parseDouble(opt.get("doubleSpenders")),
                Integer.parseInt(opt.get("rings")), Integer.parseInt(opt.get("ringSize")));
        long t0 = System.nanoTime();
        List<Payment> log = new FraudSimulator(config).run();
        Split.TrainTest split = Split.byGroup(log, Double.parseDouble(opt.get("testShare")), seed);
        Path out = Path.of(opt.get("out"));
        Files.createDirectories(out);
        write(out.resolve("train.csv"), split.train());
        write(out.resolve("test.csv"), split.test());
        // The receiver's offline view of each payment, worked out over the whole log (a basement doesn't know about
        // the split), then split the same way, for the Day 23 model.
        java.util.Set<Long> testIds = new java.util.HashSet<>();
        for (Payment p : split.test()) testIds.add(p.id());
        List<ReceiverFeatures.Row> rows = ReceiverFeatures.of(log);
        Files.write(out.resolve("receiver-train.csv"),
                ReceiverFeatures.csv(rows.stream().filter(r -> !testIds.contains(r.payment().id())).toList()));
        Files.write(out.resolve("receiver-test.csv"),
                ReceiverFeatures.csv(rows.stream().filter(r -> testIds.contains(r.payment().id())).toList()));
        // The server's view, for the Day 24 model: likewise over the whole log, then split.
        List<ReceiverFeatures.Row> server = ServerFeatures.of(log);
        Files.write(out.resolve("server-train.csv"), ReceiverFeatures.csv(ServerFeatures.NAMES,
                server.stream().filter(r -> !testIds.contains(r.payment().id())).toList()));
        Files.write(out.resolve("server-test.csv"), ReceiverFeatures.csv(ServerFeatures.NAMES,
                server.stream().filter(r -> testIds.contains(r.payment().id())).toList()));

        System.out.printf("%s: %d payments in %.1f s (seed %d) -> %s%n", config, log.size(),
                (System.nanoTime() - t0) / 1e9, seed, out);
        summary("train", split.train());
        summary("test ", split.test());
    }

    static void write(Path file, List<Payment> payments) throws IOException {
        List<String> lines = new ArrayList<>(payments.size() + 1);
        lines.add(Payment.CSV_HEADER);
        for (Payment p : payments) lines.add(p.csv());
        Files.write(file, lines);
    }

    static void summary(String name, List<Payment> side) {
        Map<Kind, Long> fraud = new EnumMap<>(Kind.class);
        long frauds = 0;
        for (Payment p : side) {
            if (p.fraud()) {
                frauds++;
                fraud.merge(p.kind(), 1L, Long::sum);
            }
        }
        System.out.printf("  %s %7d payments, %6d fraud (%.2f%%): %s%n", name, side.size(), frauds,
                100.0 * frauds / Math.max(1, side.size()), fraud);
    }
}
