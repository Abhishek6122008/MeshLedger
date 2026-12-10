package com.meshledger.investigator;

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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The MCP endpoint, spoken to as an MCP client would. */
@SpringBootTest
@AutoConfigureMockMvc
class McpControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private TransactionRepository transactions;
    @Autowired private RiskCaseRepository cases;
    private final ObjectMapper json = new ObjectMapper();
    private int nextId;

    private MvcResult send(String session, String method, Object params) throws Exception {
        var body = new java.util.LinkedHashMap<String, Object>(Map.of("jsonrpc", "2.0", "id", ++nextId, "method", method));
        if (params != null) body.put("params", params);
        var request = post("/mcp").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        if (session != null) request.header("Mcp-Session-Id", session);
        return mvc.perform(request).andExpect(status().isOk()).andReturn();
    }

    private JsonNode result(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString()).get("result");
    }

    private JsonNode tool(String session, String name, Map<String, Object> args) throws Exception {
        JsonNode r = result(send(session, "tools/call", Map.of("name", name, "arguments", args)));
        assertFalse(r.get("isError").asBoolean(), r.toString());
        return json.readTree(r.get("content").get(0).get("text").asText());
    }

    @Test
    void initializeListsSixReadOnlyTools() throws Exception {
        MvcResult init = send(null, "initialize", Map.of("protocolVersion", McpController.PROTOCOL,
                "capabilities", Map.of(), "clientInfo", Map.of("name", "test", "version", "1")));
        assertNotNull(init.getResponse().getHeader("Mcp-Session-Id"));
        assertEquals(McpController.PROTOCOL, result(init).get("protocolVersion").asText());
        JsonNode tools = result(send(null, "tools/list", null)).get("tools");
        assertEquals(6, tools.size());
        for (JsonNode t : tools) assertTrue(t.get("annotations").get("readOnlyHint").asBoolean(), t.toString());
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON)
                .content("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")).andExpect(status().isAccepted());
    }

    // An investigation: look around a case, then check a report citing what was shown, plus one id it never saw.
    @Test
    void aReportMayCiteOnlyWhatTheToolsShowed() throws Exception {
        LedgerFixture ledger = new LedgerFixture(transactions, cases);
        Instant t = Instant.parse("2026-12-02T06:00:00Z");
        Transaction ab = ledger.pay("a", "b", "950.00", t);
        Transaction bc = ledger.pay("b", "c", "940.00", t.plusSeconds(600));
        Transaction elsewhere = ledger.pay("x", "y", "5.00", t);
        RiskCase c = ledger.open(bc, "senderFanOut");
        String session = send(null, "initialize", Map.of()).getResponse().getHeader("Mcp-Session-Id");

        JsonNode around = tool(session, "around_case", Map.of("caseId", c.getId(), "hours", 2));
        assertEquals(List.of(ledger.vpa("a"), ledger.vpa("b"), ledger.vpa("c")),
                json.convertValue(around.get("accounts"), List.class));

        String report = "Money moves a → b → c: tx " + ab.getId() + " → " + bc.getId() + ".";
        assertTrue(tool(session, "check_report", Map.of("report", report)).get("clean").asBoolean());

        JsonNode bad = tool(session, "check_report", Map.of("report",
                report + " Also tx " + elsewhere.getId() + " and tx 999999999."));
        assertEquals(List.of(elsewhere.getId().intValue()), json.convertValue(bad.get("unseen"), List.class));
        assertEquals(List.of(999999999), json.convertValue(bad.get("invented"), List.class));
    }

    @Test
    void unknownThingsAreErrorsNotGuesses() throws Exception {
        JsonNode missing = result(send(null, "tools/call", Map.of("name", "get_payment",
                "arguments", Map.of("transactionId", Long.MAX_VALUE))));
        assertTrue(missing.get("isError").asBoolean());
        JsonNode noTool = json.readTree(send(null, "tools/call", Map.of("name", "refund", "arguments", Map.of()))
                .getResponse().getContentAsString());
        assertEquals(-32602, noTool.get("error").get("code").asInt());
        JsonNode noMethod = json.readTree(send(null, "resources/list", null).getResponse().getContentAsString());
        assertEquals(-32601, noMethod.get("error").get("code").asInt());
    }
}
