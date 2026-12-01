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
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A duplicate storm from outside the server, the way real bridges would hit it.
 *
 * It fetches the server's public key, seals PAYMENTS payments between the demo
 * accounts like a phone would, and POSTs each one COPIES times to
 * /api/bridge/ingest, all at once from THREADS threads. Then it prints how
 * many copies got each answer and asks /api/books whether the books balance,
 * exiting 1 if they don't.
 *
 *   java -cp meshledger.jar -Dloader.main=com.meshledger.tools.Storm \
 *        org.springframework.boot.loader.launch.PropertiesLauncher \
 *        http://localhost:8080 [PAYMENTS=200] [COPIES=3] [THREADS=32] [SEED=1]
 */
public final class Storm {

    private static final String[] PEOPLE = {"alice@demo", "bob@demo", "carol@demo", "dave@demo"};

    public static void main(String[] args) throws Exception {
        String base = args.length > 0 ? args[0] : "http://localhost:8080";
        int payments = args.length > 1 ? Integer.parseInt(args[1]) : 200;
        int copies = args.length > 2 ? Integer.parseInt(args[2]) : 3;
        int threads = args.length > 3 ? Integer.parseInt(args[3]) : 32;
        long seed = args.length > 4 ? Long.parseLong(args[4]) : 1;

        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        ObjectMapper json = new ObjectMapper();
        PublicKey key = serverKey(http, json, base);
        HybridCryptoService crypto = new HybridCryptoService();

        // Seal everything first, so the storm itself is only HTTP.
        Random random = new Random(seed);
        List<String> bodies = new ArrayList<>();
        for (int i = 0; i < payments; i++) {
            String from = PEOPLE[random.nextInt(PEOPLE.length)];
            String to = PEOPLE[(List.of(PEOPLE).indexOf(from) + 1 + random.nextInt(PEOPLE.length - 1)) % PEOPLE.length];
            BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(50_000), 2); // 0.01 to 500.00
            PaymentInstruction p = new PaymentInstruction(from, to, amount, "pin", UUID.randomUUID().toString(),
                    System.currentTimeMillis());
            bodies.add(json.writeValueAsString(Map.of("packetId", UUID.randomUUID().toString(), "ttl", 0,
                    "createdAt", System.currentTimeMillis(), "ciphertext", crypto.encrypt(p, key))));
        }

        Map<String, AtomicInteger> answers = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> sent = new ArrayList<>();
        long start = System.nanoTime();
        for (int i = 0; i < payments; i++) {
            for (int c = 0; c < copies; c++) {
                String body = bodies.get(i);
                String bridge = "storm-bridge-" + c;
                sent.add(pool.submit(() -> {
                    String answer;
                    try {
                        HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(base + "/api/bridge/ingest"))
                                .header("Content-Type", "application/json").header("X-Bridge-Node-Id", bridge)
                                .header("X-Hop-Count", "2").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                                HttpResponse.BodyHandlers.ofString());
                        JsonNode reply = json.readTree(r.body());
                        answer = reply.path("outcome").asText("HTTP " + r.statusCode());
                        if (reply.hasNonNull("reason")) answer += " / " + reply.get("reason").asText();
                    } catch (Exception e) {
                        answer = "ERROR " + e.getClass().getSimpleName();
                    }
                    answers.computeIfAbsent(answer, a -> new AtomicInteger()).incrementAndGet();
                    return null;
                }));
            }
        }
        for (Future<?> f : sent) f.get();
        pool.shutdown();
        double seconds = (System.nanoTime() - start) / 1e9;

        System.out.printf("%d payments x %d copies = %d deliveries in %.1f s (%.0f/s)%n",
                payments, copies, payments * copies, seconds, payments * copies / seconds);
        new TreeMap<>(answers).forEach((a, n) -> System.out.printf("  %-40s %d%n", a, n.get()));

        HttpResponse<String> books = http.send(HttpRequest.newBuilder(URI.create(base + "/api/books")).build(),
                HttpResponse.BodyHandlers.ofString());
        System.out.println("books: HTTP " + books.statusCode() + " " + books.body());
        System.exit(books.statusCode() == 200 ? 0 : 1);
    }

    private static PublicKey serverKey(HttpClient http, ObjectMapper json, String base) throws Exception {
        String body = http.send(HttpRequest.newBuilder(URI.create(base + "/api/server-key")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        byte[] der = Base64.getDecoder().decode(json.readTree(body).get("publicKey").asText());
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }
}
