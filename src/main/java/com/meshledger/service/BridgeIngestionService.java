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

/**
 * Orchestrates the full server-side pipeline for one inbound packet from a
 * bridge node:
 *
 *   1. Decode the ciphertext (canonical Base64 only) and hash the bytes.
 *   2. Try to claim that hash via the idempotency cache.
 *      - If already claimed: this is a duplicate. Drop it.
 *   3. Decrypt the ciphertext with the server's private key.
 *      - If decryption fails: tampered or junk. Reject.
 *   4. Check freshness — reject if signedAt is too old (replay protection).
 *   5. Hand off to SettlementService for the actual debit/credit.
 */
@Service
public class BridgeIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BridgeIngestionService.class);

    @Autowired private HybridCryptoService crypto;
    @Autowired private IdempotencyService idempotency;
    @Autowired private SettlementService settlement;
    @Autowired private Clock clock;

    @Value("${upi.mesh.packet-max-age-seconds:86400}")
    private long maxAgeSeconds;

    public IngestResult ingest(MeshPacket packet, String bridgeNodeId, int hopCount) {
        try {
            byte[] sealed;
            try {
                sealed = crypto.decodeCanonical(packet.getCiphertext());
            } catch (IllegalArgumentException e) {
                log.warn("Packet from bridge {} refused: {}", bridgeNodeId, e.getMessage());
                return IngestResult.invalid(null, Reason.BAD_ENCODING);
            }
            String packetHash = crypto.fingerprint(sealed);

            // ---- Idempotency gate ----
            if (!idempotency.claim(packetHash)) {
                log.info("DUPLICATE packet {} from bridge {} — dropped",
                        packetHash.substring(0, 12) + "...", bridgeNodeId);
                return IngestResult.duplicate(packetHash);
            }

            // ---- Decrypt ----
            PaymentInstruction instruction;
            try {
                instruction = crypto.decrypt(sealed);
            } catch (Exception e) {
                log.warn("Decryption failed for packet {}: {}",
                        packetHash.substring(0, 12) + "...", e.getMessage());
                return IngestResult.invalid(packetHash, Reason.DECRYPTION_FAILED);
            }

            // ---- Freshness check (replay protection) ----
            long ageSeconds = (clock.millis() - instruction.getSignedAt()) / 1000;
            if (ageSeconds > maxAgeSeconds) {
                log.warn("Packet {} too old ({}s), rejected",
                        packetHash.substring(0, 12) + "...", ageSeconds);
                return IngestResult.invalid(packetHash, Reason.STALE_PACKET);
            }
            if (ageSeconds < -300) { // small clock-skew tolerance
                return IngestResult.invalid(packetHash, Reason.FUTURE_DATED);
            }

            // ---- Settle ----
            Transaction tx;
            try {
                tx = settlement.settle(instruction, packetHash, bridgeNodeId, hopCount);
            } catch (InvalidPaymentException e) {
                log.warn("Packet {} refused: {}", packetHash.substring(0, 12) + "...", e.getMessage());
                return IngestResult.invalid(packetHash, e.reason());
            } catch (DataIntegrityViolationException e) {
                // The ledger's unique keys are the last line: the whole settlement rolled back.
                log.info("Packet {} is already in the ledger", packetHash.substring(0, 12) + "...");
                return new IngestResult(Outcome.DUPLICATE, packetHash, Reason.ALREADY_IN_LEDGER, null);
            }
            if (tx.getStatus() == Transaction.Status.REJECTED) {
                return IngestResult.rejected(packetHash, Reason.INSUFFICIENT_FUNDS, tx);
            }
            return IngestResult.settled(packetHash, tx);

        } catch (Exception e) {
            log.error("Ingestion error: {}", e.getMessage(), e);
            return IngestResult.invalid("?", Reason.INTERNAL_ERROR);
        }
    }

    public record IngestResult(Outcome outcome, String packetHash, Reason reason, Long transactionId) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult(Outcome.SETTLED, hash, null, tx.getId());
        }
        public static IngestResult rejected(String hash, Reason reason, Transaction tx) {
            return new IngestResult(Outcome.REJECTED, hash, reason, tx.getId());
        }
        public static IngestResult duplicate(String hash) {
            return new IngestResult(Outcome.DUPLICATE, hash, null, null);
        }
        public static IngestResult invalid(String hash, Reason reason) {
            return new IngestResult(Outcome.INVALID, hash, reason, null);
        }
    }
}
