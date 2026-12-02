package dev.kickcat.flashbackmcp.relay;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.kickcat.flashbackmcp.common.mcp.McpHttpServer;
import dev.kickcat.flashbackmcp.common.relay.RelayProtocol;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The HTTP endpoint the game connects to (long-poll). */
public final class GameEndpoint {

    private static final int MAX_BODY_BYTES = 64 * 1024 * 1024;

    private final HttpServer server;
    private final ExecutorService executor;
    private final RelayHub hub;
    private final String token;

    public GameEndpoint(String bindHost, int port, String token, RelayHub hub) throws IOException {
        this.hub = hub;
        this.token = token;
        this.server = HttpServer.create(new InetSocketAddress(bindHost, port), 0);
        // Polls block, so the pool needs room for a held poll plus result uploads.
        this.executor = Executors.newFixedThreadPool(16, runnable -> {
            Thread thread = new Thread(runnable, "flashback-mcp-game");
            thread.setDaemon(true);
            return thread;
        });
        this.server.setExecutor(this.executor);
        this.server.createContext("/game/", this::handle);
    }

    public void start() {
        this.server.start();
    }

    public void stop() {
        this.server.stop(0);
        this.executor.shutdownNow();
    }

    private long lastRejectLog;

    /** One line per connection event, for journalctl; wrong-token spam is limited to one per minute. */
    private synchronized void logEvent(String message) {
        if (message.startsWith("rejected")) {
            long now = System.currentTimeMillis();
            if (now - this.lastRejectLog < 60_000) {
                return;
            }
            this.lastRejectLog = now;
        }
        System.out.println(java.time.LocalDateTime.now().withNano(0) + " " + message);
    }

    public int port() {
        return this.server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!McpHttpServer.HttpAuth.bearerMatches(exchange.getRequestHeaders().getFirst("Authorization"), this.token)) {
                logEvent("rejected a game connection with a wrong token from " + exchange.getRemoteAddress().getAddress().getHostAddress());
                send(exchange, 401, "{\"error\":\"unauthorized\"}");
                return;
            }

            String path = exchange.getRequestURI().getPath();
            String session = queryParam(exchange.getRequestURI(), "session");

            if (path.equals(RelayProtocol.HELLO) && exchange.getRequestMethod().equals("POST")) {
                JsonObject body = readJson(exchange);
                String newSession = this.hub.hello(body);
                logEvent("game connected from " + exchange.getRemoteAddress().getAddress().getHostAddress() + " " + body.get("client"));
                JsonObject response = new JsonObject();
                response.addProperty("session", newSession);
                send(exchange, 200, response.toString());
                return;
            }

            if (!this.hub.isSession(session)) {
                send(exchange, 409, "{\"error\":\"unknown session, send hello again\"}");
                return;
            }

            switch (path) {
                case RelayProtocol.POLL -> {
                    RelayHub.PendingCall call = this.hub.poll(RelayProtocol.POLL_HOLD_MILLIS);
                    if (call == null) {
                        exchange.sendResponseHeaders(204, -1);
                    } else if (!this.hub.isSession(session)) {
                        // Session replaced while we waited: hand the call back unanswered.
                        this.hub.result(call.id(), dev.kickcat.flashbackmcp.common.mcp.ToolResults.error("The game reconnected; call again"));
                        send(exchange, 409, "{\"error\":\"session replaced\"}");
                    } else {
                        JsonObject response = new JsonObject();
                        response.addProperty("id", call.id());
                        response.addProperty("name", call.name());
                        response.add("arguments", call.arguments());
                        send(exchange, 200, response.toString());
                    }
                }
                case RelayProtocol.RESULT -> {
                    JsonObject body = readJson(exchange);
                    this.hub.result(body.get("id").getAsString(), body.getAsJsonObject("result"));
                    send(exchange, 200, "{\"ok\":true}");
                }
                case RelayProtocol.CACHE -> {
                    JsonObject body = readJson(exchange);
                    this.hub.putCache(body.get("key").getAsString(), body.get("value"));
                    send(exchange, 200, "{\"ok\":true}");
                }
                case RelayProtocol.BYE -> {
                    this.hub.bye();
                    logEvent("game disconnected");
                    send(exchange, 200, "{\"ok\":true}");
                }
                default -> send(exchange, 404, "{\"error\":\"not found\"}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            try {
                send(exchange, 400, "{\"error\":\"bad request\"}");
            } catch (IOException ignored) {
            }
        }
    }

    private static JsonObject readJson(HttpExchange exchange) throws IOException {
        byte[] data = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
        if (data.length > MAX_BODY_BYTES) {
            throw new IllegalArgumentException("body too large");
        }
        return JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String queryParam(URI uri, String name) {
        String query = uri.getRawQuery();
        if (query == null) {
            return null;
        }
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            if (eq > 0 && part.substring(0, eq).equals(name)) {
                return java.net.URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
