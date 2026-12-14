package com.meshledger.blocklist;

import java.util.ArrayList;
import java.util.List;

/**
 * Day 26's proof: how often the blocklist wrongly flags an honest sender, against its size. For each number of blocked
 * accounts and target error rate it builds the filter as BlocklistService does (capacity twice the accounts) and also
 * filled to capacity, then probes it with 200,000 accounts that were never added.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.blocklist.EvaluateBlocklistCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher [--out=bench/results/blocklist]
 *
 * With --out it also writes false-positives.csv there, which ml/charts.py draws.
 */
public final class EvaluateBlocklistCli {

    public record Row(int blocked, double target, long capacity, int bytes, int hashes, double measured) {}

    static final int PROBES = 200_000;

    public static Row measure(int blocked, double target, long capacity) {
        GratisBloom f = new GratisBloom(target, capacity);
        for (int i = 0; i < blocked; i++) f.add("blocked" + i + "@demo");
        int hits = 0;
        for (int i = 0; i < PROBES; i++) if (f.mightContain("honest" + i + "@demo")) hits++;
        return new Row(blocked, target, capacity, f.toBytes().length, f.hashes(), (double) hits / PROBES);
    }

    public static List<Row> table() {
        List<Row> rows = new ArrayList<>();
        for (int blocked : new int[] {100, 1_000, 10_000}) {
            for (double target : new double[] {0.1, 0.01, 0.001}) {
                rows.add(measure(blocked, target, Math.max(1_000, 2L * blocked))); // as the service sizes it
                rows.add(measure(blocked, target, blocked));                      // filled to capacity
            }
        }
        return rows;
    }

    public static void main(String[] args) throws java.io.IOException {
        String out = null;
        for (String a : args) if (a.startsWith("--out=")) out = a.substring(6);
        List<String> csv = new ArrayList<>(List.of("blocked,target,capacity,bytes,hashes,false_positive_rate"));
        System.out.println("blocked  target  capacity    bytes  hashes  false positives (of 200,000 honest)");
        for (Row r : table()) {
            System.out.printf("%7d  %6.3f  %8d  %7d  %6d  %.4f%%%n", r.blocked(), r.target(), r.capacity(), r.bytes(),
                    r.hashes(), 100 * r.measured());
            csv.add(r.blocked() + "," + r.target() + "," + r.capacity() + "," + r.bytes() + "," + r.hashes() + ","
                    + r.measured());
        }
        if (out != null) {
            java.nio.file.Path dir = java.nio.file.Path.of(out);
            java.nio.file.Files.createDirectories(dir);
            java.nio.file.Files.write(dir.resolve("false-positives.csv"), csv);
        }
    }
}
