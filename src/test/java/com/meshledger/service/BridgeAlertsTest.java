package com.meshledger.service;

import org.junit.jupiter.api.Test;

import static com.meshledger.service.BridgeAlerts.Signal.*;
import static org.junit.jupiter.api.Assertions.*;

class BridgeAlertsTest {
    private final BridgeAlerts alerts = new BridgeAlerts();

    @Test void isolatesBridgesAndSignalsAndRearmsAfterQuietPeriod() {
        for (int i = 0; i < 4; i++) assertFalse(alerts.record("a", INVALID, i));
        assertFalse(alerts.record("b", INVALID, 4));
        assertFalse(alerts.record("a", DELAYED, 4));
        assertTrue(alerts.record("a", INVALID, 5));
        assertFalse(alerts.record("a", INVALID, 6));
        for (int i = 0; i < 4; i++) assertFalse(alerts.record("a", INVALID, 60006));
        assertTrue(alerts.record("a", INVALID, 60006));
    }

    @Test void countsOnlyDelaysOfAtLeastOneHour() {
        alerts.arrival("a", 3600000, 1);
        for (int i = 0; i < 4; i++) alerts.arrival("a", 3600000, 0);
        assertTrue(alerts.record("a", DELAYED, 3600000));
    }

    @Test void evictsLeastRecentWindow() {
        for (int i = 0; i < 4; i++) alerts.record("a", INVALID, i);
        for (int i = 0; i < 4096; i++) alerts.record("b" + i, INVALID, 5);
        assertFalse(alerts.record("a", INVALID, 6));
    }
}
