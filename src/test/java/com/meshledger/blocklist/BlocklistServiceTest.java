package com.meshledger.blocklist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import com.meshledger.risk.RiskCase;
import com.meshledger.risk.RiskCaseRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BlocklistServiceTest {

    @Autowired private BlocklistService blocklist;
    @Autowired private TransactionRepository transactions;
    @Autowired private RiskCaseRepository cases;
    @Autowired private MockMvc mvc;

    private String openCaseFor(String sender) {
        Transaction t = new Transaction();
        t.setPacketHash(UUID.randomUUID().toString().replace("-", ""));
        t.setNonce(UUID.randomUUID().toString());
        t.setSenderVpa(sender);
        t.setReceiverVpa("bob@demo");
        t.setAmount(new BigDecimal("90.00"));
        t.setSignedAt(Instant.now());
        t.setSettledAt(Instant.now());
        t.setBridgeNodeId("bridge-bl");
        t.setStatus(Transaction.Status.REJECTED);
        t = transactions.saveAndFlush(t);
        cases.save(new RiskCase(t.getId(), sender, "bob@demo", 0.97, "overAllowance", "server-v1", Instant.now()));
        return sender;
    }

    @Test
    void sendersWithOpenCasesAreOnItAndOthersAlmostNever() {
        String mallory = openCaseFor("mallory-" + UUID.randomUUID().toString().substring(0, 6) + "@demo");
        BlocklistService.Blocklist b = blocklist.rebuild();
        GratisBloom filter = GratisBloom.fromBytes(b.filter());
        assertTrue(filter.mightContain(mallory));
        assertTrue(b.entries() >= 1);
        int falseHits = 0;
        for (int i = 0; i < 10_000; i++) if (filter.mightContain("honest" + i + "@demo")) falseHits++;
        assertTrue(falseHits < 300, falseHits + " of 10,000 honest accounts flagged, at a 1% target");
    }

    @Test
    void theVersionChangesWithTheContents() {
        String before = blocklist.rebuild().version();
        assertEquals(before, blocklist.rebuild().version(), "same cases, same filter");
        openCaseFor("trudy-" + UUID.randomUUID().toString().substring(0, 6) + "@demo");
        assertNotEquals(before, blocklist.rebuild().version());
    }

    @Test
    void theEndpointServesTheFilter() throws Exception {
        String sybil = openCaseFor("sybil-" + UUID.randomUUID().toString().substring(0, 6) + "@demo");
        String version = blocklist.rebuild().version();
        String body = mvc.perform(get("/api/blocklist")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode json = new ObjectMapper().readTree(body);
        assertEquals(version, json.get("version").asText());
        GratisBloom filter = GratisBloom.fromBytes(Base64.getDecoder().decode(json.get("filter").asText()));
        assertTrue(filter.mightContain(sybil));
        assertEquals(json.get("bytes").asInt(), Base64.getDecoder().decode(json.get("filter").asText()).length);
    }
}
