package com.meshledger.service;

import com.meshledger.model.Account;
import com.meshledger.model.AccountRepository;
import com.meshledger.crypto.DeviceKeys;
import com.meshledger.model.Device;
import com.meshledger.model.DeviceRepository;
import com.meshledger.model.Hold;
import com.meshledger.model.HoldRepository;
import com.meshledger.model.JournalEntry;
import com.meshledger.model.JournalRepository;
import com.meshledger.model.PaymentInstruction;
import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.time.Clock;
import java.time.Instant;

/**
 * Where the actual ledger update happens. Wrapped in a DB transaction so either
 * BOTH the debit and credit happen, or neither does.
 *
 * The @Version column on Account gives us optimistic locking — if two threads
 * somehow get past idempotency and both try to debit the same account, the
 * second one will fail with OptimisticLockException rather than corrupting
 * the balance. (In a demo the idempotency layer should always catch this first,
 * but defense in depth.)
 */
@Service
public class SettlementService {

    @Autowired private Clock clock;

    private static final Logger log = LoggerFactory.getLogger(SettlementService.class);

    @Autowired private AccountRepository accounts;
    @Autowired private TransactionRepository transactions;
    @Autowired private JournalRepository journal;
    @Autowired private HoldRepository holds;
    @Autowired private DeviceRepository devices;
    @Autowired private ValueDates valueDates;

    @Value("${upi.mesh.max-payment-amount:10000.00}")
    private BigDecimal maxAmount;

    @Transactional
    public Transaction settle(PaymentInstruction instruction, String packetHash,
                              String bridgeNodeId, int hopCount) {

        BigDecimal amount = instruction.getAmount();
        checkAmount(amount);
        String nonce = instruction.getNonce();
        if (nonce == null || nonce.isBlank() || nonce.length() > 64) {
            throw new InvalidPaymentException(Reason.BAD_NONCE, "Nonce missing or longer than 64 characters");
        }


        // Lock both rows first, in VPA order, so concurrent payments between the same accounts wait their turn.
        Map<String, Account> locked = new HashMap<>();
        for (Account a : accounts.lockInOrder(List.of(instruction.getSenderVpa(), instruction.getReceiverVpa()))) {
            locked.put(a.getVpa(), a);
        }
        Account sender = locked.get(instruction.getSenderVpa());
        if (sender == null) {
            throw new InvalidPaymentException(Reason.UNKNOWN_ACCOUNT, "Unknown sender VPA: " + instruction.getSenderVpa());
        }
        Account receiver = locked.get(instruction.getReceiverVpa());
        if (receiver == null) {
            throw new InvalidPaymentException(Reason.UNKNOWN_ACCOUNT, "Unknown receiver VPA: " + instruction.getReceiverVpa());
        }

        if (transactions.existsBySenderVpaAndNonce(instruction.getSenderVpa(), instruction.getNonce())) {
            throw new AlreadyBooked();
        }

        if (instruction.deviceSigned()) {
            // Offline: the money comes out of the device's hold, which reserved it for exactly this.
            Hold hold = checkDevicePayment(instruction, sender);
            if (hold.remaining().compareTo(amount) < 0) {
                log.warn("Over allowance: hold {}#{} has ₹{} left, payment is ₹{}",
                        hold.getDeviceId(), hold.getSeq(), hold.remaining(), amount);
                return recordRejected(instruction, packetHash, bridgeNodeId, hopCount, Reason.OVER_ALLOWANCE);
            }
            if (sender.getBalance().compareTo(amount) < 0) {
                // Only if the hold was released and the money spent online since: the hold no longer guarantees it.
                return recordRejected(instruction, packetHash, bridgeNodeId, hopCount, Reason.INSUFFICIENT_FUNDS);
            }
            hold.use(amount);
        } else {
            // Online spending can't touch money reserved for a device's offline allowance (Fineract lesson 8).
            BigDecimal withdrawable = sender.getBalance().subtract(holds.reserved(sender.getVpa()));
            if (withdrawable.compareTo(amount) < 0) {
                log.warn("Insufficient funds: {} can spend ₹{} (balance ₹{}), tried to send ₹{}",
                        sender.getVpa(), withdrawable, sender.getBalance(), amount);
                return recordRejected(instruction, packetHash, bridgeNodeId, hopCount, Reason.INSUFFICIENT_FUNDS);
            }
        }

        sender.setBalance(sender.getBalance().subtract(amount));
        receiver.setBalance(receiver.getBalance().add(amount));
        accounts.save(sender);
        accounts.save(receiver);

        Transaction tx = new Transaction();
        tx.setPacketHash(packetHash);
        tx.setNonce(instruction.getNonce());
        tx.setSenderVpa(instruction.getSenderVpa());
        tx.setReceiverVpa(instruction.getReceiverVpa());
        tx.setNonce(instruction.getNonce());
        tx.setAmount(amount);
        tx.setSignedAt(Instant.ofEpochMilli(instruction.getSignedAt()));
        tx.setSettledAt(Instant.now(clock));
        tx.setBridgeNodeId(bridgeNodeId);
        tx.setHopCount(hopCount);
        tx.setStatus(Transaction.Status.SETTLED);
        transactions.saveAndFlush(tx); // a (sender, nonce) clash with a concurrent booking fails here, not at commit

        // Double entry: the same amount leaves one account and reaches the other, in the same transaction.
        journal.save(new JournalEntry(tx.getId(), sender.getVpa(), JournalEntry.Direction.DEBIT, amount, tx.getSettledAt()));
        journal.save(new JournalEntry(tx.getId(), receiver.getVpa(), JournalEntry.Direction.CREDIT, amount, tx.getSettledAt()));

        log.info("SETTLED ₹{} from {} to {} (packetHash={}, bridge={}, hops={})",
                amount, sender.getVpa(), receiver.getVpa(),
                packetHash.substring(0, 12) + "...", bridgeNodeId, hopCount);

        return tx;
    }

