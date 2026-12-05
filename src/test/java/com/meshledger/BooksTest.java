package com.meshledger;

import com.meshledger.model.AccountRepository;
import com.meshledger.model.JournalEntry;
import com.meshledger.model.JournalRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.service.BooksCheck;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Fineract lessons 3 and 4: every payment is two equal journal lines, and the books always balance. */
@SpringBootTest
class BooksTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private JournalRepository journal;
    @Autowired private AccountRepository accounts;
    @Autowired private BooksCheck books;

    @Test
    void aSettlementIsTwoEqualLines() throws Exception {
        MeshPacket p = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("12.34"), "1234", 5);
        BridgeIngestionService.IngestResult r = bridge.ingest(p, "bridge-a", 1);
        List<JournalEntry> lines = journal.findByTransactionId(r.transactionId());
        assertEquals(2, lines.size());
        JournalEntry debit = lines.stream().filter(l -> l.getDirection() == JournalEntry.Direction.DEBIT).findFirst().orElseThrow();
        JournalEntry credit = lines.stream().filter(l -> l.getDirection() == JournalEntry.Direction.CREDIT).findFirst().orElseThrow();
        assertEquals("alice@demo", debit.getAccountVpa());
        assertEquals("bob@demo", credit.getAccountVpa());
        assertEquals(new BigDecimal("12.34"), debit.getAmount());
        assertEquals(debit.getAmount(), credit.getAmount());
    }

    @Test
    void aRefusedPaymentWritesNoLines() throws Exception {
        long before = journal.count();
        BigDecimal dave = accounts.findById("dave@demo").orElseThrow().getBalance();
        MeshPacket p = demo.createPacket("dave@demo", "bob@demo", dave.add(BigDecimal.ONE), "1234", 5);
        assertEquals(Outcome.REJECTED, bridge.ingest(p, "bridge-a", 1).outcome());
        assertEquals(before, journal.count());
    }

    // Many payments, each delivered by several bridges at once, plus some that can't be paid: the books still balance.
    @Test
    void theBooksBalanceAfterAStorm() throws Exception {
        String[] people = {"alice@demo", "bob@demo", "carol@demo", "dave@demo"};
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<BridgeIngestionService.IngestResult>> jobs = new java.util.ArrayList<>();
        for (int i = 0; i < 40; i++) {
            MeshPacket p = demo.createPacket(people[i % 4], people[(i + 1) % 4],
                    new BigDecimal(i % 7 == 0 ? "4000.00" : (i + 1) + ".25"), "1234", 5);
            for (int copy = 0; copy < 3; copy++) {
                jobs.add(pool.submit(() -> bridge.ingest(p, "bridge", 2)));
            }
        }
        java.util.Map<String, Integer> answers = new java.util.TreeMap<>();
        for (Future<BridgeIngestionService.IngestResult> job : jobs) {
            BridgeIngestionService.IngestResult r = job.get(30, TimeUnit.SECONDS);
            answers.merge(r.outcome() + (r.reason() == null ? "" : "/" + r.reason()), 1, Integer::sum);
        }
        pool.shutdown();

        // Every copy gets a real answer: settled, refused for want of money, a duplicate, or "another copy is being
        // processed". A lock conflict between two payments must not surface as an ERROR.
        for (String answer : answers.keySet()) {
            assertTrue(answer.startsWith("SETTLED") || answer.startsWith("REJECTED/INSUFFICIENT_FUNDS")
                    || answer.startsWith("DUPLICATE") || answer.equals("IN_PROGRESS"), "unexpected answers: " + answers);
        }

        // Other test classes share this database, so check what holds whatever ran before: the books balance, and
        // the money in the accounts is exactly the 9000.00 opened.
        BooksCheck.Result result = books.run();
        assertTrue(result.balanced(), result.problems().toString());
        assertEquals(new BigDecimal("9000.00"), result.totalOpened());
        assertEquals(new BigDecimal("9000.00"), result.totalBalances());
    }
}
