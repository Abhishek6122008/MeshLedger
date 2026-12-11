package com.meshledger.blocklist;

import com.meshledger.risk.RiskCase;
import com.meshledger.risk.RiskCaseRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

/**
 * The Day 26 blocklist: every account that sent a payment with an open risk case, as a Bloom filter phones download
 * when they sync. A phone that finds a sender in it asks for confirmation before handing anything over. A Bloom filter
 * can say "probably blocked" about an account that isn't (at about {@code upi.mesh.blocklist.error-rate}) but never
 * misses one that is, and it is small: about 1.2 bytes per account at 1%.
 *
 * Rebuilt when asked for and older than {@code upi.mesh.blocklist.refresh-seconds}. Sized for twice the accounts it
 * holds (at least {@code min-capacity}), so it stays near its error rate until the next rebuild.
 */
@Service
public class BlocklistService {

    /** One build: {@code version} names it (from its bytes), so a phone can tell whether it has it already. */
    public record Blocklist(String version, int entries, double errorRate, long capacity, Instant builtAt, byte[] filter) {}

    private final RiskCaseRepository cases;
    private final BlocklistBuilder builder;
    private final Clock clock;
    private final double errorRate;
    private final long minCapacity;
    private final Duration refresh;
    private Blocklist current;

    public BlocklistService(RiskCaseRepository cases, BlocklistBuilder builder, Clock clock,
                            @Value("${upi.mesh.blocklist.error-rate:0.01}") double errorRate,
                            @Value("${upi.mesh.blocklist.min-capacity:1000}") long minCapacity,
                            @Value("${upi.mesh.blocklist.refresh-seconds:300}") long refreshSeconds) {
        this.cases = cases;
        this.builder = builder;
        this.clock = clock;
        this.errorRate = errorRate;
        this.minCapacity = minCapacity;
        this.refresh = Duration.ofSeconds(refreshSeconds);
    }

    public synchronized Blocklist current() {
        Instant now = Instant.now(clock);
        if (current == null || !now.isBefore(current.builtAt().plus(refresh))) current = rebuild(now);
        return current;
    }

    /** Builds it again now, whatever its age: after cases change, say. */
    public synchronized Blocklist rebuild() {
        current = rebuild(Instant.now(clock));
        return current;
    }

    private Blocklist rebuild(Instant now) {
        List<String> accounts = cases.senders(RiskCase.Status.OPEN);
        long capacity = Math.max(minCapacity, 2L * accounts.size());
        String label = Long.toString(now.toEpochMilli());
        byte[] filter = builder.build(label, accounts, errorRate, capacity);
        return new Blocklist(version(filter), accounts.size(), errorRate, capacity, now, filter);
    }

    static String version(byte[] filter) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(filter)).substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
