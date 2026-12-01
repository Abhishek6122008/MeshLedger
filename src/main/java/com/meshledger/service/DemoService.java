package com.meshledger.service;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.crypto.ServerKeyHolder;
import com.meshledger.model.Account;
import com.meshledger.model.AccountRepository;
import com.meshledger.model.JournalEntry;
import com.meshledger.model.JournalRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

/**
 * Helper service that:
 *   - seeds demo accounts on startup
 *   - simulates "sender phone creates an encrypted packet" flow
 */
@Service
public class DemoService {

    @Autowired private Clock clock;

    private static final Logger log = LoggerFactory.getLogger(DemoService.class);

    @Autowired private AccountRepository accounts;
    @Autowired private JournalRepository journal;
    @Autowired private HybridCryptoService crypto;
    @Autowired private ServerKeyHolder serverKey;

    @PostConstruct
    public void seedAccounts() {
        if (accounts.count() == 0) {
            open("alice@demo", "Alice", "5000.00");
            open("bob@demo",   "Bob",   "1000.00");
            open("carol@demo", "Carol", "2500.00");
            open("dave@demo",  "Dave",  "500.00");
            log.info("Seeded 4 demo accounts");
        }
    }

    // An opening balance is journaled like any movement: it comes from the bank's opening equity.
    private void open(String vpa, String name, String balance) {
        BigDecimal amount = new BigDecimal(balance);
        accounts.save(new Account(vpa, name, amount));
        Instant now = Instant.now(clock);
        journal.save(new JournalEntry(null, JournalEntry.OPENING_EQUITY, JournalEntry.Direction.DEBIT, amount, now));
        journal.save(new JournalEntry(null, vpa, JournalEntry.Direction.CREDIT, amount, now));
    }

    /**
     * Simulates the sender's phone:
     *   1. Build a PaymentInstruction with a fresh nonce + signedAt timestamp.
     *   2. Encrypt with the server's public key (hybrid RSA+AES).
     *   3. Wrap in a MeshPacket with TTL.
     *
     * In a real Android app, this exact code (minus the server-side reference)
     * would run on the phone. The phone would have already cached the server's
     * public key during a previous online session.
     */
    public MeshPacket createPacket(String senderVpa, String receiverVpa,
                                   BigDecimal amount, String pin, int ttl) throws Exception {
        PaymentInstruction instruction = new PaymentInstruction(
                senderVpa,
                receiverVpa,
                amount,
                sha256Hex(pin),
                UUID.randomUUID().toString(),       // nonce — guarantees uniqueness
                Instant.now(clock).toEpochMilli()        // signedAt — for freshness check
        );

        String ciphertext = crypto.encrypt(instruction, serverKey.getPublicKey());

        MeshPacket packet = new MeshPacket();
        packet.setPacketId(UUID.randomUUID().toString());
        packet.setTtl(ttl);
        packet.setCreatedAt(Instant.now(clock).toEpochMilli());
        packet.setCiphertext(ciphertext);
        return packet;
    }

    private String sha256Hex(String input) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] hash = md.digest(input.getBytes());
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
