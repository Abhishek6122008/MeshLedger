package com.meshledger.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.model.PaymentInstruction;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A reconnect storm: many bridges come online at the same moment, each
 * uploading every packet it carried, from outside the server, the way real
 * bridges would hit /api/bridge/ingest.
 *
 * It fetches the server's public key and seals PAYMENTS payments between the
 * demo accounts like a phone would. Each payment was carried by COPIES of the
 * BRIDGES bridges. Every bridge is one client that waits at a starting line,
 * then posts its packets one after another, so BRIDGES requests are in flight
 * at once. Every request is timed.
 *
 * It prints the answers the bridges got, throughput and latency (p50, p99,
 * max), what the ledger gained (counted from /api/ledger/summary, not from
 * the replies), and /api/books, and exits 1 if the books don't balance or the
 * ledger didn't gain exactly one row per payment. The last line is the result
 * as JSON, for scripts.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.tools.Storm \
 *        org.springframework.boot.loader.launch.PropertiesLauncher \
 *        --url=http://localhost:8080 --payments=500 --copies=3 --bridges=200 --seed=1
 */
public final class Storm {

    private static final String[] PEOPLE = {"alice@demo", "bob@demo", "carol@demo", "dave@demo"};

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>(Map.of(
                "url", "http://localhost:8080", "payments", "500", "copies", "3", "bridges", "200", "seed", "1"));
        for (String a : args) {
            if (!a.startsWith("--") || !a.contains("=")) throw new IllegalArgumentException("expected --name=value: " + a);
            opt.put(a.substring(2, a.indexOf('=')), a.substring(a.indexOf('=') + 1));
        }
        String base = opt.get("url");
        int payments = Integer.parseInt(opt.get("payments"));
        int copies = Integer.parseInt(opt.get("copies"));
        int bridges = Integer.parseInt(opt.get("bridges"));
        long seed = Long.parseLong(opt.get("seed"));
        if (copies > bridges) throw new IllegalArgumentException("copies can't exceed bridges");

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .executor(Executors.newFixedThreadPool(Math.min(bridges, 64))).build();
        ObjectMapper json = new ObjectMapper();
        PublicKey key = serverKey(http, json, base);
        HybridCryptoService crypto = new HybridCryptoService();

