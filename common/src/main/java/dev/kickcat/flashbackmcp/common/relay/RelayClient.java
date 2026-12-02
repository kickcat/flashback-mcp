package dev.kickcat.flashbackmcp.common.relay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Connects out to the relay and long-polls it for tool calls. Uses HttpURLConnection (java.base)
 * so it works on any Java runtime the launcher ships.
 */
public final class RelayClient {

    /** Receives connection events (shown in the in-game log). */
    public interface Listener {
        void info(String message);

        void error(String message, Throwable cause);
    }

    private final String baseUrl;
    private final String token;
    private final ToolHost host;
    private final Supplier<JsonObject> clientInfo;
    private final Listener listener;
    private final ExecutorService workers = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "flashback-mcp-call");
        t.setDaemon(true);
        return t;
    });

    private volatile boolean running = false;
    private volatile String session;
    private volatile String status = "Not started";
    private Thread thread;

    public RelayClient(String baseUrl, String token, ToolHost host, Supplier<JsonObject> clientInfo, Listener listener) {
        this.listener = listener;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.host = host;
        this.clientInfo = clientInfo;
    }

    public boolean isConnected() {
        return this.session != null;
    }

    public String status() {
        return this.status;
    }

    public void start() {
        if (this.running) {
            return;
        }
        this.running = true;
        this.thread = new Thread(this::loop, "flashback-mcp-relay");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    public void stop() {
        this.running = false;
        String current = this.session;
        if (current != null) {
            try {
                request("POST", RelayProtocol.BYE + "?session=" + enc(current), "{}", 3000);
            } catch (Exception ignored) {
            }
        }
        if (this.thread != null) {
            this.thread.interrupt();
        }
        this.workers.shutdownNow();
    }

    private void loop() {
        long backoff = 2000;
        while (this.running) {
            try {
                if (this.session == null) {
                    this.status = "Connecting to " + this.baseUrl + "...";
                    hello();
                    backoff = 2000;
                    this.status = "Connected to relay " + this.baseUrl;
                    this.listener.info("Connected to relay " + this.baseUrl);
                }
                pollOnce();
            } catch (UnauthorizedException e) {
                this.session = null;
                this.status = "Relay rejected the token. Set \"token\" in config/flashback-mcp.json to the relay's token.";
                sleep(30_000);
            } catch (Exception e) {
                if (this.session != null) {
                    this.listener.error("Lost relay connection: " + e.getMessage(), null);
                }
                this.session = null;
                this.status = "Relay unreachable (" + e.getClass().getSimpleName() + ": " + e.getMessage() + "), retrying";
                sleep(backoff);
                backoff = Math.min(60_000, backoff * 2);
            }
        }
    }

    private void hello() throws IOException {
        JsonObject body = new JsonObject();
        body.add("client", this.clientInfo.get());
        body.add("tools", this.host.listTools());
        if (this.host.instructions() != null) {
            body.addProperty("instructions", this.host.instructions());
        }
        Response response = request("POST", RelayProtocol.HELLO, body.toString(), 15_000);
        if (response.code != 200) {
            throw new IOException("hello returned HTTP " + response.code);
        }
        this.session = JsonParser.parseString(response.body).getAsJsonObject().get("session").getAsString();
    }

    private void pollOnce() throws IOException {
        Response response = request("GET", RelayProtocol.POLL + "?session=" + enc(this.session), null,
            (int) RelayProtocol.POLL_HOLD_MILLIS + 15_000);
        switch (response.code) {
            case 204 -> {
            }
            case 200 -> {
                JsonObject call = JsonParser.parseString(response.body).getAsJsonObject();
                String sessionAtCall = this.session;
                this.workers.submit(() -> handleCall(call, sessionAtCall));
            }
            case 409 -> this.session = null; // relay restarted: say hello again
            default -> throw new IOException("poll returned HTTP " + response.code);
        }
    }

    private void handleCall(JsonObject call, String sessionAtCall) {
        String id = call.get("id").getAsString();
        String name = call.get("name").getAsString();
        JsonObject arguments = call.has("arguments") && call.get("arguments").isJsonObject()
            ? call.getAsJsonObject("arguments") : new JsonObject();
        JsonObject result;
        try {
            result = this.host.callTool(name, arguments).get(110, TimeUnit.SECONDS);
        } catch (Exception e) {
            result = ToolResults.error("Tool '" + name + "' did not finish: " + e);
        }
        JsonObject body = new JsonObject();
        body.addProperty("id", id);
        body.add("result", result);
        try {
            request("POST", RelayProtocol.RESULT + "?session=" + enc(sessionAtCall), body.toString(), 60_000);
        } catch (Exception e) {
            this.listener.error("Could not send result of " + name + " to relay", e);
        }
    }

    /** Uploads data the relay keeps while the game is off (e.g. scan summaries). Best effort. */
    public void uploadCache(String key, JsonElement value) {
        String current = this.session;
        if (current == null) {
            return;
        }
        this.workers.submit(() -> {
            JsonObject body = new JsonObject();
            body.addProperty("key", key);
            body.add("value", value);
            try {
                request("POST", RelayProtocol.CACHE + "?session=" + enc(current), body.toString(), 60_000);
            } catch (Exception e) {
                this.listener.error("Could not upload " + key + " to relay cache", e);
            }
        });
    }

    private record Response(int code, String body) {
    }

    private static final class UnauthorizedException extends IOException {
        UnauthorizedException() {
            super("unauthorized");
        }
    }

    private Response request(String method, String path, String body, int timeoutMillis) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(this.baseUrl + path).toURL().openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(timeoutMillis);
        connection.setRequestProperty("Authorization", "Bearer " + this.token);
        connection.setRequestProperty("Accept", "application/json");
        if (body != null) {
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(bytes);
            }
        }
        int code = connection.getResponseCode();
        if (code == 401) {
            throw new UnauthorizedException();
        }
        String text = "";
        InputStream in = code >= 400 ? connection.getErrorStream() : (code == 204 ? null : connection.getInputStream());
        if (in != null) {
            try (in) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        connection.disconnect();
        return new Response(code, text);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
