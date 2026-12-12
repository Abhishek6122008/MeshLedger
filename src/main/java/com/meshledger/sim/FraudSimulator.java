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

    /**
     * {@code doubleSpendPieces}: how many payments a double-spender splits each half of the double-spend into. 1 (the
     * default) is one payment of 80% of the allowance per basement, which no honest user makes, so it is easy to spot;
     * 6 spends the same in six honest-sized payments per basement (Day 27's harder world).
     */
    public record Config(long seed, int users, int basements, int days, double overspenders, double doubleSpenders,
                         int rings, int ringSize, int doubleSpendPieces) {
        public Config(long seed, int users, int basements, int days, double overspenders, double doubleSpenders,
                      int rings, int ringSize) {
            this(seed, users, basements, days, overspenders, doubleSpenders, rings, ringSize, 1);
        }

        public Config withDoubleSpendPieces(int pieces) {
            return new Config(seed, users, basements, days, overspenders, doubleSpenders, rings, ringSize, pieces);
        }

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
    // Who is in each basement right now, rebuilt after everyone moves.
    List<List<User>> present = new ArrayList<>();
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
        int over = (int) Math.round(config.users() * config.overspenders());
        int doubles = (int) Math.round(config.users() * config.doubleSpenders());
        int mules = config.rings() * config.ringSize();
        if (over + doubles + mules > config.users()) throw new IllegalArgumentException("more fraudsters than users");
        for (int i = 0; i < config.users(); i++) {
            String id = "u" + i;
            Kind kind = i < over ? Kind.OVERSPENDER : i < over + doubles ? Kind.DOUBLE_SPENDER
                    : i < over + doubles + mules ? Kind.MULE : Kind.HONEST;
            String group = kind == Kind.MULE ? "ring-" + (i - over - doubles) / config.ringSize() : id;
            users.add(new User(id, kind, group, random.nextInt(config.basements())));
        }
        // A ring starts, and stays, together: its members can only pay each other offline in one basement.
        for (int r = 0; r < config.rings(); r++) {
            int home = random.nextInt(config.basements());
            for (User u : ring(r)) u.basement = home;
        }
    }

    List<User> ring(int r) {
        int first = (int) Math.round(config.users() * config.overspenders())
                + (int) Math.round(config.users() * config.doubleSpenders()) + r * config.ringSize();
        return users.subList(first, first + config.ringSize());
    }

    /** Runs the whole world and returns the log, in time order. */
    public List<Payment> run() {
        for (long minute = 0; minute < (long) config.days() * MINUTES_PER_DAY; minute += TICK_MINUTES) {
            if (minute % MINUTES_PER_DAY == 0) syncEveryone();
            move();
            index();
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

    // A few people walk to another basement each tick; a ring walks together.
    void move() {
        for (User u : users) {
            if (u.kind != Kind.MULE && random.nextDouble() < 0.02) u.basement = random.nextInt(config.basements());
        }
        for (int r = 0; r < config.rings(); r++) {
            if (random.nextDouble() < 0.02) {
                int to = random.nextInt(config.basements());
                for (User u : ring(r)) u.basement = to;
            }
        }
    }

    void index() {
        present = new ArrayList<>(config.basements());
        for (int b = 0; b < config.basements(); b++) present.add(new ArrayList<>());
        for (User u : users) present.get(u.basement).add(u);
    }

    void pay(long minute) {
        for (User u : users) {
            switch (u.kind) {
                case HONEST -> { if (random.nextDouble() < 0.004) honestPayment(u, minute); }
                case OVERSPENDER -> {
                    if (random.nextDouble() < 0.004) {
                        if (random.nextDouble() < 0.3) overspend(u, minute);
                        else honestPayment(u, minute);
                    }
                }
                case DOUBLE_SPENDER -> {
                    if (minute % MINUTES_PER_DAY == 6 * 60) doubleSpend(u, minute); // once a day, at 06:00
                    else if (random.nextDouble() < 0.002) honestPayment(u, minute);
                }
                case MULE -> { } // rings move money all at once, below
            }
        }
        for (int r = 0; r < config.rings(); r++) {
            if (random.nextDouble() < 0.005) ringRound(r, minute);
        }
    }

    // Pays past what the hold has left: the spend tag's running total goes over the allowance.
    void overspend(User u, long minute) {
        User to = someoneNear(u);
        if (to == null) return;
        BigDecimal left = u.allowance.subtract(u.spent);
        BigDecimal amount = left.max(BigDecimal.ZERO).add(money(50 + random.nextInt(251)));
        u.spent = u.spent.add(amount);
        record(minute, u.basement, u, to, amount, u.spent, true, Kind.OVERSPENDER);
    }

    // Spends most of the allowance in one basement, walks to a basement nobody here touches, and spends the same range
    // of it again: the second payment's spend tag claims the same running total as the first.
    // With doubleSpendPieces above 1, each half is that many payments of an equal share, to anyone nearby.
    void doubleSpend(User u, long minute) {
        int pieces = config.doubleSpendPieces();
        BigDecimal total = u.allowance.multiply(new BigDecimal("0.8")).setScale(0, RoundingMode.DOWN).setScale(2);
        BigDecimal amount = pieces == 1 ? total : total.divide(BigDecimal.valueOf(pieces), 2, RoundingMode.DOWN);
        BigDecimal from = u.spent;
        for (int i = 0; i < pieces; i++) {
            User first = someoneNear(u);
            if (first == null) return;
            u.spent = u.spent.add(amount);
            record(minute, u.basement, u, first, amount, u.spent, false, Kind.DOUBLE_SPENDER);
        }
        int away = u.basement;
        while (away == u.basement) away = random.nextInt(config.basements());
        u.basement = away;
        // Same tick: the two basements never touch, so when it happens in between changes nothing anyone can see,
        // and the log stays in time order. The second half's tags claim the same range of the hold as the first's.
        BigDecimal claimed = from;
        for (int i = 0; i < pieces; i++) {
            User second = someoneNear(u);
            if (second == null) return;
            claimed = claimed.add(amount);
            record(minute, u.basement, u, second, amount, claimed, true, Kind.DOUBLE_SPENDER);
        }
    }

    // Each member pays the next a just-under-limit amount, round the circle, so money ends where it started.
    void ringRound(int r, long minute) {
        List<User> members = ring(r);
        BigDecimal amount = money(900 + random.nextInt(91));
        for (int i = 0; i < members.size(); i++) {
            User from = members.get(i), to = members.get((i + 1) % members.size());
            from.spent = from.spent.add(amount);
            record(minute, from.basement, from, to, amount, from.spent, true, Kind.MULE);
        }
    }

    // 10 to 150, only if it fits in what the hold has left. Anyone's ordinary payment, not only honest users'.
    void honestPayment(User u, long minute) {
        BigDecimal amount = money(10 + random.nextInt(141));
        if (u.spent.add(amount).compareTo(u.allowance) > 0) return;
        User to = someoneNear(u);
        if (to == null) return;
        u.spent = u.spent.add(amount);
        record(minute, u.basement, u, to, amount, u.spent, false, Kind.HONEST);
    }

    // Someone else in the same basement, or null if the sender is alone there. A double-spender who walks off
    // mid-tick isn't in the index of the basement it walked to; it can still pay whoever is there.
    User someoneNear(User u) {
        List<User> here = present.get(u.basement);
        if (here.isEmpty() || (here.size() == 1 && here.get(0) == u)) return null;
        User other;
        do other = here.get(random.nextInt(here.size())); while (other == u);
        return other;
    }

    // The kind on each line is the sender's; fraud marks this payment, not the person: an overspender's in-limit
    // payments and a double-spender's first payment of the pair are honest.
    void record(long minute, int basement, User from, User to, BigDecimal amount, BigDecimal cumulative, boolean fraud,
                Kind label) {
        log.add(new Payment(nextId++, minute, basement, from.id, to.id, amount, from.seq, cumulative, from.allowance,
                fraud, from.kind, from.group));
    }

    static BigDecimal money(long rupees) {
        return BigDecimal.valueOf(rupees).setScale(2, RoundingMode.UNNECESSARY);
    }
}
