package dev.kickcat.flashbackmcp.relay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/** Runs a real relay on ephemeral ports with a fake game client and an MCP client over HTTP. */
class RelayEndToEndTest {

    @TempDir
    Path dir;

    private RelayMain.Relay relay;
    private RelayConfig config;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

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
        this.relay.stop();
    }

    private HttpResponse<String> post(int port, String path, String body, String token) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(40))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return this.http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JsonObject mcp(String body) throws Exception {
        HttpResponse<String> response = post(this.relay.mcpPort(), "/mcp", body, this.config.token);
        assertEquals(200, response.statusCode(), response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static String toolCall(int id, String name, String args) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"tools/call\",\"params\":{\"name\":\"" + name + "\",\"arguments\":" + args + "}}";
    }

    @Test
    void rejectsWrongToken() throws Exception {
        assertEquals(401, post(this.relay.mcpPort(), "/mcp", "{}", "wrong").statusCode());
        assertEquals(401, post(this.relay.gamePort(), "/game/hello", "{}", null).statusCode());
    }

    @Test
    void offlineGameGivesFastErrorAndRelayToolsStillWork() throws Exception {
        JsonObject status = mcp(toolCall(1, "relay_status", "{}"));
        assertTrue(status.getAsJsonObject("result").getAsJsonArray("content").get(0).getAsJsonObject()
            .get("text").getAsString().contains("\"online\": false"));

        long t0 = System.currentTimeMillis();
        JsonObject offline = mcp(toolCall(2, "get_status", "{}"));
        assertTrue(System.currentTimeMillis() - t0 < 2000, "offline error must be fast");
        JsonObject result = offline.getAsJsonObject("result");
        assertTrue(result.get("isError").getAsBoolean());
        assertTrue(result.toString().contains("game offline"));
    }

    @Test
    void forwardsCallsToTheGameAndBack() throws Exception {
        // Fake game says hello with one tool.
        JsonObject hello = new JsonObject();
        JsonObject client = new JsonObject();
        client.addProperty("modVersion", "test");
        hello.add("client", client);
        JsonArray tools = new JsonArray();
        JsonObject tool = new JsonObject();
        tool.addProperty("name", "get_status");
        tool.addProperty("description", "status");
        tool.add("inputSchema", JsonParser.parseString("{\"type\":\"object\",\"properties\":{}}"));
        tools.add(tool);
        hello.add("tools", tools);
        HttpResponse<String> helloResponse = post(this.relay.gamePort(), "/game/hello", hello.toString(), this.config.token);
        assertEquals(200, helloResponse.statusCode());
        String session = JsonParser.parseString(helloResponse.body()).getAsJsonObject().get("session").getAsString();

        // Game loop in the background: poll once, answer, done.
        AtomicBoolean answered = new AtomicBoolean();
        Thread game = new Thread(() -> {
            try {
                HttpResponse<String> poll = this.http.send(HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + this.relay.gamePort() + "/game/poll?session=" + session))
                    .header("Authorization", "Bearer " + this.config.token).timeout(Duration.ofSeconds(40)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
                JsonObject call = JsonParser.parseString(poll.body()).getAsJsonObject();
                JsonObject body = new JsonObject();
                body.addProperty("id", call.get("id").getAsString());
                body.add("result", ToolResults.text("tick=" + call.get("name").getAsString()));
                post(this.relay.gamePort(), "/game/result?session=" + session, body.toString(), this.config.token);
                answered.set(true);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });
        game.start();

        JsonObject list = mcp("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        assertTrue(list.toString().contains("\"get_status\""));
        assertTrue(list.toString().contains("\"relay_status\""));

        JsonObject response = mcp(toolCall(2, "get_status", "{}"));
        game.join(10_000);
        assertTrue(answered.get());
        assertEquals("tick=get_status", response.getAsJsonObject("result").getAsJsonArray("content")
            .get(0).getAsJsonObject().get("text").getAsString());

        // Cache upload is readable through MCP.
        post(this.relay.gamePort(), "/game/cache?session=" + session, "{\"key\":\"scan:abc\",\"value\":{\"highlights\":3}}", this.config.token);
        JsonObject cached = mcp(toolCall(3, "get_cached", "{\"key\":\"scan:abc\"}"));
        assertTrue(cached.toString().contains("highlights"));

        // Unknown session is told to say hello again.
        assertEquals(409, post(this.relay.gamePort(), "/game/result?session=nope", "{}", this.config.token).statusCode());
    }

    @Test
    void toolListSurvivesRestart() throws Exception {
        post(this.relay.gamePort(), "/game/hello",
            "{\"client\":{},\"tools\":[{\"name\":\"seek\",\"description\":\"d\",\"inputSchema\":{\"type\":\"object\"}}]}",
            this.config.token);
        this.relay.stop();
        this.relay = RelayMain.Relay.start(this.config);
        JsonObject list = mcp("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}");
        assertTrue(list.toString().contains("\"seek\""), "cached tool list shown while the game is offline");
    }
}
