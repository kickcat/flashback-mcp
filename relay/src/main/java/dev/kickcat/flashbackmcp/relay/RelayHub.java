package dev.kickcat.flashbackmcp.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.common.relay.RelayProtocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Core relay state: the connected game session, the queue of calls waiting for it, and the
 * on-disk cache that keeps the tool list and scan results available while the game is off.
 */
public final class RelayHub implements ToolHost {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public record PendingCall(String id, String name, JsonObject arguments) {
    }

    private final Path dataDir;
    private final Path cacheDir;

    private volatile String session;
    private volatile JsonObject clientInfo = new JsonObject();
    private volatile JsonArray gameTools = new JsonArray();
    private volatile String gameInstructions;
    private volatile long lastSeenMillis;

    private final LinkedBlockingQueue<PendingCall> queue = new LinkedBlockingQueue<>();
    private final Map<String, CompletableFuture<JsonObject>> inFlight = new ConcurrentHashMap<>();

    public RelayHub(Path dataDir) throws IOException {
        this.dataDir = dataDir;
        this.cacheDir = dataDir.resolve("cache");
        Files.createDirectories(this.cacheDir);
        loadPersisted();
    }

    // ---------------------------------------------------------------- game side

    public synchronized String hello(JsonObject body) {
        // A new hello replaces any previous session: calls waiting on the old one fail fast.
        failAll("The game reconnected before answering");
        this.session = UUID.randomUUID().toString();
        this.clientInfo = body.has("client") ? body.getAsJsonObject("client") : new JsonObject();
        this.gameTools = body.has("tools") ? body.getAsJsonArray("tools") : new JsonArray();
        this.gameInstructions = body.has("instructions") && !body.get("instructions").isJsonNull()
            ? body.get("instructions").getAsString() : null;
        this.lastSeenMillis = System.currentTimeMillis();
        persistTools();
        return this.session;
    }

    public boolean isSession(String candidate) {
        return candidate != null && candidate.equals(this.session);
    }

    /** Waits up to the hold time for the next call. Returns null when nothing arrived. */
    public PendingCall poll(long holdMillis) throws InterruptedException {
        this.lastSeenMillis = System.currentTimeMillis();
        PendingCall call = this.queue.poll(holdMillis, TimeUnit.MILLISECONDS);
        this.lastSeenMillis = System.currentTimeMillis();
        return call;
    }

    public void result(String id, JsonObject result) {
        this.lastSeenMillis = System.currentTimeMillis();
        CompletableFuture<JsonObject> future = this.inFlight.remove(id);
        if (future != null) {
            future.complete(result);
        }
    }

    public synchronized void bye() {
        this.session = null;
        this.lastSeenMillis = 0;
        failAll("The game disconnected");
    }

    public void putCache(String key, JsonElement value) throws IOException {
        Files.writeString(cacheFile(key), GSON.toJson(value));
    }

    public boolean isOnline() {
        return this.session != null
            && System.currentTimeMillis() - this.lastSeenMillis < RelayProtocol.OFFLINE_AFTER_MILLIS;
    }

    // ---------------------------------------------------------------- MCP side

    @Override
    public JsonArray listTools() {
        JsonArray tools = new JsonArray();
        tools.add(tool("relay_status",
            "Shows whether Minecraft (with flashback-mcp) is connected to the relay, when it was last seen, and which game/mod versions it runs. Works while the game is off.",
            Schema.object().build()));
        tools.add(tool("list_cached",
            "Lists data the game uploaded to the relay cache (for example scan results per replay). Works while the game is off, so shots can be planned before the computer is turned on.",
            Schema.object().build()));
        tools.add(tool("get_cached",
            "Reads one cached entry by key (see list_cached). Works while the game is off.",
            Schema.object().string("key", "Cache key from list_cached").required("key").build()));
        tools.addAll(this.gameTools);
        return tools;
    }

    @Override
    public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
        switch (name) {
            case "relay_status" -> {
                return CompletableFuture.completedFuture(ToolResults.json(status()));
            }
            case "list_cached" -> {
                return CompletableFuture.completedFuture(ToolResults.json(listCached()));
            }
            case "get_cached" -> {
                String key = arguments.has("key") ? arguments.get("key").getAsString() : "";
                return CompletableFuture.completedFuture(getCached(key));
            }
            default -> {
            }
        }

