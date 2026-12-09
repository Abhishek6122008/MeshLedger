package com.meshledger.risk;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisFuture;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.async.RedisAsyncCommands;
import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.IntegerOutput;
import io.lettuce.core.protocol.CommandArgs;
import io.lettuce.core.protocol.ProtocolKeyword;
import org.springframework.beans.factory.DisposableBean;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The risk counters on Gratis, shared by every replica (in memory, each replica would see only the payments it
 * happened to take). Gratis is needed, not Redis: the hour's count uses its windowed counters.
 * <ul>
 *   <li>The sender's payments in the hour before: {@code WCOUNT risk:hour:<sender> <t-1h> <t-1>}, then
 *       {@code WINCR risk:hour:<sender> <t> RETAIN <2 days>}. Counted by signing time, as the in-memory version.</li>
 *   <li>Places, payees and payers: a set per person per day ({@code SADD}, {@code SCARD}), expiring after two days.
 *       The day is the UTC day the payment was signed, not the 24 hours before it as in memory and in training: a
 *       set can't be counted over a sliding window, and a person's day is what an analyst reads anyway.</li>
 *   <li>Payments the other way and flagged payments: plain counters ({@code GET}, {@code INCR}), kept for good.</li>
 * </ul>
 * Each payment is two round trips, the reads and then the writes, each sent together. Two replicas taking the same
 * sender at the same instant may each miss the other's payment; the counts are for scoring, not for money.
 */
public final class GratisRiskCounters implements RiskCounters, DisposableBean {

    enum Gratis implements ProtocolKeyword {
        WINCR, WCOUNT;

        @Override
        public byte[] getBytes() {
            return name().getBytes(StandardCharsets.US_ASCII);
        }
    }

    static final String PREFIX = "risk:";
    static final long KEEP = 2 * DAY;

    private final RedisClient client;
    private final StatefulRedisConnection<String, String> connection;
    private final RedisAsyncCommands<String, String> gratis;

    public GratisRiskCounters(String url) {
        client = RedisClient.create(url);
        connection = client.connect();
        gratis = connection.async();
    }

    @Override
    public Seen see(Event e) {
        long t = e.signedAtMillis();
        long day = Math.floorDiv(t, DAY);
        String hour = PREFIX + "hour:" + e.sender();
        String places = PREFIX + "places:" + e.sender() + ":" + day;
        String payees = PREFIX + "payees:" + e.sender() + ":" + day;
        String payers = PREFIX + "payers:" + e.receiver() + ":" + day;
        String pair = PREFIX + "pair:" + e.sender() + ">" + e.receiver();
        String reverse = PREFIX + "pair:" + e.receiver() + ">" + e.sender();
        String flags = PREFIX + "flags:" + e.sender();

        RedisFuture<Long> lastHour = gratis.dispatch(Gratis.WCOUNT, new IntegerOutput<>(StringCodec.UTF8),
                new CommandArgs<>(StringCodec.UTF8).addKey(hour).add(t - HOUR).add(t - 1));
        RedisFuture<Long> placeCount = gratis.scard(places);
        RedisFuture<Boolean> placeHere = gratis.sismember(places, e.place());
        RedisFuture<Long> payeeCount = gratis.scard(payees);
        RedisFuture<Long> payerCount = gratis.scard(payers);
        RedisFuture<String> reverseCount = gratis.get(reverse);
        RedisFuture<String> flagCount = gratis.get(flags);
        Seen seen = new Seen(
                (int) (long) await(lastHour),
                (int) (await(placeCount) - (await(placeHere) ? 1 : 0)),
                (int) (long) await(payeeCount),
                (int) (long) await(payerCount),
                number(await(reverseCount)),
                number(await(flagCount)));

        RedisFuture<Long> counted = gratis.dispatch(Gratis.WINCR, new IntegerOutput<>(StringCodec.UTF8),
                new CommandArgs<>(StringCodec.UTF8).addKey(hour).add(t).add("RETAIN").add(KEEP));
        RedisFuture<?>[] writes = {
                gratis.sadd(places, e.place()), gratis.pexpire(places, KEEP),
                gratis.sadd(payees, e.receiver()), gratis.pexpire(payees, KEEP),
                gratis.sadd(payers, e.sender()), gratis.pexpire(payers, KEEP),
                gratis.incr(pair),
                e.flagged() ? gratis.incr(flags) : null,
        };
        try {
            await(counted);
        } catch (IllegalStateException tooOld) {
            // Signed more than RETAIN behind the sender's newest payment: too old to count in any hour that matters.
        }
        for (RedisFuture<?> w : writes) if (w != null) await(w);
        return seen;
    }

    private static int number(String value) {
        return value == null ? 0 : Integer.parseInt(value);
    }

    private static <T> T await(RedisFuture<T> future) {
        try {
            return future.get(Duration.ofSeconds(2).toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted talking to Gratis", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Gratis: " + e.getMessage(), e);
        }
    }

    @Override
    public void destroy() {
        connection.close();
        client.shutdown();
    }
}
