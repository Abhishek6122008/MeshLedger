package com.meshledger.risk;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.service.AllowanceService;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DeviceService;
import com.meshledger.service.Outcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.security.KeyPair;
import java.time.Clock;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The Day 24 risk check on real ingested payments: which ones open a case, and why. */
@SpringBootTest
class RiskCaseTest {

    @Autowired private Clock clock;
    @Autowired private DeviceService devices;
    @Autowired private AllowanceService allowances;
    @Autowired private HoldRepository holds;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;
    @Autowired private RiskCaseRepository cases;
    @Autowired private RiskService risk;

    private final KeyPair keys = DeviceKeys.generate();
    private final String device = "carol-" + UUID.randomUUID().toString().substring(0, 8);
    private long seq;

    @BeforeEach
    void syncAHundred() {
        devices.register(device, "carol@demo", DeviceKeys.encode(keys.getPublic()));
        long now = clock.millis();
        BigDecimal a = new BigDecimal("100.00");
        seq = allowances.sync(device, a, now, DeviceKeys.sign(keys.getPrivate(), Allowance.syncRequest(device, a, now)))
                .snapshot().seq();
    }

    @AfterEach
    void tidy() {
        for (Hold h : holds.findByDeviceIdAndStatus(device, Hold.Status.ACTIVE)) {
            h.release();
            holds.save(h);
        }
    }

    private IngestResult pay(String amount, String to) throws Exception {
        PaymentInstruction p = new PaymentInstruction("carol@demo", to, new BigDecimal(amount), "pin",
                UUID.randomUUID().toString(), clock.millis());
        p.setDeviceId(device);
        p.setHoldSeq(seq);
        p.setDeviceSignature(DeviceKeys.sign(keys.getPrivate(), p.signedText()));
        MeshPacket packet = new MeshPacket();
        packet.setPacketId(UUID.randomUUID().toString());
        packet.setCiphertext(crypto.encrypt(p, serverKey.getPublicKey()));
        return bridge.ingest(packet, "bridge-r", 1);
    }

    private boolean hasCase(IngestResult r) {
        return cases.findAll().stream().anyMatch(c -> c.getTransactionId().equals(r.transactionId()));
    }

    @Test
    void aSmallPaymentWithinTheHoldOpensNoCase() throws Exception {
        long scored = risk.stats().scored();
        IngestResult r = pay("10.00", "bob@demo");
        assertEquals(Outcome.SETTLED, r.outcome());
        assertFalse(hasCase(r));
        assertEquals(scored + 1, risk.stats().scored());
    }

    // The second half of a double-spend reaches the server as a payment past the hold: refused, and a case.
    @Test
    void aPaymentPastTheHoldIsRefusedAndOpensACase() throws Exception {
        assertEquals(Outcome.SETTLED, pay("80.00", "bob@demo").outcome());
        IngestResult over = pay("80.00", "dave@demo");
        assertEquals(Outcome.REJECTED, over.outcome());
        RiskCase c = cases.findAll().stream().filter(x -> x.getTransactionId().equals(over.transactionId()))
                .findFirst().orElseThrow();
        assertTrue(c.getScore() >= 0.5, "score " + c.getScore());
        assertTrue(c.getReasons().contains("overAllowance"), c.getReasons());
        assertEquals("carol@demo", c.getSenderVpa());
        assertEquals("dave@demo", c.getReceiverVpa());
        assertEquals(RiskService.MODEL, c.getModel());
        assertEquals(RiskCase.Status.OPEN, c.getStatus());
    }

    @Test
    void itAddsLittleTimePerPayment() throws Exception {
        for (int i = 0; i < 20; i++) pay("1.00", "bob@demo");
        RiskService.Stats s = risk.stats();
        assertTrue(s.observed() >= 20);
        assertTrue(s.averageMicros() < 50_000, "average " + s.averageMicros() + " us"); // a loose bound: CI is slow
    }
}
