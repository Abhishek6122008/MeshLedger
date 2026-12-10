package com.meshledger.investigator;

import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import com.meshledger.risk.RiskCase;
import com.meshledger.risk.RiskCaseRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;

/**
 * What the Day 25 investigator may look at: read-only views of cases and the ledger, as plain maps a model can read.
 * Every method runs in a read-only transaction (on Postgres, SET TRANSACTION READ ONLY: a write fails), and none can
 * move money, block anyone or change a case. Lists are capped, so one call can't pull the whole ledger.
 */
@Service
@Transactional(readOnly = true)
public class InvestigatorTools {

    static final int MAX = 100;

    private final RiskCaseRepository cases;
    private final TransactionRepository transactions;

    public InvestigatorTools(RiskCaseRepository cases, TransactionRepository transactions) {
        this.cases = cases;
        this.transactions = transactions;
    }

    /** Open cases after {@code afterId}, oldest first. */
    public List<Map<String, Object>> listCases(long afterId, int limit) {
        return cases.findByIdGreaterThanOrderByIdAsc(afterId, Limit.of(cap(limit))).stream().map(InvestigatorTools::view).toList();
    }

    /** One case: its payment, score and the features that pushed the score up. */
    public Map<String, Object> getCase(long caseId) {
        RiskCase c = cases.findById(caseId).orElseThrow(() -> new NoSuchElementException("no case " + caseId));
        Map<String, Object> out = view(c);
        out.put("payment", view(payment(c.getTransactionId())));
        return out;
    }

    /** One payment from the ledger. */
    public Map<String, Object> getPayment(long transactionId) {
        return view(payment(transactionId));
    }

    /** An account's payments, sent and received, after {@code afterId}, oldest first. */
    public List<Map<String, Object>> listPayments(String vpa, long afterId, int limit) {
        return transactions.activity(vpa, afterId, Limit.of(cap(limit))).stream().map(InvestigatorTools::view).toList();
    }

    /**
     * Who paid whom around a case: every payment touching the case's sender or receiver, signed within {@code hours}
     * either side of the case's payment. The accounts in it are where a ring shows up.
     */
    public Map<String, Object> aroundCase(long caseId, int hours, int limit) {
        RiskCase c = cases.findById(caseId).orElseThrow(() -> new NoSuchElementException("no case " + caseId));
        Transaction center = payment(c.getTransactionId());
        Duration span = Duration.ofHours(Math.max(1, Math.min(hours, 72)));
        List<Transaction> near = transactions.around(List.of(c.getSenderVpa(), c.getReceiverVpa()),
                center.getSignedAt().minus(span), center.getSignedAt().plus(span), Limit.of(cap(limit)));
        Set<String> accounts = new LinkedHashSet<>();
        for (Transaction t : near) {
            accounts.add(t.getSenderVpa());
            accounts.add(t.getReceiverVpa());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("caseId", caseId);
        out.put("centerTransactionId", center.getId());
        out.put("hours", span.toHours());
        out.put("accounts", List.copyOf(accounts));
        out.put("payments", near.stream().map(InvestigatorTools::view).toList());
        return out;
    }

    private Transaction payment(long id) {
        return transactions.findById(id).orElseThrow(() -> new NoSuchElementException("no transaction " + id));
    }

    private static int cap(int limit) {
        return Math.max(1, Math.min(limit, MAX));
    }

    static Map<String, Object> view(Transaction t) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("transactionId", t.getId());
        m.put("sender", t.getSenderVpa());
        m.put("receiver", t.getReceiverVpa());
        m.put("amount", t.getAmount().toPlainString());
        m.put("status", t.getStatus().name());
        m.put("signedAt", t.getSignedAt().toString());
        m.put("settledAt", t.getSettledAt().toString());
        m.put("bridge", t.getBridgeNodeId());
        return m;
    }

    static Map<String, Object> view(RiskCase c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("caseId", c.getId());
        m.put("transactionId", c.getTransactionId());
        m.put("sender", c.getSenderVpa());
        m.put("receiver", c.getReceiverVpa());
        m.put("score", Math.round(c.getScore() * 1000) / 1000.0);
        m.put("reasons", List.of(c.getReasons().split(",")));
        m.put("model", c.getModel());
        m.put("status", c.getStatus().name());
        m.put("openedAt", c.getOpenedAt().toString());
        return m;
    }
}
