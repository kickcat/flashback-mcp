package dev.kickcat.flashbackmcp.common.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.McpHttpServer;
import dev.kickcat.flashbackmcp.common.mcp.McpJsonRpc;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class StdioBridgeTest {

    @TempDir
    Path dir;

    private McpHttpServer server;

    @AfterEach
    void stop() {
        if (this.server != null) {
            this.server.stop();
        }
    }

    private int startGame(String token) throws Exception {
        ToolHost host = new ToolHost() {
            @Override
            public JsonArray listTools() {
                JsonObject tool = new JsonObject();
                tool.addProperty("name", "get_status");
                tool.addProperty("description", "status");
                tool.add("inputSchema", new JsonObject());
                JsonArray tools = new JsonArray();
                tools.add(tool);
                return tools;
            }

            @Override
            public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
                return CompletableFuture.completedFuture(ToolResults.text("online: " + name + " " + arguments));
            }
        };
        this.server = new McpHttpServer("127.0.0.1", 0, "/mcp", token, new McpJsonRpc(host, 5000));
        this.server.start();
        return this.server.port();
    }

    private Path writeConnection(int port, String token) throws Exception {
        Path file = this.dir.resolve("connection.json");
        Files.writeString(file, "{\n  \"url\": \"http://127.0.0.1:" + port + "/mcp\",\n  \"token\": \"" + token + "\",\n  \"modVersion\": \"0.2.0\"\n}");
        return file;
    }

    private static JsonObject json(String s) {
        return JsonParser.parseString(s).getAsJsonObject();
    }

    @Test
    void forwardsToTheGame() throws Exception {
        int port = startGame("tok12345678");
        StdioBridge bridge = new StdioBridge(writeConnection(port, "tok12345678"), null, System.out);
        JsonObject init = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"clientInfo\":{\"name\":\"t\"}}}"));
        assertEquals("flashback-mcp", init.getAsJsonObject("result").getAsJsonObject("serverInfo").get("name").getAsString());
        assertNull(bridge.handle("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}"));
        JsonObject call = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":\"a-7\",\"method\":\"tools/call\",\"params\":{\"name\":\"get_status\",\"arguments\":{\"id\":99}}}"));
        assertEquals("a-7", call.get("id").getAsString());
        assertTrue(call.getAsJsonObject("result").getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString().startsWith("online: get_status"));
        JsonObject tools = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"));
        assertEquals(2, tools.getAsJsonObject("result").getAsJsonArray("tools").size()); // get_guide + get_status
    }

    @Test
    void answersWhileTheGameIsClosed() throws Exception {
        Path connection = writeConnection(1, "tok12345678"); // nothing listens on port 1
        Files.writeString(this.dir.resolve("tools-full.json"), "[{\"name\":\"get_status\",\"description\":\"x\",\"inputSchema\":{}}]");
        StdioBridge bridge = new StdioBridge(connection, null, System.out);
        JsonObject init = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\"}}"));
        assertEquals("2025-03-26", init.getAsJsonObject("result").get("protocolVersion").getAsString());
        JsonObject tools = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}"));
        assertEquals("get_status", tools.getAsJsonObject("result").getAsJsonArray("tools").get(0).getAsJsonObject().get("name").getAsString());
        JsonObject call = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"get_status\"}}"));
        assertTrue(call.getAsJsonObject("result").get("isError").getAsBoolean());
        assertTrue(call.toString().contains("game offline"));

        StdioBridge missing = new StdioBridge(this.dir.resolve("nope.json"), "core", System.out);
        JsonObject empty = json(missing.handle("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/list\"}"));
        assertEquals(0, empty.getAsJsonObject("result").getAsJsonArray("tools").size());
    }

    @Test
    void reportsAWrongToken() throws Exception {
        int port = startGame("righttoken1");
        StdioBridge bridge = new StdioBridge(writeConnection(port, "wrongtoken1"), null, System.out);
        JsonObject call = json(bridge.handle("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"get_status\"}}"));
        assertTrue(call.toString().contains("rejected the token"), call.toString());
    }

    @Test
    void stdioLoopWritesOneLinePerResponse() throws Exception {
        int port = startGame("tok12345678");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        StdioBridge bridge = new StdioBridge(writeConnection(port, "tok12345678"), "core", new PrintStream(out, true, StandardCharsets.UTF_8));
        String input = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}\n\n{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}\n"
            + "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"get_status\",\"arguments\":{\"text\":\"สวัสดี\"}}}\n";
        bridge.run(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        String[] lines = out.toString(StandardCharsets.UTF_8).trim().split("\n");
        assertEquals(2, lines.length, String.join(" / ", lines));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("สวัสดี"));
    }

    @Test
    void topLevelParserIgnoresNestedIds() {
        Map<String, String> top = StdioBridge.topLevel("{\"params\":{\"id\":5,\"s\":\"a\\\"}\"},\"method\":\"tools/call\",\"id\":42}");
        assertEquals("42", top.get("id"));
        assertEquals("tools/call", StdioBridge.unquote(top.get("method")));
    }

    @Test
    void refusesForeignHostAndOrigin() throws Exception {
        int port = startGame("tok12345678");
        assertEquals(403, rawStatus(port, "evil.example.com:" + port, null));
        assertEquals(403, rawStatus(port, "127.0.0.1:" + port, "https://evil.example.com"));
        assertEquals(200, rawStatus(port, "localhost:" + port, null));
    }

    private static int rawStatus(int port, String host, String origin) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        try (Socket socket = new Socket("127.0.0.1", port)) {
            OutputStream out = socket.getOutputStream();
            String request = "POST /mcp HTTP/1.1\r\nHost: " + host + "\r\n"
                + (origin != null ? "Origin: " + origin + "\r\n" : "")
                + "Authorization: Bearer tok12345678\r\nContent-Type: application/json\r\nContent-Length: " + body.length()
                + "\r\nConnection: close\r\n\r\n" + body;
            out.write(request.getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = socket.getInputStream();
            String status = new String(in.readNBytes(12), StandardCharsets.UTF_8);
            return Integer.parseInt(status.substring(9, 12));
        }
    }
}
