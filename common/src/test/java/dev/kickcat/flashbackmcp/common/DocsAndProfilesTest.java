package dev.kickcat.flashbackmcp.common;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class DocsAndProfilesTest {

    private final McpJsonRpc rpc = new McpJsonRpc(new ToolHost() {
        @Override
        public JsonArray listTools() {
            JsonArray tools = new JsonArray();
            for (String name : new String[]{"get_status", "make_shot", "set_track", "shaders"}) {
                JsonObject tool = new JsonObject();
                tool.addProperty("name", name);
                tool.addProperty("description", name);
                tool.add("inputSchema", new JsonObject());
                tools.add(tool);
            }
            return tools;
        }

        @Override
        public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
            return CompletableFuture.completedFuture(ToolResults.text("called " + name));
        }
    }, 2000);

    private JsonObject call(String body, String profile) {
        return JsonParser.parseString(this.rpc.handle(body, profile)).getAsJsonObject();
    }

    private Set<String> toolNames(String profile) {
        Set<String> names = new HashSet<>();
        for (JsonElement t : call("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", profile)
            .getAsJsonObject("result").getAsJsonArray("tools")) {
            names.add(t.getAsJsonObject().get("name").getAsString());
        }
        return names;
    }

    @Test
    void coreProfileHidesExtraTools() {
        assertEquals(Set.of("get_guide", "get_status", "make_shot", "set_track", "shaders"), toolNames("full"));
        assertEquals(Set.of("get_guide", "get_status", "make_shot"), toolNames("core"));
        this.rpc.setDefaultProfile("core");
        assertEquals(Set.of("get_guide", "get_status", "make_shot"), toolNames(null));
        assertEquals(5, toolNames("full").size());
    }

    @Test
    void guideToolServesBundledDocs() {
        JsonObject result = call("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"get_guide\",\"arguments\":{\"topic\":\"camera\"}}}", null)
            .getAsJsonObject("result");
        assertFalse(result.has("isError") && result.get("isError").getAsBoolean(), result.toString());
        String text = result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
        assertTrue(text.contains("Dolly zoom"), "camera techniques text");
        String guide = call("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"get_guide\",\"arguments\":{}}}", null)
            .getAsJsonObject("result").getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
        assertFalse(guide.startsWith("---"), "front matter stripped");
        assertTrue(guide.contains("Never export"));
    }

    @Test
    void resourcesAndPrompts() {
        JsonArray resources = call("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"resources/list\"}", null)
            .getAsJsonObject("result").getAsJsonArray("resources");
        assertEquals(6, resources.size());
        JsonObject read = call("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"resources/read\",\"params\":{\"uri\":\"flashback://docs/editing\"}}", null);
        assertTrue(read.getAsJsonObject("result").getAsJsonArray("contents").get(0).getAsJsonObject().get("text").getAsString().contains("180"));
        assertEquals(-32002, call("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"resources/read\",\"params\":{\"uri\":\"flashback://nope\"}}", null)
            .getAsJsonObject("error").get("code").getAsInt());

        JsonArray prompts = call("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"prompts/list\"}", null).getAsJsonObject("result").getAsJsonArray("prompts");
        assertTrue(prompts.size() >= 4);
        JsonObject prompt = call("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"prompts/get\",\"params\":{\"name\":\"showcase_build\",\"arguments\":{\"location\":\"10 64 -20\",\"mood\":\"sunset\"}}}", null)
            .getAsJsonObject("result");
        String text = prompt.getAsJsonArray("messages").get(0).getAsJsonObject().getAsJsonObject("content").get("text").getAsString();
        assertTrue(text.startsWith("Make a cinematic showcase of the build at 10 64 -20 with a sunset mood."), text.substring(0, 120));

        JsonObject init = call("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"clientInfo\":{\"name\":\"test-client\"}}}", null);
        JsonObject caps = init.getAsJsonObject("result").getAsJsonObject("capabilities");
        assertTrue(caps.has("resources") && caps.has("prompts"));
        assertEquals("test-client", this.rpc.lastClientName());
    }
}
