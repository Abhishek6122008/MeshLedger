package com.meshledger.risk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.meshledger.model.Transaction;
import com.meshledger.model.TransactionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class RiskEndpointTest {

    @Autowired private MockMvc mvc;
    @Autowired private RiskCaseRepository cases;
    @Autowired private TransactionRepository transactions;
    private final ObjectMapper json = new ObjectMapper();

    private long openCase() {
        Transaction tx = new Transaction();
        tx.setPacketHash(UUID.randomUUID().toString().replace("-", ""));
        tx.setNonce(UUID.randomUUID().toString());
        tx.setSenderVpa("eve@demo");
        tx.setReceiverVpa("bob@demo");
        tx.setAmount(new BigDecimal("1.00"));
        tx.setSignedAt(Instant.now());
        tx.setSettledAt(Instant.now());
        tx.setBridgeNodeId("bridge-e");
        tx.setStatus(Transaction.Status.REJECTED);
        tx = transactions.saveAndFlush(tx);
        return cases.save(new RiskCase(tx.getId(), "eve@demo", "bob@demo", 0.9, "overAllowance", "server-v1",
                Instant.now())).getId();
    }

    // Walking the queue page by page with `next` visits every case once, in order.
    @Test
    void pagesWalkEveryCaseOnce() throws Exception {
        List<Long> mine = new ArrayList<>();
        for (int i = 0; i < 5; i++) mine.add(openCase());
        List<Long> seen = new ArrayList<>();
        Long after = mine.get(0) - 1;
        while (after != null) {
            String body = mvc.perform(get("/api/risk/cases").param("after", after.toString()).param("limit", "2"))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            JsonNode page = json.readTree(body);
            for (JsonNode c : page.get("cases")) seen.add(c.get("id").asLong());
            after = page.get("next").isNull() ? null : page.get("next").asLong();
        }
        assertEquals(mine, seen.stream().filter(mine::contains).toList());
        assertEquals(seen.size(), seen.stream().distinct().count());
    }

    @Test
    void aCaseCarriesItsReasonsAndTheStatsAreThere() throws Exception {
        long id = openCase();
        mvc.perform(get("/api/risk/cases").param("after", Long.toString(id - 1)).param("limit", "1"))
                .andExpect(jsonPath("$.cases[0].id").value(id))
                .andExpect(jsonPath("$.cases[0].reasons").value("overAllowance"))
                .andExpect(jsonPath("$.cases[0].model").value("server-v1"))
                .andExpect(jsonPath("$.cases[0].status").value("OPEN"));
        mvc.perform(get("/api/risk/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.observed").isNumber())
                .andExpect(jsonPath("$.averageMicros").isNumber());
    }
}
