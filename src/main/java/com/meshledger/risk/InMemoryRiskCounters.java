package com.meshledger.risk;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * The counters in this server's memory, for one server and for tests. Each person's events are kept by signing time
 * for {@link #RETAIN} behind the newest one, so a late arrival still lands in the right place; older ones are dropped,
 * as WINCR's RETAIN drops them. Counts of earlier payments the other way and of flagged payments are kept for good.
 */
public final class InMemoryRiskCounters implements RiskCounters {

    /** How far behind a person's newest payment the counters still look: a day, plus a day for stragglers. */
    static final long RETAIN = 2 * DAY;

    private final Map<String, NavigableMap<Long, List<String>>> sent = new HashMap<>(), received = new HashMap<>();
    private final Map<String, Integer> pairs = new HashMap<>(), flags = new HashMap<>();

    @Override
    public synchronized Seen see(Event e) {
        long t = e.signedAtMillis();
        NavigableMap<Long, List<String>> out = sent.computeIfAbsent(e.sender(), k -> new TreeMap<>());
        NavigableMap<Long, List<String>> in = received.computeIfAbsent(e.receiver(), k -> new TreeMap<>());
        int lastHour = 0;
        for (List<String> at : out.subMap(t - HOUR, true, t, false).values()) lastHour += at.size();
        Set<String> places = new HashSet<>(), payees = new HashSet<>(), payers = new HashSet<>();
        for (List<String> at : out.subMap(t - DAY, true, t, false).values()) {
            for (String v : at) {
                String[] placeAndPayee = v.split("\u0000", 2);
                places.add(placeAndPayee[0]);
                payees.add(placeAndPayee[1]);
            }
        }
        places.remove(e.place());
        for (List<String> at : in.subMap(t - DAY, true, t, false).values()) payers.addAll(at);
        Seen seen = new Seen(lastHour, places.size(), payees.size(), payers.size(),
                pairs.getOrDefault(e.receiver() + "\u0000" + e.sender(), 0), flags.getOrDefault(e.sender(), 0));

        out.computeIfAbsent(t, k -> new ArrayList<>()).add(e.place() + "\u0000" + e.receiver());
        in.computeIfAbsent(t, k -> new ArrayList<>()).add(e.sender());
        trim(out);
        trim(in);
        pairs.merge(e.sender() + "\u0000" + e.receiver(), 1, Integer::sum);
        if (e.flagged()) flags.merge(e.sender(), 1, Integer::sum);
        return seen;
    }

    private static void trim(NavigableMap<Long, List<String>> events) {
        events.headMap(events.lastKey() - RETAIN, false).clear();
    }
}
