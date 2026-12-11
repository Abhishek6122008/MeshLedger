package com.meshledger.blocklist;

import java.util.ArrayList;
import java.util.List;

/**
 * Day 26's proof: how often the blocklist wrongly flags an honest sender, against its size. For each number of blocked
 * accounts and target error rate it builds the filter as BlocklistService does (capacity twice the accounts) and also
 * filled to capacity, then probes it with 200,000 accounts that were never added.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.blocklist.EvaluateBlocklistCli \
 *        org.springframework.boot.loader.launch.PropertiesLauncher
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

    public static void main(String[] args) {
        System.out.println("blocked  target  capacity    bytes  hashes  false positives (of 200,000 honest)");
        for (Row r : table()) {
            System.out.printf("%7d  %6.3f  %8d  %7d  %6d  %.4f%%%n", r.blocked(), r.target(), r.capacity(), r.bytes(),
                    r.hashes(), 100 * r.measured());
        }
    }
}
