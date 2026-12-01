package com.meshledger;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Repeats and duplicates: what a copy of an already-handled payment is told.
 * The single-packet outcomes are in IngestOutcomesTest.
 */
@SpringBootTest
class OutcomesTest {

    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;

    private MeshPacket sealed(PaymentInstruction i) throws Exception {
        MeshPacket p = new MeshPacket();
        p.setPacketId(UUID.randomUUID().toString());
        p.setCiphertext(crypto.encrypt(i, serverKey.getPublicKey()));
        return p;
    }

    private MeshPacket sealed(String from, String to, String amount) throws Exception {
        return sealed(new PaymentInstruction(from, to, new BigDecimal(amount), "pin",
                UUID.randomUUID().toString(), System.currentTimeMillis()));
    }

    // The same payment sealed twice has two ciphertexts, so two fingerprints; the ledger's (sender, nonce) catches it.
    @Test
    void theSamePaymentSealedTwiceMovesMoneyOnce() throws Exception {
        BigDecimal before = accounts.findById("bob@demo").orElseThrow().getBalance();
        PaymentInstruction i = new PaymentInstruction("bob@demo", "carol@demo", new BigDecimal("7.00"), "pin",
                UUID.randomUUID().toString(), System.currentTimeMillis());
        MeshPacket first = sealed(i);
        MeshPacket again = sealed(i);
        assertNotEquals(first.getCiphertext(), again.getCiphertext());

        assertEquals(Outcome.SETTLED, bridge.ingest(first, "bridge-a", 1).outcome());
        assertEquals(Outcome.DUPLICATE, bridge.ingest(again, "bridge-b", 1).outcome());
        assertEquals(before.subtract(new BigDecimal("7.00")), accounts.findById("bob@demo").orElseThrow().getBalance());
    }

    @Test
    void aPaymentWithoutANonceIsInvalid() throws Exception {
        MeshPacket p = sealed(new PaymentInstruction("alice@demo", "bob@demo", new BigDecimal("1.00"), "pin",
                null, System.currentTimeMillis()));
        IngestResult r = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.INVALID_NONCE, r.reason());
    }

    // Fineract lesson 1: the claim remembers its answer, and a duplicate is told what the original got.
    @Test
    void aDuplicateIsToldTheOriginalAnswer() throws Exception {
        MeshPacket p = sealed("alice@demo", "bob@demo", "3.00");
        IngestResult first = bridge.ingest(p, "bridge-a", 1);
        assertEquals(Outcome.SETTLED, first.outcome());
        IngestResult again = bridge.ingest(p, "bridge-b", 1);
        assertEquals(Outcome.DUPLICATE, again.outcome());
        assertEquals(Outcome.SETTLED, again.original());
        assertEquals(first.transactionId(), again.transactionId());

        MeshPacket refused = sealed("alice@demo", "nobody@demo", "3.00");
        assertEquals(Outcome.INVALID, bridge.ingest(refused, "bridge-a", 1).outcome());
        IngestResult dup = bridge.ingest(refused, "bridge-b", 1);
        assertEquals(Outcome.DUPLICATE, dup.outcome());
        assertEquals(Outcome.INVALID, dup.original());
        assertEquals(Reason.UNKNOWN_ACCOUNT, dup.reason());
    }
}
