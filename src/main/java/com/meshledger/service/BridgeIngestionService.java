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
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;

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

    @Autowired private Clock clock;

    private static final Logger log = LoggerFactory.getLogger(BridgeIngestionService.class);

    @Autowired private HybridCryptoService crypto;
    @Autowired private IdempotencyStore idempotency;
    @Autowired private SettlementService settlement;

    @Value("${upi.mesh.packet-max-age-seconds:86400}")
    private long maxAgeSeconds;

    @Value("${upi.mesh.settle-attempts:3}")
    private int settleAttempts;

    @Value("${upi.mesh.settle-retry-pause-ms:20}")
    private long retryPauseMillis;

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
                return IngestResult.duplicateOf(packetHash, idempotency.answer(packetHash));
            }

            IngestResult result;
            try {
                result = process(sealed, packetHash, bridgeNodeId, hopCount);
            } catch (RuntimeException e) {
                // No answer to keep: let the next copy of this packet try again now, not after the lease.
                log.error("Packet {} failed, claim released: {}", packetHash.substring(0, 12) + "...", e.getMessage(), e);
                idempotency.release(packetHash);
                return IngestResult.invalid(packetHash, Reason.INTERNAL_ERROR);
            }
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
            return IngestResult.invalid("?", Reason.INTERNAL_ERROR);
        }
    }

    // Everything after a won claim. Every return here is final, so its answer is recorded for duplicates.
    private IngestResult process(byte[] sealed, String packetHash, String bridgeNodeId, int hopCount) {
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
        long ageSeconds = (Instant.now(clock).toEpochMilli() - instruction.getSignedAt()) / 1000;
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
            tx = settleWithRetry(instruction, packetHash, bridgeNodeId, hopCount);
        } catch (SettlementService.AlreadyBooked | DataIntegrityViolationException e) {
            // The ledger's unique keys are the last line: the same payment sealed again, or one racing it.
            log.info("Packet {} is already in the ledger", packetHash.substring(0, 12) + "...");
            return new IngestResult(Outcome.DUPLICATE, packetHash, Reason.ALREADY_IN_LEDGER, null, null);
        } catch (InvalidPaymentException e) {
            log.warn("Packet {} refused: {}", packetHash.substring(0, 12) + "...", e.getMessage());
            return IngestResult.invalid(packetHash, e.reason());
        }
        if (tx.getStatus() == Transaction.Status.REJECTED) {
            return IngestResult.rejected(packetHash, Reason.INSUFFICIENT_FUNDS, tx);
        }
        return IngestResult.settled(packetHash, tx);
    }

    /**
     * The answer for one delivered copy. For a {@link Outcome#DUPLICATE}, {@code original} is what the first copy got
     * (with its reason and ledger id), or null with reason {@link Reason#IN_PROGRESS} while it is still being handled.
     */
    /**
     * Fineract lesson 2: when two writes collide (a version conflict, a lock
     * that timed out, a deadlock the database broke), try again a few times,
     * each in a fresh transaction (settle is @Transactional, so every call is
     * one), with a growing pause. Past the last attempt the exception goes up
     * and the claim is released, so the packet can come back.
     */
    private Transaction settleWithRetry(PaymentInstruction instruction, String packetHash,
                                        String bridgeNodeId, int hopCount) {
        for (int attempt = 1; ; attempt++) {
            try {
                return settlement.settle(instruction, packetHash, bridgeNodeId, hopCount);
            } catch (OptimisticLockingFailureException | PessimisticLockingFailureException e) {
                if (attempt >= settleAttempts) throw e;
                log.info("Packet {} collided with another payment (attempt {} of {}), retrying: {}",
                        packetHash.substring(0, 12) + "...", attempt, settleAttempts, e.getClass().getSimpleName());
                try {
                    Thread.sleep(retryPauseMillis << (attempt - 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    public record IngestResult(Outcome outcome, String packetHash, Reason reason, Long transactionId, Outcome original) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult(Outcome.SETTLED, hash, null, tx.getId(), null);
        }
        public static IngestResult rejected(String hash, Reason reason, Transaction tx) {
            return new IngestResult(Outcome.REJECTED, hash, reason, tx.getId(), null);
        }
        public static IngestResult duplicate(String hash) {
            return new IngestResult(Outcome.DUPLICATE, hash, null, null, null);
        }
        public static IngestResult invalid(String hash, Reason reason) {
            return new IngestResult(Outcome.INVALID, hash, reason, null, null);
        }

        /** A duplicate, told what the original got, from the answer its claim recorded (null: still in progress). */
        public static IngestResult duplicateOf(String hash, String answer) {
            if (answer == null) return new IngestResult(Outcome.DUPLICATE, hash, Reason.IN_PROGRESS, null, null);
            String[] parts = answer.split("\\|", -1);
            Reason reason = parts[1].isEmpty() ? null : Reason.valueOf(parts[1]);
            Long tx = parts[2].isEmpty() ? null : Long.valueOf(parts[2]);
            return new IngestResult(Outcome.DUPLICATE, hash, reason, tx, Outcome.valueOf(parts[0]));
        }

        /** outcome|reason|transactionId, the form the claim store keeps. */
        String toAnswer() {
            return outcome + "|" + (reason == null ? "" : reason) + "|" + (transactionId == null ? "" : transactionId);
        }
    }
}
