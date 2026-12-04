package com.meshledger;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.service.AllowanceService;
import com.meshledger.service.AllowanceService.Synced;
import com.meshledger.service.DeviceService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class SyncTest {

    @Autowired private DeviceService devices;
    @Autowired private AllowanceService allowances;
    @Autowired private HoldRepository holds;
    @Autowired private AccountRepository accounts;
    @Autowired private ServerKeyHolder serverKey;

    private final KeyPair keys = DeviceKeys.generate();
    private final String device = "bob-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void releaseEverything() {
        for (Hold h : holds.findByDeviceIdAndStatus(device, Hold.Status.ACTIVE)) {
            h.release();
            holds.save(h);
        }
    }

    private Synced sync(String amount) {
        long now = System.currentTimeMillis();
        BigDecimal a = new BigDecimal(amount);
        return allowances.sync(device, a, now, DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, a, now)));
    }

    @Test
    void syncPlacesAHoldAndReturnsASnapshotTheServerSigned() {
        devices.register(device, "bob@demo", DeviceKeys.encode(keys.getPublic()));
        Synced s = sync("100.00");
        assertEquals(new BigDecimal("100.00"), s.snapshot().allowance());
        assertEquals(1, s.snapshot().seq());
        assertEquals(DeviceKeys.encode(keys.getPublic()), s.snapshot().devicePublicKey());
        assertTrue(s.snapshot().verify(serverKey.getPublicKey(), s.signature()));

        Allowance bent = new Allowance(device, "bob@demo", s.snapshot().devicePublicKey(), new BigDecimal("1000.00"),
                1, s.snapshot().validUntilMillis());
        assertFalse(bent.verify(serverKey.getPublicKey(), s.signature()), "a raised allowance doesn't verify");

        Hold h = holds.findByDeviceIdAndSeq(device, 1).orElseThrow();
        assertEquals(Hold.Status.ACTIVE, h.getStatus());
        assertEquals(new BigDecimal("100.00"), h.getAmount());
    }

    @Test
    void theNextSyncReleasesThePreviousHold() {
        devices.register(device, "bob@demo", DeviceKeys.encode(keys.getPublic()));
        sync("100.00");
        Synced second = sync("40.00");
        assertEquals(2, second.snapshot().seq());
        assertEquals(Hold.Status.RELEASED, holds.findByDeviceIdAndSeq(device, 1).orElseThrow().getStatus());
        assertEquals(1, holds.findByDeviceIdAndStatus(device, Hold.Status.ACTIVE).size());
    }

    @Test
    void anAllowanceIsCappedAtWhatTheAccountCanSpend() {
        devices.register(device, "bob@demo", DeviceKeys.encode(keys.getPublic()));
        BigDecimal balance = accounts.findById("bob@demo").orElseThrow().getBalance();
        Synced s = sync("99999.00");
        assertEquals(0, balance.compareTo(s.snapshot().allowance()));
    }

    @Test
    void aSyncNotSignedByTheDeviceIsRefused() {
        devices.register(device, "bob@demo", DeviceKeys.encode(keys.getPublic()));
        long now = System.currentTimeMillis();
        BigDecimal a = new BigDecimal("50.00");
        String forged = DeviceKeys.sign(DeviceKeys.generate().getPrivate(), Allowance.syncRequest(device, a, now));
        assertThrows(IllegalArgumentException.class, () -> allowances.sync(device, a, now, forged));
        long stale = now - 10 * 60_000;
        String old = DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, a, stale));
        assertThrows(IllegalArgumentException.class, () -> allowances.sync(device, a, stale, old));
        assertTrue(holds.findByDeviceIdAndStatus(device, Hold.Status.ACTIVE).isEmpty());
    }
}
