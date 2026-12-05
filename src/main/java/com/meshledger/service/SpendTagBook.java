package com.meshledger.service;

import com.meshledger.crypto.SpendTag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What one phone has seen of other people's spending: every valid spend tag that passed through it, by sender and
 * hold, and the senders whose tags overlap (the same allowance spent twice). It only knows what reached it: two
 * basements whose phones never meet can't see each other's tags.
 */
public final class SpendTagBook {

    public record Conflict(SpendTag first, SpendTag second) {}

    private final Map<String, List<SpendTag>> byHold = new HashMap<>();
    private final Map<String, Conflict> flagged = new ConcurrentHashMap<>();

    /** Records a tag; invalid ones (not signed by their device, or nonsense) are ignored, so they can't frame anyone. */
    public synchronized void see(SpendTag tag) {
        if (!tag.valid()) return;
        List<SpendTag> seen = byHold.computeIfAbsent(tag.pseudonym() + "#" + tag.seq(), k -> new ArrayList<>());
        for (SpendTag earlier : seen) {
            if (earlier.conflictsWith(tag)) flagged.putIfAbsent(tag.pseudonym(), new Conflict(earlier, tag));
        }
        seen.add(tag);
    }

    /** True once this phone has seen the sender spend one allowance twice. */
    public boolean flagged(String pseudonym) {
        return flagged.containsKey(pseudonym);
    }

    /** The evidence: the first two overlapping tags seen from each flagged sender. */
    public Map<String, Conflict> conflicts() {
        return Map.copyOf(flagged);
    }

    public Set<String> flaggedSenders() {
        return Set.copyOf(flagged.keySet());
    }

    public synchronized void clear() {
        byHold.clear();
        flagged.clear();
    }
}
