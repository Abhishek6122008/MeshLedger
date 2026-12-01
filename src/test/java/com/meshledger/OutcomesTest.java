package com.meshledger;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Every genuine packet gets a clear outcome; none ends as internal_error. */
@SpringBootTest
class OutcomesTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;

    private MeshPacket sealed(String from, String to, String amount) throws Exception {
        PaymentInstruction i = new PaymentInstruction(from, to, new BigDecimal(amount), "pin",
                UUID.randomUUID().toString(), System.currentTimeMillis());
        MeshPacket p = new MeshPacket();
        p.setPacketId(UUID.randomUUID().toString());
        p.setCiphertext(crypto.encrypt(i, serverKey.getPublicKey()));
        return p;
    }

    @Test
    void notEnoughMoneyIsRejectedAndRecorded() throws Exception {
        BigDecimal before = accounts.findById("dave@demo").orElseThrow().getBalance();
        IngestResult r = bridge.ingest(demo.createPacket("dave@demo", "alice@demo",
                before.add(new BigDecimal("1.00")), "1234", 5), "bridge-a", 1);
        assertEquals("REJECTED", r.outcome());
        assertEquals("insufficient_funds", r.reason());
        assertNotNull(r.transactionId(), "the refusal is in the ledger");
        assertEquals(before, accounts.findById("dave@demo").orElseThrow().getBalance());
    }

    @Test
    void anUnknownAccountIsRejectedNotAnInternalError() throws Exception {
        IngestResult r = bridge.ingest(sealed("alice@demo", "nobody@demo", "5.00"), "bridge-a", 1);
        assertEquals("REJECTED", r.outcome());
        assertEquals("unknown_account", r.reason());
        r = bridge.ingest(sealed("nobody@demo", "alice@demo", "5.00"), "bridge-a", 1);
        assertEquals("unknown_account", r.reason());
    }

    @Test
    void aZeroOrNegativeAmountIsRejected() throws Exception {
        assertEquals("invalid_amount", bridge.ingest(sealed("alice@demo", "bob@demo", "0.00"), "b", 1).reason());
        assertEquals("invalid_amount", bridge.ingest(sealed("alice@demo", "bob@demo", "-5.00"), "b", 1).reason());
    }

    @Test
    void aRejectedPacketDeliveredAgainIsADuplicate() throws Exception {
        MeshPacket p = sealed("alice@demo", "nobody@demo", "5.00");
        assertEquals("REJECTED", bridge.ingest(p, "bridge-a", 1).outcome());
        assertEquals("DUPLICATE_DROPPED", bridge.ingest(p, "bridge-b", 1).outcome());
    }

    // The same payment sealed twice has two ciphertexts, so two fingerprints; the ledger's (sender, nonce) catches it.
    @Test
    void theSamePaymentSealedTwiceMovesMoneyOnce() throws Exception {
        BigDecimal before = accounts.findById("bob@demo").orElseThrow().getBalance();
        PaymentInstruction i = new PaymentInstruction("bob@demo", "carol@demo", new BigDecimal("7.00"), "pin",
                UUID.randomUUID().toString(), System.currentTimeMillis());
        MeshPacket first = new MeshPacket();
        first.setCiphertext(crypto.encrypt(i, serverKey.getPublicKey()));
        MeshPacket again = new MeshPacket();
        again.setCiphertext(crypto.encrypt(i, serverKey.getPublicKey()));
        assertNotEquals(first.getCiphertext(), again.getCiphertext());

        assertEquals("SETTLED", bridge.ingest(first, "bridge-a", 1).outcome());
        assertEquals("DUPLICATE_DROPPED", bridge.ingest(again, "bridge-b", 1).outcome());
        assertEquals(before.subtract(new BigDecimal("7.00")), accounts.findById("bob@demo").orElseThrow().getBalance());
    }

    @Test
    void aPaymentWithoutANonceIsRejected() throws Exception {
        PaymentInstruction i = new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal("1.00"), "pin",
                null, System.currentTimeMillis());
        MeshPacket p = new MeshPacket();
        p.setCiphertext(crypto.encrypt(i, serverKey.getPublicKey()));
        assertEquals("invalid_nonce", bridge.ingest(p, "bridge-a", 1).reason());
    }

    // Fineract lesson 1: the claim remembers its answer, and a duplicate is told what the original got.
    @Test
    void aDuplicateIsToldTheOriginalAnswer() throws Exception {
        MeshPacket p = sealed("alice@demo", "bob@demo", "3.00");
        IngestResult first = bridge.ingest(p, "bridge-a", 1);
        assertEquals("SETTLED", first.outcome());
        IngestResult again = bridge.ingest(p, "bridge-b", 1);
        assertEquals("DUPLICATE_DROPPED", again.outcome());
        assertEquals("SETTLED", again.reason());
        assertEquals(first.transactionId(), again.transactionId());

        MeshPacket refused = sealed("alice@demo", "nobody@demo", "3.00");
        bridge.ingest(refused, "bridge-a", 1);
        assertEquals("REJECTED: unknown_account", bridge.ingest(refused, "bridge-b", 1).reason());
    }
}
