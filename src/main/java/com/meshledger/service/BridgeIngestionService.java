package com.meshledger.service;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.model.Transaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;

/**
 * Orchestrates the full server-side pipeline for one inbound packet from a
 * bridge node:
 *
 *   1. Hash the ciphertext's bytes (refusing non-canonical Base64).
 *   2. Try to claim that hash via the idempotency cache.
 *      - If already claimed: this is a duplicate. Drop it.
 *   3. Decrypt the ciphertext with the server's private key.
 *      - If decryption fails: tampered or junk. Reject.
 *   4. Check freshness — reject if signedAt is too old (replay protection).
 *   5. Hand off to SettlementService for the actual debit/credit.
 */
@Service
public class BridgeIngestionService {

    @Autowired private Clock clock;

    private static final Logger log = LoggerFactory.getLogger(BridgeIngestionService.class);

    @Autowired private HybridCryptoService crypto;
    @Autowired private IdempotencyStore idempotency;
    @Autowired private SettlementService settlement;

    @Value("${upi.mesh.packet-max-age-seconds:86400}")
    private long maxAgeSeconds;

    public IngestResult ingest(MeshPacket packet, String bridgeNodeId, int hopCount) {
        try {
            String packetHash;
            try {
                packetHash = crypto.hashCiphertext(packet.getCiphertext());
            } catch (HybridCryptoService.NonCanonicalEncodingException e) {
                log.warn("Packet from bridge {} refused: {}", bridgeNodeId, e.getMessage());
                return IngestResult.invalid("?", "bad_encoding");
            }

            // ---- Idempotency gate ----
            if (!idempotency.claim(packetHash)) {
                log.info("DUPLICATE packet {} from bridge {} — dropped",
                        packetHash.substring(0, 12) + "...", bridgeNodeId);
                return IngestResult.duplicateOf(packetHash, idempotency.answer(packetHash));
            }

            IngestResult result = process(packet, packetHash, bridgeNodeId, hopCount);
            try {
                idempotency.record(packetHash, result.toAnswer());
            } catch (RuntimeException e) {
                // The payment's fate is already decided; losing the note only means duplicates hear IN_PROGRESS.
                log.warn("Could not record the answer for packet {}: {}",
                        packetHash.substring(0, 12) + "...", e.getMessage());
            }
            return result;

        } catch (Exception e) {
            log.error("Ingestion error: {}", e.getMessage(), e);
            return IngestResult.invalid("?", "internal_error: " + e.getMessage());
        }
    }

    // Everything after a won claim. Every return here is final, so its answer is recorded for duplicates.
    private IngestResult process(MeshPacket packet, String packetHash, String bridgeNodeId, int hopCount) {
        // ---- Decrypt ----
        PaymentInstruction instruction;
        try {
            instruction = crypto.decrypt(packet.getCiphertext());
        } catch (Exception e) {
            log.warn("Decryption failed for packet {}: {}",
                    packetHash.substring(0, 12) + "...", e.getMessage());
            return IngestResult.invalid(packetHash, "decryption_failed");
        }

        // ---- Freshness check (replay protection) ----
        long ageSeconds = (Instant.now(clock).toEpochMilli() - instruction.getSignedAt()) / 1000;
        if (ageSeconds > maxAgeSeconds) {
            log.warn("Packet {} too old ({}s), rejected",
                    packetHash.substring(0, 12) + "...", ageSeconds);
            return IngestResult.invalid(packetHash, "stale_packet");
        }
        if (ageSeconds < -300) { // small clock-skew tolerance
            return IngestResult.invalid(packetHash, "future_dated");
        }

        // ---- Settle ----
        Transaction tx;
        try {
            tx = settlement.settle(instruction, packetHash, bridgeNodeId, hopCount);
        } catch (SettlementService.AlreadyBooked | DataIntegrityViolationException e) {
            // Same (sender, nonce) as a booked payment: the same payment sealed again, or one racing it.
            log.info("Packet {} repeats a booked payment — dropped", packetHash.substring(0, 12) + "...");
            return IngestResult.duplicate(packetHash);
        } catch (SettlementService.Refused e) {
            log.warn("Packet {} refused: {}", packetHash.substring(0, 12) + "...", e.getMessage());
            return IngestResult.rejected(packetHash, e.reason(), null);
        }
        if (tx.getStatus() == Transaction.Status.REJECTED) {
            return IngestResult.rejected(packetHash, "insufficient_funds", tx.getId());
        }
        return IngestResult.settled(packetHash, tx);
    }

    public record IngestResult(String outcome, String packetHash, String reason, Long transactionId) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult("SETTLED", hash, null, tx.getId());
        }
        /** The packet was genuine but the ledger said no; the claim stays, so a retry gets the same answer. */
        public static IngestResult rejected(String hash, String reason, Long transactionId) {
            return new IngestResult("REJECTED", hash, reason, transactionId);
        }
        public static IngestResult duplicate(String hash) {
            return new IngestResult("DUPLICATE_DROPPED", hash, null, null);
        }

        /**
         * A duplicate, told what the original got: reason is its outcome (and
         * reason), transactionId its ledger row. With no answer yet, the
         * original is still being processed: reason is IN_PROGRESS.
         */
        public static IngestResult duplicateOf(String hash, String answer) {
            if (answer == null) return new IngestResult("DUPLICATE_DROPPED", hash, "IN_PROGRESS", null);
            String[] parts = answer.split("\\|", -1);
            String original = parts[1].isEmpty() ? parts[0] : parts[0] + ": " + parts[1];
            Long tx = parts[2].isEmpty() ? null : Long.valueOf(parts[2]);
            return new IngestResult("DUPLICATE_DROPPED", hash, original, tx);
        }

        /** outcome|reason|transactionId, the form the claim store keeps. */
        String toAnswer() {
            return outcome + "|" + (reason == null ? "" : reason) + "|" + (transactionId == null ? "" : transactionId);
        }
        public static IngestResult invalid(String hash, String reason) {
            return new IngestResult("INVALID", hash, reason, null);
        }
    }
}
