package com.meshledger.investigator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CitationCheckTest {

    @Test
    void findsEveryWayOfCitingAPayment() {
        assertEquals(Set.of(1042L, 1043L, 1044L, 7L, 8L, 9L, 10L),
                CitationCheck.cited("These 3 accounts form a loop: tx 1042 → 1043 -> tx 1044. "
                        + "See also Transaction #7, tx#8 and 9, and tx 10."));
        assertEquals(Set.of(), CitationCheck.cited("Account a@demo paid 950.00 three times in 2 hours."));
    }

    @Test
    void anIdNotInTheLedgerIsInventedAndARealOneNeverShownIsUnseen() {
        Set<Long> ledger = Set.of(1L, 2L, 3L);
        CitationCheck.Result r = CitationCheck.check("tx 1 → 2, then tx 3 and tx 99", Set.of(1L, 2L), ledger::contains);
        assertEquals(Set.of(99L), r.invented());
        assertEquals(Set.of(3L), r.unseen());
        assertFalse(r.clean());
        assertTrue(CitationCheck.check("tx 1 → 2", Set.of(1L, 2L), ledger::contains).clean());
    }

    @Test
    void collectsTheIdsAToolShowed() {
        Object answer = Map.of("centerTransactionId", 5L, "payments",
                List.of(Map.of("transactionId", 5L, "amount", "1.00"), Map.of("transactionId", 6L)),
                "case", Map.of("caseId", 77L, "payment", Map.of("transactionId", 8L)));
        assertEquals(Set.of(5L, 6L, 8L), CitationCheck.transactionIds(answer)); // a case id isn't a transaction id
    }
}
