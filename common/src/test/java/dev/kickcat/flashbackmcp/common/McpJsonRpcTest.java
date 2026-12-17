package dev.kickcat.flashbackmcp.common;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class McpJsonRpcTest {

    private final ToolHost host = new ToolHost() {
        @Override
        public JsonArray listTools() {
            JsonArray tools = new JsonArray();
            JsonObject tool = new JsonObject();
            tool.addProperty("name", "echo");
            tool.addProperty("description", "Echo");
            tool.add("inputSchema", Schema.object().string("text", "Text").required("text").build());
            tools.add(tool);
            return tools;
        }

        @Override
        public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
            if (name.equals("slow")) {
                return new CompletableFuture<>(); // never completes
            }
            return CompletableFuture.completedFuture(ToolResults.text(arguments.get("text").getAsString()));
        }
    };

    private final McpJsonRpc rpc = new McpJsonRpc(this.host, 300);

    private JsonObject call(String json) {
        String response = this.rpc.handle(json);
        assertNotNull(response);
        return JsonParser.parseString(response).getAsJsonObject();
    }

    @Test
    void initializeNegotiatesVersion() {
        JsonObject response = call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        JsonObject result = response.getAsJsonObject("result");
        assertEquals("2025-06-18", result.get("protocolVersion").getAsString());
        assertTrue(result.getAsJsonObject("capabilities").has("tools"));

        JsonObject unknown = call("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}");
        assertEquals(McpJsonRpc.SUPPORTED_PROTOCOL_VERSIONS.get(0), unknown.getAsJsonObject("result").get("protocolVersion").getAsString());
    }

    @Test
    void notificationsGetNoResponse() {
        assertNull(this.rpc.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
    }

    @Test
    void listsAndCallsTools() {
        JsonObject list = call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/list\"}");
        JsonArray listed = list.getAsJsonObject("result").getAsJsonArray("tools");
        assertEquals("get_guide", listed.get(0).getAsJsonObject().get("name").getAsString());
        assertEquals("echo", listed.get(1).getAsJsonObject().get("name").getAsString());

        JsonObject result = call("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"hi\"}}}");
        // the first working tool call of a session carries the main guide in front of its own result
        var content = result.getAsJsonObject("result").getAsJsonArray("content");
        assertEquals(2, content.size());
        assertTrue(content.get(0).getAsJsonObject().get("text").getAsString().contains("main guide"));
        assertEquals("hi", content.get(1).getAsJsonObject().get("text").getAsString());

        // ...and only the first one
        JsonObject again = call("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"yo\"}}}");
        var second = again.getAsJsonObject("result").getAsJsonArray("content");
        assertEquals(1, second.size());
        assertEquals("yo", second.get(0).getAsJsonObject().get("text").getAsString());
    }

    @Test
    void slowToolTimesOutAsToolError() {
        JsonObject result = call("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"slow\",\"arguments\":{}}}");
        assertTrue(result.getAsJsonObject("result").get("isError").getAsBoolean());
    }

    @Test
    void unknownMethodAndBadJson() {
        assertEquals(-32601, call("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"nope\"}").getAsJsonObject("error").get("code").getAsInt());
        assertEquals(-32700, call("{not json").getAsJsonObject("error").get("code").getAsInt());
    }
}