        if (!isOnline()) {
            return CompletableFuture.completedFuture(ToolResults.error(
                "game offline: Minecraft with flashback-mcp is not connected to the relay"
                    + (this.lastSeenMillis > 0 ? " (last seen " + Instant.ofEpochMilli(this.lastSeenMillis) + ")" : "")
                    + ". Cached data is still available through list_cached/get_cached."));
        }

        String id = UUID.randomUUID().toString();
        CompletableFuture<JsonObject> future = new CompletableFuture<>();
        this.inFlight.put(id, future);
        this.queue.add(new PendingCall(id, name, arguments));
        // Do not leak futures if the MCP side gives up.
        future.orTimeout(10, TimeUnit.MINUTES).whenComplete((r, t) -> this.inFlight.remove(id));
        return future;
    }

    @Override
    public String serverName() {
        return "flashback-mcp-relay";
    }

    @Override
    public String instructions() {
        String base = "flashback-mcp relay: forwards tools to Minecraft/Flashback running on the user's home computer. "
            + "If a tool says 'game offline', the computer or game is off; use relay_status and the cache tools instead.";
        return this.gameInstructions == null ? base : base + "\n\n" + this.gameInstructions;
    }

    public JsonObject status() {
        JsonObject status = new JsonObject();
        status.addProperty("online", isOnline());
        status.addProperty("lastSeen", this.lastSeenMillis > 0 ? Instant.ofEpochMilli(this.lastSeenMillis).toString() : "never");
        status.add("client", this.clientInfo);
        status.addProperty("gameToolCount", this.gameTools.size());
        status.addProperty("queuedCalls", this.queue.size());
        return status;
    }

    // ---------------------------------------------------------------- internals

    private JsonArray listCached() {
        JsonArray entries = new JsonArray();
        try (Stream<Path> files = Files.list(this.cacheDir)) {
            files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().forEach(p -> {
                JsonObject entry = new JsonObject();
                String file = p.getFileName().toString();
                entry.addProperty("key", file.substring(0, file.length() - ".json".length()));
                try {
                    entry.addProperty("bytes", Files.size(p));
                    entry.addProperty("modified", Files.getLastModifiedTime(p).toInstant().toString());
                } catch (IOException ignored) {
                }
                entries.add(entry);
            });
        } catch (IOException ignored) {
        }
        return entries;
    }

    private JsonObject getCached(String key) {
        Path file = cacheFile(key);
        if (!Files.exists(file)) {
            return ToolResults.error("No cached entry with key '" + key + "'");
        }
        try {
            return ToolResults.text(Files.readString(file));
        } catch (IOException e) {
            return ToolResults.error("Could not read cache entry: " + e.getMessage());
        }
    }

    Path cacheFile(String key) {
        String safe = key.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safe.isEmpty() || safe.startsWith(".")) {
            safe = "_" + safe;
        }
        return this.cacheDir.resolve(safe + ".json");
    }

    private void failAll(String reason) {
        this.queue.clear();
        for (CompletableFuture<JsonObject> future : this.inFlight.values()) {
            future.complete(ToolResults.error(reason));
        }
        this.inFlight.clear();
    }

    private void persistTools() {
        JsonObject saved = new JsonObject();
        saved.add("client", this.clientInfo);
        saved.add("tools", this.gameTools);
        if (this.gameInstructions != null) {
            saved.addProperty("instructions", this.gameInstructions);
        }
        try {
            Files.writeString(this.dataDir.resolve("game-tools.json"), GSON.toJson(saved));
        } catch (IOException ignored) {
        }
    }

    private void loadPersisted() {
        Path file = this.dataDir.resolve("game-tools.json");
        if (!Files.exists(file)) {
            return;
        }
        try {
            JsonObject saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            if (saved.has("client")) {
                this.clientInfo = saved.getAsJsonObject("client");
            }
            if (saved.has("tools")) {
                this.gameTools = saved.getAsJsonArray("tools");
            }
            if (saved.has("instructions")) {
                this.gameInstructions = saved.get("instructions").getAsString();
            }
        } catch (Exception ignored) {
        }
    }

    private static JsonObject tool(String name, String description, JsonObject schema) {
        JsonObject tool = new JsonObject();
        tool.addProperty("name", name);
        tool.addProperty("description", description);
        tool.add("inputSchema", schema);
        return tool;
    }
}
