package com.meshledger.sim;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A world of phones moving between basements, paying each other offline, with fraud whose answers are known: the
 * labelled event log the Day 23-27 models learn from and are judged on.
 *
 * Time runs in minutes. Each simulated day every user syncs once, getting a fresh allowance (a new hold, seq + 1).
 * Every few minutes users may move to another basement, and some pay someone in the same basement: payments are
 * offline, so they only happen between people who are together.
 *
 * Everything comes from one Random seeded by {@link Config#seed()}: the same config always gives the same log.
 */
public final class FraudSimulator {

    public record Config(long seed, int users, int basements, int days, double overspenders, double doubleSpenders,
                         int rings, int ringSize) {
        public static Config small(long seed) {
            return new Config(seed, 2_000, 40, 3, 0.03, 0.02, 10, 4);
        }
    }

    static final int MINUTES_PER_DAY = 24 * 60;
    static final int TICK_MINUTES = 10;

    final Config config;
    final Random random;
    final List<User> users = new ArrayList<>();
    final List<Payment> log = new ArrayList<>();
    long nextId = 1;

    static final class User {
        final String id;
        final Kind kind;
        final String group;
        int basement;
        long seq;
        BigDecimal allowance = BigDecimal.ZERO;
        BigDecimal spent = BigDecimal.ZERO;

        User(String id, Kind kind, String group, int basement) {
            this.id = id;
            this.kind = kind;
            this.group = group;
            this.basement = basement;
        }
    }

    public FraudSimulator(Config config) {
        this.config = config;
        this.random = new Random(config.seed());
        for (int i = 0; i < config.users(); i++) {
            String id = "u" + i;
            users.add(new User(id, Kind.HONEST, id, random.nextInt(config.basements())));
        }
    }

    /** Runs the whole world and returns the log, in time order. */
    public List<Payment> run() {
        for (long minute = 0; minute < (long) config.days() * MINUTES_PER_DAY; minute += TICK_MINUTES) {
            if (minute % MINUTES_PER_DAY == 0) syncEveryone();
            move();
            pay(minute);
        }
        return log;
    }

    // Once a day, online for a moment: a fresh hold of 200 to 1,000.
    void syncEveryone() {
        for (User u : users) {
            u.seq++;
            u.allowance = money(200 + random.nextInt(801));
            u.spent = BigDecimal.ZERO;
        }
    }

    // A few people walk to another basement each tick.
    void move() {
        for (User u : users) {
            if (random.nextDouble() < 0.02) u.basement = random.nextInt(config.basements());
        }
    }

    void pay(long minute) {
        for (User u : users) {
            if (random.nextDouble() < 0.004) honestPayment(u, minute);
        }
    }

    // 10 to 150, only if it fits in what the hold has left.
    void honestPayment(User u, long minute) {
        BigDecimal amount = money(10 + random.nextInt(141));
        if (u.spent.add(amount).compareTo(u.allowance) > 0) return;
        User to = someoneNear(u);
        if (to == null) return;
        u.spent = u.spent.add(amount);
        record(minute, u.basement, u, to, amount, u.spent, false, Kind.HONEST);
    }

    User someoneNear(User u) {
        for (int tries = 0; tries < 20; tries++) {
            User other = users.get(random.nextInt(users.size()));
            if (other != u && other.basement == u.basement) return other;
        }
        return null;
    }

    void record(long minute, int basement, User from, User to, BigDecimal amount, BigDecimal cumulative, boolean fraud,
                Kind label) {
        log.add(new Payment(nextId++, minute, basement, from.id, to.id, amount, from.seq, cumulative, from.allowance,
                fraud, label, from.group));
    }

    static BigDecimal money(long rupees) {
        return BigDecimal.valueOf(rupees).setScale(2, RoundingMode.UNNECESSARY);
    }
}
