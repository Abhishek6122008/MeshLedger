package com.meshledger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BooksEndpointTest {

    @Autowired private MockMvc mvc;

    @Test
    void balancedBooksAre200WithTheTotals() throws Exception {
        mvc.perform(get("/api/books"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOpened").value(9000.00))
                .andExpect(jsonPath("$.problems").isEmpty());
    }

    @Test
    void theLedgerSummaryCountsRowsByStatus() throws Exception {
        mvc.perform(get("/api/ledger/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settled").isNumber())
                .andExpect(jsonPath("$.rejected").isNumber());
    }
}
