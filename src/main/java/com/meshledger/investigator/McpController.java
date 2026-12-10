package com.meshledger.investigator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.meshledger.model.TransactionRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * The investigator's tools over MCP (Model Context Protocol), so any MCP client or model can use them: JSON-RPC 2.0
 * posted to {@code /mcp}, answered as plain JSON (the Streamable HTTP transport without streaming). Methods:
 * {@code initialize} (which hands out an {@code Mcp-Session-Id}), {@code ping}, {@code tools/list}, {@code tools/call};
 * notifications get 202. Every tool only reads. Each session remembers the transaction ids its tools have shown, so
 * {@code check_report} can tell a cited id that was shown from one that was guessed.
 */
@RestController
public class McpController {

    static final String PROTOCOL = "2025-06-18";
    static final int MAX_SESSIONS = 1_000;

    private final InvestigatorTools tools;
    private final TransactionRepository transactions;
    private final ObjectMapper json;
    private final Map<String, Set<Long>> sessions = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Set<Long>> eldest) {
                    return size() > MAX_SESSIONS;
                }
            });

    public McpController(InvestigatorTools tools, TransactionRepository transactions, ObjectMapper json) {
        this.tools = tools;
        this.transactions = transactions;
        this.json = json;
    }

    @PostMapping(value = "/mcp", consumes = "application/json", produces = "application/json")
    public ResponseEntity<Object> handle(@RequestBody JsonNode request,
                                         @RequestHeader(value = "Mcp-Session-Id", required = false) String session) {
        JsonNode id = request.get("id");
        String method = request.path("method").asText("");
        if (id == null || id.isNull()) return ResponseEntity.accepted().build(); // a notification: nothing to answer
        JsonNode params = request.path("params");
        try {
            return switch (method) {
                case "initialize" -> {
                    String opened = UUID.randomUUID().toString();
                    sessions.put(opened, new ConcurrentSkipListSet<>());
                    yield ResponseEntity.ok().header("Mcp-Session-Id", opened).body(result(id, Map.of(
                            "protocolVersion", PROTOCOL,
                            "capabilities", Map.of("tools", Map.of("listChanged", false)),
                            "serverInfo", Map.of("name", "meshledger-investigator", "version", "1"),
                            "instructions", "Read-only tools over MeshLedger's risk cases and ledger. Cite payments as"
                                    + " 'tx <id>'; cite only ids a tool returned. check_report verifies a draft.")));
                }
                case "ping" -> ResponseEntity.ok(result(id, Map.of()));
                case "tools/list" -> ResponseEntity.ok(result(id, Map.of("tools", TOOLS)));
                case "tools/call" -> ResponseEntity.ok(result(id, call(params.path("name").asText(),
                        params.path("arguments"), session)));
                default -> ResponseEntity.ok(error(id, -32601, "Method not found: " + method));
            };
        } catch (IllegalArgumentException e) {
            return ResponseEntity.ok(error(id, -32602, e.getMessage()));
        }
    }

    private Map<String, Object> call(String name, JsonNode args, String session) {
        Object answer;
        try {
            answer = switch (name) {
                case "list_cases" -> tools.listCases(args.path("after").asLong(0), args.path("limit").asInt(20));
                case "get_case" -> tools.getCase(required(args, "caseId"));
                case "get_payment" -> tools.getPayment(required(args, "transactionId"));
                case "list_payments" -> tools.listPayments(text(args, "account"), args.path("after").asLong(0),
                        args.path("limit").asInt(50));
                case "around_case" -> tools.aroundCase(required(args, "caseId"), args.path("hours").asInt(6),
                        args.path("limit").asInt(100));
                case "check_report" -> checkReport(text(args, "report"), session);
                default -> throw new IllegalArgumentException("Unknown tool: " + name);
            };
        } catch (NoSuchElementException e) {
            return Map.of("content", List.of(Map.of("type", "text", "text", e.getMessage())), "isError", true);
        }
        Set<Long> seen = session == null ? null : sessions.get(session);
        if (seen != null && !name.equals("check_report")) seen.addAll(CitationCheck.transactionIds(answer));
        String text;
        try {
            text = json.writeValueAsString(answer);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        return Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", false);
    }

    private Map<String, Object> checkReport(String report, String session) {
        Set<Long> seen = session == null ? Set.of() : sessions.getOrDefault(session, Set.of());
        CitationCheck.Result r = CitationCheck.check(report, seen, transactions::existsById);
        return Map.of("clean", r.clean(), "cited", r.cited(), "invented", r.invented(), "unseen", r.unseen());
    }

    private static long required(JsonNode args, String field) {
        if (!args.path(field).canConvertToLong()) throw new IllegalArgumentException("Missing or bad '" + field + "'");
        return args.path(field).asLong();
    }

    private static String text(JsonNode args, String field) {
        if (!args.path(field).isTextual()) throw new IllegalArgumentException("Missing '" + field + "'");
        return args.path(field).asText();
    }

    private ObjectNode result(JsonNode id, Object result) {
        ObjectNode out = json.createObjectNode().put("jsonrpc", "2.0");
        out.set("id", id);
        out.set("result", json.valueToTree(result));
        return out;
    }

    private ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode out = json.createObjectNode().put("jsonrpc", "2.0");
        out.set("id", id);
        out.putObject("error").put("code", code).put("message", message);
        return out;
    }

    private static Map<String, Object> tool(String name, String description, Map<String, Object> properties,
                                            List<String> required) {
        return Map.of("name", name, "description", description, "annotations", Map.of("readOnlyHint", true),
                "inputSchema", Map.of("type", "object", "properties", properties, "required", required));
    }

    private static Map<String, Object> integer(String description) {
        return Map.of("type", "integer", "description", description);
    }

    static final List<Map<String, Object>> TOOLS = List.of(
            tool("list_cases", "Open risk cases, oldest first, after a case id.",
                    Map.of("after", integer("Return cases after this id (default 0)"), "limit", integer("At most this many (max 100)")),
                    List.of()),
            tool("get_case", "One case: its payment, score and the features that pushed the score up.",
                    Map.of("caseId", integer("The case id")), List.of("caseId")),
            tool("get_payment", "One payment from the ledger.",
                    Map.of("transactionId", integer("The transaction id")), List.of("transactionId")),
            tool("list_payments", "An account's payments, sent and received, oldest first, after a transaction id.",
                    Map.of("account", Map.of("type", "string", "description", "The account's VPA, e.g. alice@demo"),
                            "after", integer("Return payments after this transaction id (default 0)"),
                            "limit", integer("At most this many (max 100)")),
                    List.of("account")),
            tool("around_case", "Who paid whom around a case: every payment touching the case's sender or receiver, signed"
                            + " within some hours either side of it, and the accounts involved.",
                    Map.of("caseId", integer("The case id"), "hours", integer("Hours either side (1 to 72, default 6)"),
                            "limit", integer("At most this many payments (max 100)")),
                    List.of("caseId")),
            tool("check_report", "Check a draft report's citations: every 'tx <id>' must exist and must have been returned"
                            + " by a tool in this session. Returns clean, cited, invented and unseen ids.",
                    Map.of("report", Map.of("type", "string", "description", "The draft report")), List.of("report")));
}
