package com.meshledger;

import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import com.meshledger.service.IdempotencyStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/**
 * Recording the answer comes after the money has moved. Seen against a RESP
 * server without SET KEEPTTL: the record failed and a settled payment was
 * answered internal_error.
 */
@SpringBootTest
class RecordFailureTest {

    @SpyBean private IdempotencyStore store;
    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @Test
    void aFailedRecordDoesNotHideASettlement() throws Exception {
        doThrow(new IllegalStateException("ERR syntax error")).when(store).record(anyString(), anyString());
        var packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("1.00"), "1234", 5);
        assertEquals(Outcome.SETTLED, bridge.ingest(packet, "bridge-a", 1).outcome());
        assertEquals(Reason.IN_PROGRESS, bridge.ingest(packet, "bridge-b", 1).reason());
    }
}
