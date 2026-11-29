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
    @Autowired private Clock clock;

    @Value("${upi.mesh.packet-max-age-seconds:86400}")
    private long maxAgeSeconds;

    @Value("${upi.mesh.idempotency-ttl-seconds:86400}")
    private long ttlSeconds;

    public IngestResult ingest(MeshPacket packet, String bridgeNodeId, int hopCount) {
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
        Duration ttl = Duration.ofSeconds(ttlSeconds);

        // ---- Idempotency gate ----
        ClaimResult claim;
        try {
            claim = claims.claim(packetHash, ttl);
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
        try {
            claims.complete(packetHash, result.outcome(), result.reason(), result.transactionId(), ttl);
        } catch (RuntimeException e) {
            // The answer stands; only the record of it is missing, so later copies see IN_PROGRESS until the claim
            // expires. The ledger's unique keys still stop them moving money.
            log.error("Couldn't record the answer for packet {}: {}", shortHash, e.getMessage(), e);
        }
        return result;
    }

    // Steps 3 to 5. Every return is a final answer; an exception is a crash.
    private IngestResult process(byte[] sealed, String packetHash, String bridgeNodeId, int hopCount) {
        String shortHash = packetHash.substring(0, 12) + "...";

        // ---- Decrypt ----
        PaymentInstruction instruction;
        try {
            instruction = crypto.decrypt(sealed);
        } catch (Exception e) {
            log.warn("Decryption failed for packet {}: {}", shortHash, e.getMessage());
            return IngestResult.invalid(packetHash, Reason.DECRYPTION_FAILED);
        }

        // ---- Freshness check (replay protection) ----
        if (instruction.getSignedAt() == null) return IngestResult.invalid(packetHash, Reason.STALE_PACKET);
        long ageSeconds = (clock.millis() - instruction.getSignedAt()) / 1000;
        if (ageSeconds > maxAgeSeconds) {
            log.warn("Packet {} too old ({}s), rejected", shortHash, ageSeconds);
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
            log.warn("Packet {} refused: {}", shortHash, e.getMessage());
            return IngestResult.invalid(packetHash, e.reason());
        } catch (DataIntegrityViolationException e) {
            // The ledger's unique keys are the last line: the whole settlement rolled back.
            log.info("Packet {} is already in the ledger", shortHash);
            return new IngestResult(Outcome.DUPLICATE, packetHash, Reason.ALREADY_IN_LEDGER, null, null);
        }
        if (tx.getStatus() == Transaction.Status.REJECTED) {
            return IngestResult.rejected(packetHash, Reason.INSUFFICIENT_FUNDS, tx);
        }
        return IngestResult.settled(packetHash, tx);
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
