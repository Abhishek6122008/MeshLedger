package com.meshledger.investigator;

import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import com.meshledger.risk.RiskCase;
import com.meshledger.risk.RiskCaseRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Ledger rows and cases written straight to the database, for the investigator's tests. */
final class LedgerFixture {
    private final TransactionRepository transactions;
    private final RiskCaseRepository cases;
    final String tag = UUID.randomUUID().toString().substring(0, 6);

    LedgerFixture(TransactionRepository transactions, RiskCaseRepository cases) {
        this.transactions = transactions;
        this.cases = cases;
    }

    String vpa(String name) {
        return name + "-" + tag + "@demo";
    }

    Transaction pay(String from, String to, String amount, Instant signedAt) {
        Transaction t = new Transaction();
        t.setPacketHash(UUID.randomUUID().toString().replace("-", ""));
        t.setNonce(UUID.randomUUID().toString());
        t.setSenderVpa(vpa(from));
        t.setReceiverVpa(vpa(to));
        t.setAmount(new BigDecimal(amount));
        t.setSignedAt(signedAt);
        t.setSettledAt(signedAt.plusSeconds(60));
        t.setBridgeNodeId("bridge-" + tag);
        t.setStatus(Transaction.Status.SETTLED);
        return transactions.saveAndFlush(t);
    }

    RiskCase open(Transaction t, String reasons) {
        return cases.save(new RiskCase(t.getId(), t.getSenderVpa(), t.getReceiverVpa(), 0.97, reasons, "server-v1",
                t.getSettledAt()));
    }
}
