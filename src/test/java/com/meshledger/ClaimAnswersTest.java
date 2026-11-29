package com.meshledger;

import com.meshledger.model.AccountRepository;
import com.meshledger.model.MeshPacket;
import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.BridgeIngestionService.IngestResult;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.service.SettlementService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;

/** A claim remembers its answer, and a crash doesn't leave the packet blocked (Day 0 bug 3). */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:claimanswers")
class ClaimAnswersTest {

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;
    @Autowired private AccountRepository accounts;
    @SpyBean private SettlementService settlement;

    private BigDecimal balance(String vpa) {
        return accounts.findById(vpa).orElseThrow().getBalance();
    }

    @Test
    void aLaterCopyGetsTheFirstCopysAnswer() throws Exception {
        MeshPacket packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("40.00"), "1234", 3);

        IngestResult first = bridge.ingest(packet, "bridge-a", 1);
        IngestResult second = bridge.ingest(packet, "bridge-b", 2);

        assertEquals(Outcome.SETTLED, first.outcome());
        assertEquals(Outcome.DUPLICATE, second.outcome());
        assertEquals(Outcome.SETTLED, second.original());
        assertEquals(first.transactionId(), second.transactionId());
    }

    // Day 0: the first copy said INVALID (internal_error) and the second DUPLICATE_DROPPED, as if it had worked.
    @Test
    void aRefusedPacketIsRefusedTheSameWayForEveryCopy() throws Exception {
        MeshPacket packet = demo.createPacket("alice@demo", "nobody@demo", new BigDecimal("10.00"), "1234", 3);

        IngestResult first = bridge.ingest(packet, "bridge-a", 1);
        IngestResult second = bridge.ingest(packet, "bridge-b", 1);

        assertEquals(Outcome.INVALID, first.outcome());
        assertEquals(Outcome.DUPLICATE, second.outcome());
        assertEquals(Outcome.INVALID, second.original());
        assertEquals(Reason.UNKNOWN_ACCOUNT, second.reason());
    }

    @Test
    void aCrashReleasesTheClaimSoTheNextCopySettles() throws Exception {
        BigDecimal carol = balance("carol@demo");
        MeshPacket packet = demo.createPacket("alice@demo", "carol@demo", new BigDecimal("15.00"), "1234", 3);
        doThrow(new IllegalStateException("database went away")).doCallRealMethod()
                .when(settlement).settle(any(), anyString(), anyString(), anyInt());

        IngestResult crashed = bridge.ingest(packet, "bridge-a", 1);
        IngestResult retried = bridge.ingest(packet, "bridge-b", 1);

        assertEquals(Outcome.ERROR, crashed.outcome());
        assertEquals(Outcome.SETTLED, retried.outcome());
        assertEquals(0, carol.add(new BigDecimal("15.00")).compareTo(balance("carol@demo")));
    }
}
