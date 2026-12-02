package com.meshledger;

import com.meshledger.service.BridgeIngestionService;
import com.meshledger.service.DemoService;
import com.meshledger.service.IdempotencyStore;
import com.meshledger.service.Outcome;
import com.meshledger.service.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Recording the answer comes after the money has moved. Seen against a RESP
 * server without SET KEEPTTL: the record failed and a settled payment was
 * answered internal_error.
 */
@SpringBootTest
class RecordFailureTest {

    /**
     * A store whose record always fails. A plain class, not a Mockito spy: a
     * spy's stubbing was lost when another test class had rebuilt its context.
     */
    @TestConfiguration
    static class Config {
        @Bean @Primary
        IdempotencyStore failingRecords() {
            return new IdempotencyStore() {
                private final Map<String, Boolean> claimed = new ConcurrentHashMap<>();
                public boolean claim(String hash) { return claimed.putIfAbsent(hash, true) == null; }
                public void record(String hash, String answer) { throw new IllegalStateException("ERR syntax error"); }
                public String answer(String hash) { return null; }
                public long size() { return claimed.size(); }
                public void clear() { claimed.clear(); }
                public void release(String hash) { claimed.remove(hash); }
            };
        }
    }

    @Autowired private DemoService demo;
    @Autowired private BridgeIngestionService bridge;

    @Test
    void aFailedRecordDoesNotHideASettlement() throws Exception {
        var packet = demo.createPacket("alice@demo", "bob@demo", new BigDecimal("1.00"), "1234", 5);
        assertEquals(Outcome.SETTLED, bridge.ingest(packet, "bridge-a", 1).outcome());
        assertEquals(Reason.IN_PROGRESS, bridge.ingest(packet, "bridge-b", 1).reason());
    }
}
