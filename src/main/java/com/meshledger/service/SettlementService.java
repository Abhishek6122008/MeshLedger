package com.meshledger.service;

import com.meshledger.model.Account;
import com.meshledger.model.AccountRepository;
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

        // Online spending can't touch money reserved for a device's offline allowance (Fineract lesson 8).
        BigDecimal withdrawable = sender.getBalance().subtract(holds.reserved(sender.getVpa()));
        if (withdrawable.compareTo(amount) < 0) {
            log.warn("Insufficient funds: {} can spend ₹{} (balance ₹{}), tried to send ₹{}",
                    sender.getVpa(), withdrawable, sender.getBalance(), amount);
            return recordRejected(instruction, packetHash, bridgeNodeId, hopCount);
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

    private Transaction recordRejected(PaymentInstruction instruction, String packetHash,
                                       String bridgeNodeId, int hopCount) {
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
        return transactions.saveAndFlush(tx);
    }
}
