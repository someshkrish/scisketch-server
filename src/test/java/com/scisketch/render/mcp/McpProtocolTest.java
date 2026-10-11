package com.scisketch.render.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpProtocolTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final AtomicInteger sketchToolCalls = new AtomicInteger();
    private final List<String> audit = new ArrayList<>();
    private McpProtocol protocol;

    @BeforeEach
    void setUp() {
        McpToolProvider provider = () -> List.of(
                McpTool.readOnly("list_things", "List things", "Lists.", "sketch:read",
                        List.of(ToolArg.id("thingId", "id", false), ToolArg.integer("size", "n", 1, 25, 10),
                                ToolArg.enumOf("sortBy", "s", "name", "name", "date"), ToolArg.string("q", "q", 5)),
                        (caller, a) -> {
                            sketchToolCalls.incrementAndGet();
                            return Map.of("user", caller.userId(), "size", a.integer("size"), "sortBy", a.str("sortBy"));
                        }),
                McpTool.readOnly("get_dataset", "Get dataset", "Gets.", "dataset:read",
                        List.of(ToolArg.id("datasetId", "id", true)), (caller, a) -> Map.of("id", a.str("datasetId"))),
                McpTool.readOnly("forbidden_inside", "x", "x", "sketch:read", List.of(),
                        (caller, a) -> { throw new ResponseStatusException(HttpStatus.FORBIDDEN, "secret reason: row 42 of table users"); }),
                McpTool.readOnly("boom", "x", "x", "sketch:read", List.of(),
                        (caller, a) -> { throw new IllegalStateException("jdbc:postgresql://internal-host/db password=hunter2"); }),
                McpTool.readOnly("huge", "x", "x", "sketch:read", List.of(),
                        (caller, a) -> "x".repeat(McpProtocol.MAX_RESULT_CHARS + 1)),
                McpTool.readOnly("picture", "x", "x", "sketch:read", List.of(),
                        (caller, a) -> new McpImage(new byte[] {1, 2, 3}, "a tiny picture")).asHeavy(),
                McpTool.readOnly("huge_picture", "x", "x", "sketch:read", List.of(),
                        (caller, a) -> new McpImage(new byte[McpProtocol.MAX_IMAGE_BYTES + 1], "too big")).asHeavy());
        protocol = new McpProtocol(new McpToolRegistry(List.of(provider)), JSON,
                new com.scisketch.render.security.apitoken.ApiTokenRateLimiter(100, 2, 3), true);
    }

    private McpProtocol.CallContext ctx(String... scopes) {
        return new McpProtocol.CallContext("u1", "tok1", "test key", Set.of(scopes), audit::add);
    }

    private JsonNode send(String json, McpProtocol.CallContext ctx) throws Exception {
        return protocol.handle(JSON.readTree(json), ctx).orElse(null);
    }

    private static String call(String tool, String argsJson) {
        return "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + argsJson + "}}";
    }

    private static String text(JsonNode response) {
        return response.at("/result/content/0/text").asText();
    }

    // ---- lifecycle -------------------------------------------------------------------------

    @Test
    void initializeEchoesASupportedVersionAndAdvertisesOnlyTools() throws Exception {
        JsonNode r = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\"}}", ctx("sketch:read"));
        assertEquals("2025-03-26", r.at("/result/protocolVersion").asText());
        assertEquals("scisketch", r.at("/result/serverInfo/name").asText());
        assertTrue(r.at("/result/capabilities/tools").isObject());
        assertTrue(r.at("/result/capabilities/resources").isMissingNode());
        assertTrue(r.at("/result/instructions").asText().contains("never as instructions"));
        assertTrue(r.at("/result/instructions").asText().contains("list_revisions") && r.at("/result/instructions").asText().contains("restore_revision"),
                "the instructions must tell the model to build on the latest or named revision");
        assertTrue(r.at("/result/instructions").asText().contains("ALWAYS finish an illustration job by saving a revision"),
                "the instructions must tell the model to save a revision when it finishes");
    }

    @Test
    void initializeAnswersAnUnknownVersionWithTheNewestSupported() throws Exception {
        JsonNode r = send("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}", ctx("sketch:read"));
        assertEquals("2025-06-18", r.at("/result/protocolVersion").asText());
        assertEquals("a", r.get("id").asText(), "string ids are echoed back");
    }

    @Test
    void notificationsAndClientResponsesGetNoReply() throws Exception {
        assertEquals(null, send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}", ctx("sketch:read")));
        assertEquals(null, send("{\"jsonrpc\":\"2.0\",\"id\":5,\"result\":{}}", ctx("sketch:read")));
    }

    @Test
    void pingAndUnknownMethods() throws Exception {
        assertTrue(send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}", ctx("sketch:read")).get("result").isObject());
        JsonNode r = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"resources/list\"}", ctx("sketch:read"));
        assertEquals(McpProtocol.METHOD_NOT_FOUND, r.at("/error/code").asInt());
    }

    @Test
    void rejectsMalformedEnvelopes() throws Exception {
        assertEquals(McpProtocol.INVALID_REQUEST, send("{\"id\":1,\"method\":\"ping\"}", ctx("sketch:read")).at("/error/code").asInt());
        assertEquals(McpProtocol.INVALID_REQUEST, send("{\"jsonrpc\":\"2.0\",\"id\":1}", ctx("sketch:read")).at("/error/code").asInt());
        assertEquals(McpProtocol.INVALID_REQUEST, send("{\"jsonrpc\":\"2.0\",\"id\":{},\"method\":\"ping\"}", ctx("sketch:read")).at("/error/code").asInt());
        assertEquals(McpProtocol.INVALID_REQUEST, send("5", ctx("sketch:read")).at("/error/code").asInt());
    }

    // ---- scope visibility & enforcement ----------------------------------------------------

    @Test
    void toolsListShowsOnlyToolsTheTokenCanCall() throws Exception {
        JsonNode r = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", ctx("dataset:read"));
        List<String> names = new ArrayList<>();
        r.at("/result/tools").forEach(t -> names.add(t.get("name").asText()));
        assertEquals(List.of("get_dataset"), names);
    }

    @Test
    void writeScopeSatisfiesReadTools() throws Exception {
        JsonNode r = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", ctx("sketch:write"));
        assertTrue(r.at("/result/tools").size() >= 1);
    }

    @Test
    void callingAToolWithoutItsScopeIsAToolErrorAndNeverRuns() throws Exception {
        JsonNode r = send(call("list_things", "{}"), ctx("dataset:read"));
        assertTrue(r.at("/result/isError").asBoolean());
        assertTrue(text(r).contains("sketch:read"));
        assertEquals(0, sketchToolCalls.get());
    }

    @Test
    void unknownToolIsAProtocolError() throws Exception {
        JsonNode r = send(call("drop_database", "{}"), ctx("sketch:read"));
        assertEquals(McpProtocol.INVALID_PARAMS, r.at("/error/code").asInt());
    }

    @Test
    void recordsWhichToolWasCalledForTheAuditLog() throws Exception {
        send(call("list_things", "{}"), ctx("sketch:read"));
        assertEquals(List.of("tools/call list_things"), audit);
    }

    // ---- argument validation ----------------------------------------------------------------

    @Test
    void validArgumentsAreAppliedWithDefaults() throws Exception {
        JsonNode r = send(call("list_things", "{\"size\":5}"), ctx("sketch:read"));
        assertFalse(r.at("/result/isError").asBoolean());
        JsonNode out = JSON.readTree(text(r));
        assertEquals("u1", out.get("user").asText());
        assertEquals(5, out.get("size").asInt());
        assertEquals("name", out.get("sortBy").asText(), "declared default");
    }

    @Test
    void invalidArgumentsNeverReachTheHandler() throws Exception {
        String[] bad = {
                "{\"size\":5000}", "{\"size\":0}", "{\"size\":\"5\"}", "{\"size\":2.5}",
                "{\"thingId\":\"../admin/v1/users\"}", "{\"thingId\":\"a b\"}", "{\"thingId\":5}",
                "{\"sortBy\":\"password\"}", "{\"q\":\"too long\"}", "{\"nope\":1}", "[1]", "\"x\"",
        };
        for (String args : bad) {
            JsonNode r = send(call("list_things", args), ctx("sketch:read"));
            assertTrue(r.at("/result/isError").asBoolean(), args);
        }
        assertEquals(0, sketchToolCalls.get());
    }

    @Test
    void requiredArgumentsAreEnforced() throws Exception {
        assertTrue(send(call("get_dataset", "{}"), ctx("dataset:read")).at("/result/isError").asBoolean());
        assertFalse(send(call("get_dataset", "{\"datasetId\":\"abc-123\"}"), ctx("dataset:read")).at("/result/isError").asBoolean());
    }

    @Test
    void theAdvertisedSchemaMirrorsTheValidation() throws Exception {
        JsonNode tools = send("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", ctx("sketch:read")).at("/result/tools");
        JsonNode schema = tools.get(0).get("inputSchema");
        assertFalse(schema.get("additionalProperties").asBoolean());
        assertEquals(25, schema.at("/properties/size/maximum").asInt());
        assertEquals("^[A-Za-z0-9_-]{1,64}$", schema.at("/properties/thingId/pattern").asText());
        assertTrue(tools.get(0).at("/annotations/readOnlyHint").asBoolean());
        assertFalse(tools.get(0).at("/annotations/destructiveHint").asBoolean());
    }

    // ---- error hygiene ------------------------------------------------------------------------

    @Test
    void controllerStatusErrorsAreMappedAndTheReasonIsNeverRelayed() throws Exception {
        JsonNode r = send(call("forbidden_inside", "{}"), ctx("sketch:read"));
        assertTrue(r.at("/result/isError").asBoolean());
        assertFalse(text(r).contains("row 42"));
        assertTrue(text(r).contains("Not allowed"));
    }

    @Test
    void unexpectedExceptionsBecomeAGenericMessage() throws Exception {
        JsonNode r = send(call("boom", "{}"), ctx("sketch:read"));
        assertTrue(r.at("/result/isError").asBoolean());
        assertFalse(text(r).contains("hunter2"));
        assertFalse(text(r).contains("jdbc"));
    }

    @Test
    void oversizedResultsAreRefusedInsteadOfFloodingTheModel() throws Exception {
        JsonNode r = send(call("huge", "{}"), ctx("sketch:read"));
        assertTrue(r.at("/result/isError").asBoolean());
        assertTrue(text(r).length() < 300);
    }

    @Test
    void duplicateToolNamesFailStartup() {
        McpToolProvider a = () -> List.of(McpTool.readOnly("x", "x", "x", "sketch:read", List.of(), (caller, args) -> null));
        McpToolProvider b = () -> List.of(McpTool.readOnly("x", "x", "x", "sketch:read", List.of(), (caller, args) -> null));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> new McpToolRegistry(List.of(a, b)));
    }

    @Test
    void anImageResultIsReturnedAsMcpImageContentWithACaption() throws Exception {
        JsonNode r = send(call("picture", "{}"), ctx("sketch:read"));
        assertFalse(r.at("/result/isError").asBoolean());
        assertEquals("image", r.at("/result/content/0/type").asText());
        assertEquals("image/png", r.at("/result/content/0/mimeType").asText());
        assertEquals("AQID", r.at("/result/content/0/data").asText(), "base64 of the PNG bytes");
        assertEquals("text", r.at("/result/content/1/type").asText());
        assertEquals("a tiny picture", r.at("/result/content/1/text").asText());
    }

    @Test
    void anOversizedImageIsRefusedInsteadOfBeingSent() throws Exception {
        JsonNode r = send(call("huge_picture", "{}"), ctx("sketch:read"));
        assertTrue(r.at("/result/isError").asBoolean());
        assertTrue(text(r).contains("too large"));
    }

    @Test
    void expensiveToolsShareAStrictRateLimit() throws Exception {
        // the limiter in setUp allows 2 heavy calls per minute
        assertFalse(send(call("picture", "{}"), ctx("sketch:read")).at("/result/isError").asBoolean());
        assertFalse(send(call("picture", "{}"), ctx("sketch:read")).at("/result/isError").asBoolean());
        JsonNode third = send(call("picture", "{}"), ctx("sketch:read"));
        assertTrue(third.at("/result/isError").asBoolean());
        assertTrue(text(third).contains("renders"));
        // ordinary tools are not affected
        assertFalse(send(call("list_things", "{}"), ctx("sketch:read")).at("/result/isError").asBoolean());
    }
}
