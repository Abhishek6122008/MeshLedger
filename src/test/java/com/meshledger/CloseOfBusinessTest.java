package com.meshledger;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.service.AllowanceService;
import com.meshledger.service.CloseOfBusiness;
import com.meshledger.service.DeviceService;
import com.meshledger.support.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Fineract lesson 10: hold expiry, run by moving the business clock instead of waiting a day. */
@SpringBootTest
class CloseOfBusinessTest {

    @TestConfiguration
    static class Config {
        @Bean @Primary MovableClock movableClock() { return new MovableClock(); }
    }

    @Autowired private MovableClock clock;
    @Autowired private DeviceService devices;
    @Autowired private AllowanceService allowances;
    @Autowired private HoldRepository holds;
    @Autowired private CloseOfBusiness cob;

    private final KeyPair keys = DeviceKeys.generate();
    private final String device = "dave-" + UUID.randomUUID().toString().substring(0, 8);

    @AfterEach
    void reset() { clock.reset(); }

    private void sync(String amount) {
        long now = clock.millis();
        BigDecimal a = new BigDecimal(amount);
        allowances.sync(device, a, now, DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, a, now)));
    }

    @Test
    void anExpiredHoldIsReleasedAtCloseOfBusinessAndALiveOneIsNot() {
        devices.register(device, "dave@demo", DeviceKeys.encode(keys.getPublic()));
        sync("50.00");
        BigDecimal reservedBefore = holds.reserved("dave@demo");

        clock.move(Duration.ofHours(23));
        assertEquals(0, cob.run().holdsReleased());
        assertEquals(Hold.Status.ACTIVE, holds.findByDeviceIdAndSeq(device, 1).orElseThrow().getStatus());

        clock.move(Duration.ofHours(2)); // 25 h after the sync: past its 24 h
        CloseOfBusiness.Report report = cob.run();
        assertTrue(report.holdsReleased() >= 1);
        assertTrue(report.books().balanced(), report.books().problems().toString());
        assertEquals(Hold.Status.RELEASED, holds.findByDeviceIdAndSeq(device, 1).orElseThrow().getStatus());
        assertEquals(0, reservedBefore.subtract(new BigDecimal("50.00")).compareTo(holds.reserved("dave@demo")),
                "the money is spendable online again");
    }
}