        // Seal every payment first and deal its copies to random bridges, so the storm itself is only HTTP.
        Random random = new Random(seed);
        List<List<String>> carried = new ArrayList<>();
        for (int b = 0; b < bridges; b++) carried.add(new ArrayList<>());
        List<Integer> order = new ArrayList<>();
        for (int b = 0; b < bridges; b++) order.add(b);
        for (int i = 0; i < payments; i++) {
            String from = PEOPLE[random.nextInt(PEOPLE.length)];
            String to = PEOPLE[(List.of(PEOPLE).indexOf(from) + 1 + random.nextInt(PEOPLE.length - 1)) % PEOPLE.length];
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(50_000), 2); // 0.01 to 500.00
            PaymentInstruction p = new PaymentInstruction(from, to, amount, "pin", UUID.randomUUID().toString(),
                    System.currentTimeMillis());
            String body = json.writeValueAsString(Map.of("packetId", UUID.randomUUID().toString(), "ttl", 0,
                    "createdAt", System.currentTimeMillis(), "ciphertext", crypto.encrypt(p, key)));
            Collections.shuffle(order, random);
            for (int c = 0; c < copies; c++) carried.get(order.get(c)).add(body);
        }

        Map<String, Long> before = ledger(http, json, base);
        Map<String, AtomicInteger> answers = new ConcurrentHashMap<>();
        long[] latencies = new long[payments * copies];
        AtomicInteger sent = new AtomicInteger();
        CountDownLatch startingLine = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(bridges);
        List<Future<?>> done = new ArrayList<>();
        for (int b = 0; b < bridges; b++) {
            List<String> packets = carried.get(b);
            String bridge = "storm-bridge-" + b;
            done.add(pool.submit(() -> {
                startingLine.await();
                for (String body : packets) {
                    long t0 = System.nanoTime();
                    String answer;
                    try {
                        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + "/api/bridge/ingest"))
                                .timeout(Duration.ofSeconds(30))
                                .header("Content-Type", "application/json").header("X-Bridge-Node-Id", bridge)
                                .header("X-Hop-Count", "2").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        JsonNode reply = json.readTree(r.body());
                        answer = reply.path("outcome").asText("HTTP " + r.statusCode());
                        if (reply.hasNonNull("reason")) answer += " / " + reply.get("reason").asText();
                    } catch (Exception e) {
                        answer = "ERROR " + e.getClass().getSimpleName();
                    }
                    latencies[sent.getAndIncrement()] = System.nanoTime() - t0;
                    answers.computeIfAbsent(answer, a -> new AtomicInteger()).incrementAndGet();
                }
                return null;
            }));
        }
        long start = System.nanoTime();
        startingLine.countDown();
        for (Future<?> f : done) f.get();
        double seconds = (System.nanoTime() - start) / 1e9;
        pool.shutdown();

        Map<String, Long> after = ledger(http, json, base);
        // Optional drain for an asynchronous consumer. Delivery latency ends at the HTTP response.
        long wait = Long.parseLong(opt.getOrDefault("drain-seconds", "0"));
        long deadline = System.nanoTime() + Duration.ofSeconds(wait).toNanos();
        while (after.get("settled") + after.get("rejected") - before.get("settled") - before.get("rejected")
                < payments && System.nanoTime() < deadline) {
            Thread.sleep(200);
            after = ledger(http, json, base);
        }
        long settled = after.get("settled") - before.get("settled");
        long rejected = after.get("rejected") - before.get("rejected");
        HttpResponse<String> books = http.send(HttpRequest.newBuilder(URI.create(base + "/api/books")).build(),
                HttpResponse.BodyHandlers.ofString());

        long[] ms = Arrays.copyOf(latencies, sent.get());
        Arrays.sort(ms);
        double throughput = ms.length / seconds;
        System.out.printf("%d bridges online at once, %d payments x %d copies = %d deliveries in %.2f s (%.0f/s)%n",
                bridges, payments, copies, ms.length, seconds, throughput);
        System.out.printf("latency ms: p50 %.1f  p99 %.1f  max %.1f%n", pct(ms, 50), pct(ms, 99), ms[ms.length - 1] / 1e6);
        new TreeMap<>(answers).forEach((a, n) -> System.out.printf("  reply %-36s %d%n", a, n.get()));
        System.out.printf("ledger gained: %d SETTLED + %d REJECTED = %d rows for %d payments%n",
                settled, rejected, settled + rejected, payments);
        System.out.println("books: HTTP " + books.statusCode() + " " + books.body());

        boolean ok = books.statusCode() == 200 && settled + rejected == payments;
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("bridges", bridges);
        result.put("payments", payments);
        result.put("copies", copies);
        result.put("seconds", seconds);
        result.put("throughput", throughput);
        result.put("p50Ms", pct(ms, 50));
        result.put("p99Ms", pct(ms, 99));
        result.put("maxMs", ms[ms.length - 1] / 1e6);
        result.put("settled", settled);
        result.put("rejected", rejected);
        result.put("booksBalanced", books.statusCode() == 200);
        result.put("ok", ok);
        System.out.println("RESULT " + json.writeValueAsString(result));
        System.exit(ok ? 0 : 1);
    }

    private static double pct(long[] sorted, int p) {
        int i = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, i)] / 1e6;
    }

    private static Map<String, Long> ledger(HttpClient http, ObjectMapper json, String base) throws Exception {
        JsonNode r = json.readTree(http.send(HttpRequest.newBuilder(URI.create(base + "/api/ledger/summary")).build(),
                HttpResponse.BodyHandlers.ofString()).body());
        return Map.of("settled", r.get("settled").asLong(), "rejected", r.get("rejected").asLong());
    }

    private static PublicKey serverKey(HttpClient http, ObjectMapper json, String base) throws Exception {
        String body = http.send(HttpRequest.newBuilder(URI.create(base + "/api/server-key")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        byte[] der = Base64.getDecoder().decode(json.readTree(body).get("publicKey").asText());
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }
}