    /** This (sender, nonce) is already in the ledger: the same payment, sealed again. */
    public static class AlreadyBooked extends RuntimeException {
        public AlreadyBooked() {
            super("payment already booked");
        }
    }

    // Rupees have two decimal places. An amount like 0.001 is refused, not rounded: the ledger column keeps 2 places,
    // so rounding would move a different amount from the one the sender signed.
    private void checkAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidPaymentException(Reason.BAD_AMOUNT, "Amount must be more than zero: " + amount);
        }
        if (amount.stripTrailingZeros().scale() > 2) {
            throw new InvalidPaymentException(Reason.BAD_AMOUNT, "Amount has more than 2 decimal places: " + amount);
        }
        if (amount.compareTo(maxAmount) > 0) {
            throw new InvalidPaymentException(Reason.BAD_AMOUNT, "Amount is over the limit of " + maxAmount + ": " + amount);
        }
    }

    /**
     * A device-signed payment must come from the sender's own registered
     * device, carry that device's signature over every field that matters,
     * name a hold the server placed for it, and have been signed while that
     * hold was valid. Returns the hold it settles from.
     */
    private Hold checkDevicePayment(PaymentInstruction p, Account sender) {
        Device device = devices.findById(p.getDeviceId())
                .filter(d -> d.getAccountVpa().equals(sender.getVpa()))
                .orElseThrow(() -> new InvalidPaymentException(Reason.BAD_SIGNATURE,
                        "Device " + p.getDeviceId() + " isn't registered for " + sender.getVpa()));
        if (p.getDeviceSignature() == null
                || !DeviceKeys.verify(DeviceKeys.decode(device.getPublicKey()), p.signedText(), p.getDeviceSignature())) {
            throw new InvalidPaymentException(Reason.BAD_SIGNATURE, "Not signed by device " + p.getDeviceId());
        }
        Hold hold = p.getHoldSeq() == null ? null
                : holds.findByDeviceIdAndSeq(p.getDeviceId(), p.getHoldSeq()).orElse(null);
        if (hold == null) {
            throw new InvalidPaymentException(Reason.NO_SUCH_HOLD, "No hold " + p.getDeviceId() + "#" + p.getHoldSeq());
        }
        if (!valueDates.withinHold(p, hold)) {
            throw new InvalidPaymentException(Reason.SIGNED_OUTSIDE_HOLD,
                    "Signed at " + Instant.ofEpochMilli(p.getSignedAt()) + ", hold valid " + hold.getPlacedAt()
                            + " to " + hold.getValidUntil());
        }
        return hold;
    }

    private Transaction recordRejected(PaymentInstruction instruction, String packetHash,
                                       String bridgeNodeId, int hopCount, Reason reason) {
        Transaction tx = new Transaction();
        tx.setPacketHash(packetHash);
        tx.setNonce(instruction.getNonce());
        tx.setSenderVpa(instruction.getSenderVpa());
        tx.setReceiverVpa(instruction.getReceiverVpa());
        tx.setNonce(instruction.getNonce());
        tx.setAmount(instruction.getAmount());
        tx.setSignedAt(Instant.ofEpochMilli(instruction.getSignedAt()));
        tx.setSettledAt(Instant.now(clock));
        tx.setBridgeNodeId(bridgeNodeId);
        tx.setHopCount(hopCount);
        tx.setStatus(Transaction.Status.REJECTED);
        Transaction saved = transactions.saveAndFlush(tx);
        saved.setRejectReason(reason);
        return saved;
    }
}
