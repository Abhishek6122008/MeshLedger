package com.meshledger;

import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Each kind of packet gets its own answer, and only a settled one moves money. */
@SpringBootTest
class IngestOutcomesTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;
    @Autowired private TransactionRepository transactions;

    private BigDecimal balance(String vpa) {
        return accounts.findById(vpa).orElseThrow().getBalance();
    }

    @Test
    void anOverspendIsRejectedAndTheLedgerSaysSo() throws Exception {
        BigDecimal dave = balance("dave@demo");
        BigDecimal bob = balance("bob@demo");
        MeshPacket packet = demo.createPacket("dave@demo", "bob@demo", dave.add(new BigDecimal("0.01")), "1234", 3);

        IngestResult r = bridge.ingest(packet, "bridge-a", 1);

        assertEquals(Outcome.REJECTED, r.outcome());
        assertEquals(Reason.INSUFFICIENT_FUNDS, r.reason());
        assertNotNull(r.transactionId());
        assertEquals(Transaction.Status.REJECTED, transactions.findById(r.transactionId()).orElseThrow().getStatus());
        assertEquals(dave, balance("dave@demo"));
        assertEquals(bob, balance("bob@demo"));
    }

    @Test
    void anUnknownAccountIsInvalidNotAnInternalError() throws Exception {
        BigDecimal alice = balance("alice@demo");
        long rows = transactions.count();
        MeshPacket packet = demo.createPacket("alice@demo", "nobody@demo", new BigDecimal("10.00"), "1234", 3);

        IngestResult r = bridge.ingest(packet, "bridge-a", 1);

        assertEquals(Outcome.INVALID, r.outcome());
        assertEquals(Reason.UNKNOWN_ACCOUNT, r.reason());
        assertEquals(alice, balance("alice@demo"));
        assertEquals(rows, transactions.count());
    }
}
