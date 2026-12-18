package com.meshledger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;

/** Local review signals only. Bridge names and claimed signing times are untrusted. */
@Component
class BridgeAlerts {
    private static final Logger log = LoggerFactory.getLogger(BridgeAlerts.class);
    enum Signal { INVALID, DELAYED }
    private record Key(String bridge, Signal signal) {}
    private final LinkedHashMap<Key, ArrayDeque<Long>> windows = new LinkedHashMap<>(64, .75f, true);

    void arrival(String bridge, long now, long signedAt) {
        if (signedAt <= now - 3_600_000L) record(bridge, Signal.DELAYED, now);
    }

    // Keep the latest five observations. Alert once until the rolling count falls below five.
    synchronized boolean record(String bridge, Signal signal, long now) {
        if (bridge == null || bridge.length() > 128 || bridge.isBlank()) return false;
        var times = windows.computeIfAbsent(new Key(bridge, signal), ignored -> new ArrayDeque<>());
        if (windows.size() > 4096) windows.remove(windows.keySet().iterator().next());
        while (!times.isEmpty() && times.peekFirst() <= now - 60_000) times.removeFirst();
        boolean crossing = times.size() == 4;
        if (times.size() == 5) times.removeFirst();
        times.addLast(now);
        if (crossing) log.warn("Bridge {} recorded five {} packets in 60 seconds",
                bridge.replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]", "_"), signal);
        return crossing;
    }
}
