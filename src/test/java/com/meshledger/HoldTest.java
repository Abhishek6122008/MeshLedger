package com.meshledger;

import com.meshledger.crypto.DeviceKeys;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.DeviceService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Fineract lesson 8: withdrawable = balance − holds. */
@SpringBootTest
class HoldTest {

    @Autowired private DeviceService devices;
    @Autowired private HoldRepository holds;
    @Autowired private AccountRepository accounts;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @Test
    void onlineSpendingCantTouchHeldMoney() throws Exception {
        BigDecimal balance = accounts.findById("carol@demo").orElseThrow().getBalance();
        String device = "carol-" + UUID.randomUUID().toString().substring(0, 8);
        devices.register(device, "carol@demo", DeviceKeys.encode(DeviceKeys.generate().getPublic()));
        BigDecimal held = balance.subtract(new BigDecimal("5.00")); // all but 5.00 reserved
        Hold h = holds.save(new Hold(device, "carol@demo", 1, held, Instant.now(), Instant.now().plus(1, ChronoUnit.DAYS)));

        var tooMuch = bridge.ingest(demo.createPacket("carol@demo", "bob@demo", new BigDecimal("5.01"), "1234", 5), "b", 1);
        assertEquals(Outcome.REJECTED, tooMuch.outcome());
        assertEquals(Reason.INSUFFICIENT_FUNDS, tooMuch.reason());
        assertEquals(balance, accounts.findById("carol@demo").orElseThrow().getBalance(), "a hold doesn't change the balance");

        var fits = bridge.ingest(demo.createPacket("carol@demo", "bob@demo", new BigDecimal("5.00"), "1234", 5), "b", 1);
        assertEquals(Outcome.SETTLED, fits.outcome());

        h.release();
        holds.save(h);
        var afterRelease = bridge.ingest(demo.createPacket("carol@demo", "bob@demo", new BigDecimal("5.01"), "1234", 5), "b", 1);
        assertEquals(Outcome.SETTLED, afterRelease.outcome(), "a released hold frees the money");
    }
}
