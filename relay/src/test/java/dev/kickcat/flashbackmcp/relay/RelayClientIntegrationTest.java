package dev.kickcat.flashbackmcp.relay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.common.relay.RelayClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The mod's real RelayClient against a real relay, driven by an MCP client over HTTP. */
class RelayClientIntegrationTest {

    @TempDir
    Path dir;

    private RelayMain.Relay relay;
    private RelayConfig config;
    private RelayClient client;
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    /** Stand-in for the game's ToolRegistry. */
    private static final class FakeGame implements ToolHost {
        @Override
        public JsonArray listTools() {
            JsonArray tools = new JsonArray();
            JsonObject echo = new JsonObject();
            echo.addProperty("name", "echo");
            echo.addProperty("description", "Echoes text");
            echo.add("inputSchema", Schema.object().string("text", "Text").required("text").build());
            tools.add(echo);
            JsonObject image = new JsonObject();
            image.addProperty("name", "image");
            image.addProperty("description", "Returns an image");
            image.add("inputSchema", Schema.object().build());
            tools.add(image);
            return tools;
        }

        @Override
        public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
            return switch (name) {
                case "echo" -> CompletableFuture.supplyAsync(() -> ToolResults.text("echo: " + arguments.get("text").getAsString()));
                case "image" -> {
                    JsonObject result = ToolResults.text("frame");
                    ToolResults.add(result, ToolResults.imageContent(new byte[200_000], "image/jpeg"));
                    yield CompletableFuture.completedFuture(result);
                }
                default -> CompletableFuture.completedFuture(ToolResults.error("unknown " + name));
            };
        }

        @Override
        public String instructions() {
            return "fake game instructions";
        }
    }

    @BeforeEach
    void start() throws Exception {
        this.config = RelayConfig.loadOrCreate(this.dir.resolve("config.json"));
        this.config.mcpPort = 0;
        this.config.gamePort = 0;
        this.config.gameBind = "127.0.0.1";
        this.config.callTimeoutMillis = 10_000;
        this.relay = RelayMain.Relay.start(this.config);
    }

    @AfterEach
    void stop() {
        if (this.client != null) {
            this.client.stop();
        }
        this.relay.stop();
    }

    private RelayClient connect(String token) throws Exception {
        RelayClient c = new RelayClient("http://127.0.0.1:" + this.relay.gamePort(), token, new FakeGame(), JsonObject::new,
            new RelayClient.Listener() {
                @Override
                public void info(String message) {
                    RelayClientIntegrationTest.this.events.add("info " + message);
                }

                @Override
                public void error(String message, Throwable cause) {
                    RelayClientIntegrationTest.this.events.add("error " + message);
                }
            });
        c.start();
        return c;
    }

    private JsonObject mcp(String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + this.relay.mcpPort() + "/mcp"))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("Authorization", "Bearer " + this.config.token)
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response = this.http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private void awaitConnected(RelayClient c) throws InterruptedException {
        for (int i = 0; i < 100 && !c.isConnected(); i++) {
            Thread.sleep(50);
        }
        assertTrue(c.isConnected(), "client did not connect: " + c.status() + " " + this.events);
    }

    @Test
    void realClientServesToolsThroughRelay() throws Exception {
        this.client = connect(this.config.token);
        awaitConnected(this.client);

        JsonObject init = mcp("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}");
        assertTrue(init.getAsJsonObject("result").get("instructions").getAsString().contains("fake game instructions"));

        JsonObject list = mcp("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        String names = list.getAsJsonObject("result").getAsJsonArray("tools").toString();
        assertTrue(names.contains("\"echo\""), names);
        assertTrue(names.contains("\"relay_status\""), names);

        JsonObject echo = mcp("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"สวัสดี\"}}}");
        assertEquals("echo: สวัสดี", echo.getAsJsonObject("result").getAsJsonArray("content").asList().getLast().getAsJsonObject().get("text").getAsString());

        // Several calls at once (long-poll hands them out one by one).
        List<CompletableFuture<JsonObject>> parallel = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            int n = i;
            parallel.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return mcp("{\"jsonrpc\":\"2.0\",\"id\":" + (10 + n) + ",\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"" + n + "\"}}}");
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }));
        }
        for (int i = 0; i < 6; i++) {
            assertEquals("echo: " + i, parallel.get(i).get().getAsJsonObject("result").getAsJsonArray("content").get(0)
                .getAsJsonObject().get("text").getAsString());
        }

        JsonObject image = mcp("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"image\",\"arguments\":{}}}");
        JsonObject imageContent = image.getAsJsonObject("result").getAsJsonArray("content").get(1).getAsJsonObject();
        assertEquals("image", imageContent.get("type").getAsString());
        assertTrue(imageContent.get("data").getAsString().length() > 200_000);

        // Cache upload is readable through the relay's own tools.
        JsonObject value = new JsonObject();
        value.addProperty("highlights", 3);
        this.client.uploadCache("scan-test", value);
        String cached = null;
        for (int i = 0; i < 50; i++) {
            JsonObject got = mcp("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"get_cached\",\"arguments\":{\"key\":\"scan-test\"}}}");
            cached = got.getAsJsonObject("result").getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
            if (cached.contains("highlights")) {
                break;
            }
            Thread.sleep(50);
        }
        assertTrue(cached.contains("\"highlights\": 3"), cached);
    }

    @Test
    void clientReconnectsAfterRelayRestart() throws Exception {
        this.client = connect(this.config.token);
        awaitConnected(this.client);
        int gamePort = this.relay.gamePort();
        this.relay.stop();
        this.config.gamePort = gamePort;
        this.relay = RelayMain.Relay.start(this.config);
        // The client sees 409 (unknown session) or a connection error and says hello again.
        JsonObject echo = null;
        for (int i = 0; i < 100; i++) {
            Thread.sleep(100);
            JsonObject status = mcp("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"relay_status\",\"arguments\":{}}}");
            if (status.toString().contains("\\\"online\\\": true")) {
                echo = mcp("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\",\"arguments\":{\"text\":\"back\"}}}");
                break;
            }
        }
        assertNotNull(echo, "client never reconnected: " + this.client.status() + " " + this.events);
        assertEquals("echo: back", echo.getAsJsonObject("result").getAsJsonArray("content").asList().getLast().getAsJsonObject().get("text").getAsString());
    }

    @Test
    void wrongTokenIsReported() throws Exception {
        this.client = connect("bad-token");
        for (int i = 0; i < 60 && !this.client.status().contains("token"); i++) {
            Thread.sleep(50);
        }
        assertTrue(this.client.status().contains("rejected the token"), this.client.status());
        assertFalse(this.client.isConnected());
    }
}
