package com.meshledger.service;

import com.meshledger.crypto.HybridCryptoService;
import com.meshledger.idempotency.ClaimRecord;
import com.meshledger.idempotency.ClaimResult;
import com.meshledger.idempotency.IdempotencyStore;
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
import java.time.Duration;

/**
 * Orchestrates the full server-side pipeline for one inbound packet from a
 * bridge node:
 *
 *   1. Decode the ciphertext (canonical Base64 only) and hash the bytes.
 *   2. Claim that hash in the idempotency store.
 *      - Already claimed: a duplicate. It gets the first copy's answer (or IN_PROGRESS while that copy runs).
 *   3. Decrypt the ciphertext with the server's private key.
 *      - If decryption fails: tampered or junk. Reject.
 *   4. Check freshness — reject if signedAt is too old (replay protection).
 *   5. Hand off to SettlementService for the actual debit/credit.
 *   6. Record the answer on the claim. After a crash, release the claim instead, so the packet isn't blocked.
 */
@Service
public class BridgeIngestionService {

    private static final Logger log = LoggerFactory.getLogger(BridgeIngestionService.class);

    @Autowired private HybridCryptoService crypto;
    @Autowired private IdempotencyStore claims;
    @Autowired private SettlementService settlement;
    @Autowired(required = false) private PaymentQueue queue;
    @Autowired private com.meshledger.model.TransactionRepository ledger;
    @Autowired private Clock clock;
    @Autowired private BridgeAlerts alerts;

    @Autowired private ValueDates valueDates;
    @Autowired private com.meshledger.risk.RiskService risk;

    @Value("${upi.mesh.risk.enabled:true}")
    private boolean riskEnabled;

    @Value("${upi.mesh.idempotency-ttl-seconds:86400}")
    private long ttlSeconds;

    // How long an unanswered claim holds its packet: if the server dies mid-payment, the next copy can try after this.
    @Value("${upi.mesh.claim-lease-seconds:30}")
    private long leaseSeconds;

    @Value("${upi.mesh.settle-attempts:3}")
    private int settleAttempts;

    @Value("${upi.mesh.settle-retry-pause-ms:20}")
    private long retryPauseMillis;

    public IngestResult ingest(MeshPacket packet, String bridgeNodeId, int hopCount) {
        IngestResult result = receive(packet, bridgeNodeId, hopCount);
        observeInvalid(bridgeNodeId, result);
        return result;
    }

    private void observeInvalid(String bridge, IngestResult result) {
        if (riskEnabled && result.outcome() == Outcome.INVALID) {
            alerts.record(bridge, BridgeAlerts.Signal.INVALID, clock.millis());
        }
    }

    private IngestResult receive(MeshPacket packet, String bridgeNodeId, int hopCount) {
        byte[] sealed;
        String packetHash;
        try {
            sealed = crypto.decodeCanonical(packet.getCiphertext());
            packetHash = crypto.fingerprint(sealed);
        } catch (IllegalArgumentException e) {
            log.warn("Packet from bridge {} refused: {}", bridgeNodeId, e.getMessage());
            return IngestResult.invalid(null, Reason.BAD_ENCODING);
        } catch (Exception e) {
            log.error("Fingerprint failed: {}", e.getMessage(), e);
            return IngestResult.error(null);
        }
        String shortHash = packetHash.substring(0, 12) + "...";


        // ---- Idempotency gate ----
        // Claimed for the lease only: a packet is the only copy of its payment, so if this server dies before
        // answering, the claim lapses and the next copy can try (Fineract lesson 1, changed for the mesh). The answer
        // is then kept for the full TTL.
        ClaimResult claim;
        try {
            claim = claims.claim(packetHash, Duration.ofSeconds(leaseSeconds));
        } catch (RuntimeException e) {
            log.error("Claim store failed for packet {}: {}", shortHash, e.getMessage(), e);
            return IngestResult.error(packetHash);
        }
        if (!claim.first()) {
            ClaimRecord earlier = claim.existing();
            log.info("DUPLICATE packet {} from bridge {} ({})", shortHash, bridgeNodeId, earlier.encode());
            if (earlier.state() == ClaimRecord.State.IN_PROGRESS) return IngestResult.inProgress(packetHash);
            return IngestResult.duplicateOf(packetHash, earlier);
        }

        IngestResult result;
        try {
            result = process(sealed, packetHash, bridgeNodeId, hopCount);
        } catch (Exception e) {
            log.error("Ingestion error for packet {}: {}", shortHash, e.getMessage(), e);
            release(packetHash);
            return IngestResult.error(packetHash);
        }
        if (result.outcome() != Outcome.ACCEPTED) remember(packetHash, result);
        return result;
    }

    private void remember(String packetHash, IngestResult result) {
        String shortHash = packetHash.substring(0, 12) + "...";
        try {
            claims.complete(packetHash, result.outcome(), result.reason(), result.transactionId(), Duration.ofSeconds(ttlSeconds));
        } catch (RuntimeException e) {
            // The answer stands; only the record of it is missing, so later copies see IN_PROGRESS until the claim
            // expires. The ledger's unique keys still stop them moving money.
            log.error("Couldn't record the answer for packet {}: {}", shortHash, e.getMessage(), e);
        }
    }

