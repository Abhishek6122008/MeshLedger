package com.meshledger.investigator;

import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import com.meshledger.risk.RiskCase;
import com.meshledger.risk.RiskCaseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class InvestigatorToolsTest {

    @Autowired private InvestigatorTools tools;
    @Autowired private TransactionRepository transactions;
    @Autowired private RiskCaseRepository cases;
    private LedgerFixture ledger;
    private static final Instant T = Instant.parse("2026-12-01T06:00:00Z");

    @BeforeEach
    void fixture() {
        ledger = new LedgerFixture(transactions, cases);
    }

    // A ring of three moving money round, and one payment far outside the window.
    @Test
    void aroundACaseShowsTheRing() {
        Transaction ab = ledger.pay("a", "b", "950.00", T);
        Transaction bc = ledger.pay("b", "c", "940.00", T.plusSeconds(600));
        Transaction ca = ledger.pay("c", "a", "930.00", T.plusSeconds(1200));
        ledger.pay("a", "z", "10.00", T.plusSeconds(3 * 24 * 3600));
        RiskCase c = ledger.open(bc, "senderFanOut,pairReverse");

        Map<String, Object> around = tools.aroundCase(c.getId(), 2, 50);
        assertEquals(List.of(ledger.vpa("a"), ledger.vpa("b"), ledger.vpa("c")), around.get("accounts"));
        List<?> ids = ((List<?>) around.get("payments")).stream().map(p -> ((Map<?, ?>) p).get("transactionId")).toList();
        assertEquals(List.of(ab.getId(), bc.getId(), ca.getId()), ids);
    }

    @Test
    void aCaseCarriesItsPaymentAndReasons() {
        Transaction t = ledger.pay("a", "b", "80.00", T);
        RiskCase c = ledger.open(t, "overAllowance,amountRatio");
        Map<String, Object> view = tools.getCase(c.getId());
        assertEquals(List.of("overAllowance", "amountRatio"), view.get("reasons"));
        assertEquals(t.getId(), ((Map<?, ?>) view.get("payment")).get("transactionId"));
        assertEquals("80.00", tools.getPayment(t.getId()).get("amount"));
    }

    @Test
    void anAccountsPaymentsPageByIdAndAreCapped() {
        Transaction first = ledger.pay("a", "b", "1.00", T);
        Transaction second = ledger.pay("c", "a", "2.00", T.plusSeconds(1));
        ledger.pay("b", "c", "3.00", T.plusSeconds(2)); // not a's
        assertEquals(List.of(first.getId(), second.getId()),
                tools.listPayments(ledger.vpa("a"), 0, 10).stream().map(m -> m.get("transactionId")).toList());
        assertEquals(List.of(second.getId()),
                tools.listPayments(ledger.vpa("a"), first.getId(), 10).stream().map(m -> m.get("transactionId")).toList());
        assertEquals(1, tools.listPayments(ledger.vpa("a"), 0, 1).size());
    }

    @Test
    void unknownIdsAreAnErrorNotAGuess() {
        assertThrows(NoSuchElementException.class, () -> tools.getPayment(Long.MAX_VALUE));
        assertThrows(NoSuchElementException.class, () -> tools.getCase(Long.MAX_VALUE));
    }
}
