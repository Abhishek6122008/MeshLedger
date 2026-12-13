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
 *   <li>Places, payees and payers: a set per person per hour ({@code SADD}), counted over the day before with
 *       {@code SUNION} of the 25 hourly sets from the hour 24 hours back to this one. That is the 24 hours before the
 *       payment, as in memory and in training, to within the hour: it can include up to an hour more at the far end,
 *       and payments later in this payment's own hour that arrived first. Each set expires after 26 hours.</li>
 *   <li>Payments the other way and flagged payments: plain counters ({@code GET}, {@code INCR}), kept for good.</li>
 * </ul>
 * Each payment is two round trips, the reads and then the writes, each sent together. Needs Gratis with SUNION (#75). Two replicas taking the same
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
    static final long SET_KEEP = 26 * HOUR;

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
        long hourOf = Math.floorDiv(t, HOUR);
        String hour = PREFIX + "hour:" + e.sender();
        String places = PREFIX + "places:" + e.sender() + ":";
        String payees = PREFIX + "payees:" + e.sender() + ":";
        String payers = PREFIX + "payers:" + e.receiver() + ":";
        String pair = PREFIX + "pair:" + e.sender() + ">" + e.receiver();
        String reverse = PREFIX + "pair:" + e.receiver() + ">" + e.sender();
        String flags = PREFIX + "flags:" + e.sender();

        RedisFuture<Long> lastHour = gratis.dispatch(Gratis.WCOUNT, new IntegerOutput<>(StringCodec.UTF8),
                new CommandArgs<>(StringCodec.UTF8).addKey(hour).add(t - HOUR).add(t - 1));
        RedisFuture<java.util.Set<String>> placeSet = gratis.sunion(lastDay(places, hourOf));
        RedisFuture<java.util.Set<String>> payeeSet = gratis.sunion(lastDay(payees, hourOf));
        RedisFuture<java.util.Set<String>> payerSet = gratis.sunion(lastDay(payers, hourOf));
        RedisFuture<String> reverseCount = gratis.get(reverse);
        RedisFuture<String> flagCount = gratis.get(flags);
        java.util.Set<String> placesSeen = await(placeSet);
        Seen seen = new Seen(
                (int) (long) await(lastHour),
                placesSeen.size() - (placesSeen.contains(e.place()) ? 1 : 0),
                await(payeeSet).size(),
                await(payerSet).size(),
                number(await(reverseCount)),
                number(await(flagCount)));

        String placesNow = places + hourOf, payeesNow = payees + hourOf, payersNow = payers + hourOf;
        RedisFuture<Long> counted = gratis.dispatch(Gratis.WINCR, new IntegerOutput<>(StringCodec.UTF8),
                new CommandArgs<>(StringCodec.UTF8).addKey(hour).add(t).add("RETAIN").add(KEEP));
        RedisFuture<?>[] writes = {
                gratis.sadd(placesNow, e.place()), gratis.pexpire(placesNow, SET_KEEP),
                gratis.sadd(payeesNow, e.receiver()), gratis.pexpire(payeesNow, SET_KEEP),
                gratis.sadd(payersNow, e.sender()), gratis.pexpire(payersNow, SET_KEEP),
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

    /** The hourly sets from 24 hours before this payment's hour up to it. */
    private static String[] lastDay(String prefix, long hourOf) {
        String[] keys = new String[25];
        for (int i = 0; i <= 24; i++) keys[i] = prefix + (hourOf - 24 + i);
        return keys;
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