    // Only the profile with a queue can return ACCEPTED.
    private IngestResult process(byte[] sealed, String packetHash, String bridgeNodeId, int hopCount) throws Exception {
        String shortHash = packetHash.substring(0, 12) + "...";

        // ---- Decrypt ----
        PaymentInstruction instruction;
        try {
            instruction = crypto.decrypt(sealed);
        } catch (Exception e) {
            log.warn("Decryption failed for packet {}: {}", shortHash, e.getMessage());
            return IngestResult.invalid(packetHash, Reason.DECRYPTION_FAILED);
        }

        // ---- Value date (replay protection, Fineract lesson 9) ----
        Reason dated = valueDates.check(instruction);
        if (dated != null) {
            log.warn("Packet {} refused by its value date: {}", shortHash, dated);
            return IngestResult.invalid(packetHash, dated);
        }

        if (riskEnabled) alerts.arrival(bridgeNodeId, clock.millis(), instruction.getSignedAt());
        if (queue != null) {
            if (instruction.getSenderVpa() == null) return IngestResult.invalid(packetHash, Reason.UNKNOWN_ACCOUNT);
            queue.publish(instruction.getSenderVpa(), new PaymentQueue.Delivery(
                    java.util.Base64.getEncoder().encodeToString(sealed), bridgeNodeId, hopCount));
            return new IngestResult(Outcome.ACCEPTED, packetHash, null, null, null);
        }
        return settle(instruction, packetHash, bridgeNodeId, hopCount);
    }

    void consume(String sender, PaymentQueue.Delivery delivery) throws Exception {
        byte[] sealed = crypto.decodeCanonical(delivery.ciphertext());
        String hash = crypto.fingerprint(sealed);
        PaymentInstruction instruction = crypto.decrypt(sealed);
        if (sender == null || !sender.equals(instruction.getSenderVpa())) {
            throw new IllegalArgumentException("Wrong partition key");
        }
        // Ingress checked freshness before publishing. A queue delay must not invalidate accepted work.
        IngestResult result = settle(instruction, hash, delivery.bridge(), delivery.hops());
        if (result.outcome() == Outcome.DUPLICATE) {
            // A crash after DB commit can leave the claim unanswered. Restore the exact original receipt.
            result = ledger.findByPacketHash(hash).map(tx -> receipt(hash, tx)).orElse(result);
        }
        observeInvalid(delivery.bridge(), result);
        remember(hash, result);
    }

    private IngestResult settle(PaymentInstruction instruction, String packetHash, String bridgeNodeId, int hopCount) {
        String shortHash = packetHash.substring(0, 12) + "...";
        Transaction tx;
        try {
            tx = settleWithRetry(instruction, packetHash, bridgeNodeId, hopCount);
        } catch (InvalidPaymentException e) {
            log.warn("Packet {} refused: {}", shortHash, e.getMessage());
            return IngestResult.invalid(packetHash, e.reason());
        } catch (DataIntegrityViolationException e) {
            if (!ledger.existsByPacketHash(packetHash)
                    && !ledger.existsBySenderVpaAndNonce(instruction.getSenderVpa(), instruction.getNonce())) throw e;
            return new IngestResult(Outcome.DUPLICATE, packetHash, Reason.ALREADY_IN_LEDGER, null, null);
        } catch (SettlementService.AlreadyBooked e) {
            // The ledger's unique keys are the last line: the same payment sealed again, or one racing it.
            log.info("Packet {} is already in the ledger", shortHash);
            return new IngestResult(Outcome.DUPLICATE, packetHash, Reason.ALREADY_IN_LEDGER, null, null);
        }
        assess(instruction, tx);
        return receipt(packetHash, tx);
    }

    private IngestResult receipt(String packetHash, Transaction tx) {
        if (tx.getStatus() == Transaction.Status.REJECTED) {
            return IngestResult.rejected(packetHash,
                    tx.getRejectReason() != null ? tx.getRejectReason() : Reason.INSUFFICIENT_FUNDS, tx);
        }
        return IngestResult.settled(packetHash, tx);
    }

    /**
     * Fineract lesson 2: when two writes collide (a version conflict, a lock
     * that timed out, a deadlock the database broke), try again a few times,
     * each in a fresh transaction (settle is @Transactional, so every call is
     * one), with a growing pause. Past the last attempt the exception goes up:
     * the answer is ERROR and the claim is released, so the packet can come back.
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

    // The risk check runs after the money has moved and can't change the answer: if it fails, the payment stands.
    private void assess(PaymentInstruction instruction, Transaction tx) {
        if (!riskEnabled) return;
        try {
            risk.observe(instruction, tx);
        } catch (RuntimeException e) {
            log.error("Risk check failed for transaction {}: {}", tx.getId(), e.getMessage(), e);
        }
    }

    private void release(String packetHash) {
        try {
            claims.release(packetHash);
        } catch (RuntimeException e) {
            log.error("Couldn't release the claim on packet {}: {}", packetHash, e.getMessage(), e);
        }
    }

    /**
     * The answer for one delivered copy. For a {@link Outcome#DUPLICATE} of a packet already handled, {@code original}
     * is that packet's outcome, and {@code reason} and {@code transactionId} are its too.
     */
    public record IngestResult(Outcome outcome, String packetHash, Reason reason, Long transactionId, Outcome original) {
        public static IngestResult settled(String hash, Transaction tx) {
            return new IngestResult(Outcome.SETTLED, hash, null, tx.getId(), null);
        }
        public static IngestResult rejected(String hash, Reason reason, Transaction tx) {
            return new IngestResult(Outcome.REJECTED, hash, reason, tx.getId(), null);
        }
        public static IngestResult duplicateOf(String hash, ClaimRecord earlier) {
            return new IngestResult(Outcome.DUPLICATE, hash, earlier.reason(), earlier.transactionId(), earlier.outcome());
        }
        public static IngestResult inProgress(String hash) {
            return new IngestResult(Outcome.IN_PROGRESS, hash, null, null, null);
        }
        public static IngestResult invalid(String hash, Reason reason) {
            return new IngestResult(Outcome.INVALID, hash, reason, null, null);
        }
        public static IngestResult error(String hash) {
            return new IngestResult(Outcome.ERROR, hash, Reason.INTERNAL_ERROR, null, null);
        }
    }
}
