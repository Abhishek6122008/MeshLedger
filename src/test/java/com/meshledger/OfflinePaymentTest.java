package com.meshledger;

import com.meshledger.crypto.Allowance;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.service.AllowanceService;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DeviceService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.support.MovableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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

/** Payments a device signed offline against its hold. */
@SpringBootTest
class OfflinePaymentTest {

    @TestConfiguration
    static class Config {
        @Bean @Primary MovableClock movableClock() { return new MovableClock(); }
    }

    @Autowired private MovableClock clock;
    @Autowired private DeviceService devices;
    @Autowired private AllowanceService allowances;
    @Autowired private HoldRepository holds;
    @Autowired private AccountRepository accounts;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;

    private final KeyPair keys = DeviceKeys.generate();
    private final String device = "alice-" + UUID.randomUUID().toString().substring(0, 8);
    private long seq;

    @BeforeEach
    void syncAHundred() {
        devices.register(device, "alice@demo", DeviceKeys.encode(keys.getPublic()));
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
        clock.reset();
    }

    private PaymentInstruction payment(String amount) {
        PaymentInstruction p = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal(amount), "pin",
                UUID.randomUUID().toString(), clock.millis());
        p.setDeviceId(device);
        p.setHoldSeq(seq);
        p.setDeviceSignature(DeviceKeys.sign(keys.getPrivate(), p.signedText()));
        return p;
    }

    private IngestResult deliver(PaymentInstruction p) throws Exception {
        MeshPacket packet = new MeshPacket();
        packet.setPacketId(UUID.randomUUID().toString());
        packet.setCiphertext(crypto.encrypt(p, serverKey.getPublicKey()));
        return bridge.ingest(packet, "bridge-a", 2);
    }

    private BigDecimal balance(String vpa) { return accounts.findById(vpa).orElseThrow().getBalance(); }

    @Test
    void aSignedPaymentSettlesFromItsHold() throws Exception {
        BigDecimal alice = balance("alice@demo");
        assertEquals(Outcome.SETTLED, deliver(payment("30.00")).outcome());
        assertEquals(alice.subtract(new BigDecimal("30.00")), balance("alice@demo"));
        Hold h = holds.findByDeviceIdAndSeq(device, seq).orElseThrow();
        assertEquals(new BigDecimal("30.00"), h.getUsed());
        assertEquals(new BigDecimal("70.00"), h.remaining());
    }

    // The draft answer to the open question: beyond the allowance, the payment is refused and the receiver loses out.
    @Test
    void beyondTheAllowanceItIsRejectedAndNoMoneyMoves() throws Exception {
        BigDecimal alice = balance("alice@demo"), bob = balance("bob@demo");
        assertEquals(Outcome.SETTLED, deliver(payment("80.00")).outcome());
        IngestResult over = deliver(payment("30.00"));
        assertEquals(Outcome.REJECTED, over.outcome());
        assertEquals(Reason.OVER_ALLOWANCE, over.reason());
        assertNotNull(over.transactionId());
        assertEquals(alice.subtract(new BigDecimal("80.00")), balance("alice@demo"));
        assertEquals(bob.add(new BigDecimal("80.00")), balance("bob@demo"));
    }

    @Test
    void aForgedOrAlteredSignatureIsRefused() throws Exception {
        PaymentInstruction forged = payment("10.00");
        forged.setDeviceSignature(DeviceKeys.sign(DeviceKeys.generate().getPrivate(), forged.signedText()));
        assertEquals(Reason.BAD_SIGNATURE, deliver(forged).reason());

        PaymentInstruction altered = payment("10.00");
        altered.setAmount(new BigDecimal("99.00")); // signed for 10.00
        assertEquals(Reason.BAD_SIGNATURE, deliver(altered).reason());

        PaymentInstruction otherReceiver = payment("10.00");
        otherReceiver.setReceiverVpa("carol@demo");
        assertEquals(Reason.BAD_SIGNATURE, deliver(otherReceiver).reason());
    }

    @Test
    void aHoldTheServerNeverPlacedIsRefused() throws Exception {
        PaymentInstruction p = payment("10.00");
        p.setHoldSeq(seq + 5);
        p.setDeviceSignature(DeviceKeys.sign(keys.getPrivate(), p.signedText()));
        assertEquals(Reason.NO_SUCH_HOLD, deliver(p).reason());
    }

    // Value date, Fineract lesson 9: what counts is when it was signed, not when it arrives.
    @Test
    void signedAfterTheHoldRanOutIsRefused() throws Exception {
        clock.move(Duration.ofHours(25));
        IngestResult r = deliver(payment("10.00"));
        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.SIGNED_OUTSIDE_HOLD, r.reason());
    }

    @Test
    void signedInsideTheHoldButArrivingADayLaterStillSettles() throws Exception {
        PaymentInstruction p = payment("10.00");
        clock.move(Duration.ofHours(30)); // the bridge only now gets signal; a demo packet would be stale by now
        assertEquals(Outcome.SETTLED, deliver(p).outcome());
    }

    @Test
    void aDeviceCantPayFromSomeoneElsesAccount() throws Exception {
        PaymentInstruction p = payment("10.00");
        p.setSenderVpa("carol@demo");
        p.setDeviceSignature(DeviceKeys.sign(keys.getPrivate(), p.signedText()));
        assertEquals(Reason.BAD_SIGNATURE, deliver(p).reason());
    }
}
