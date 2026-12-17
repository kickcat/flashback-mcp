package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Minimal MCP server-side JSON-RPC handling (no SDK): initialize, ping, tools/*, resources/*, prompts/*.
 * Transport-agnostic: give it a request body, get a response body (or null for notifications).
 * The get_guide tool, resources and prompts come from {@link Docs} and are answered here, so they
 * work in every host (game or relay) even while the game is offline.
 */
public final class McpJsonRpc {

    public static final List<String> SUPPORTED_PROTOCOL_VERSIONS = List.of(
        "2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");

    private final ToolHost host;
    private final long callTimeoutMillis;
    private volatile String defaultProfile = ToolProfiles.FULL;
    private volatile String lastClientName;
    private volatile long lastActivityMillis;
    /** True once the AI has been given the main guide in this session (see {@link #withGuide}). */
    private volatile boolean guideDelivered;
    /** Tools that do not need the guide first: status checks and the guide itself. */
    private static final java.util.Set<String> NO_GUIDE_NEEDED = java.util.Set.of(
        "get_status", "relay_status", "list_cached", "get_cached", "list_replays", "job_status", "list_jobs",
        "get_player_state", "stop_script", "script_status");

    public McpJsonRpc(ToolHost host, long callTimeoutMillis) {
        this.host = host;
        this.callTimeoutMillis = callTimeoutMillis;
    }

    /**
     * Handles one HTTP body. Returns the JSON response text, or null when the body held only
     * notifications/responses (the transport should then answer 202 Accepted).
     */
    public String handle(String body) {
        return handle(body, null);
    }

    /** Default tool profile for requests that do not name one (see {@link ToolProfiles}). */
    public void setDefaultProfile(String profile) {
        this.defaultProfile = ToolProfiles.normalize(profile);
    }

    /** Client name from the last initialize (e.g. "claude-code"), or null. */
    public String lastClientName() {
        return this.lastClientName;
    }

    /** When the last request arrived (epoch millis), 0 if never. */
    public long lastActivityMillis() {
        return this.lastActivityMillis;
    }

    /** Like {@link #handle(String)} with a tool profile ("full"/"core"; null = default). */
    public String handle(String body, String profile) {
        this.lastActivityMillis = System.currentTimeMillis();
        String effectiveProfile = profile == null ? this.defaultProfile : ToolProfiles.normalize(profile);
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(body);
        } catch (JsonParseException e) {
            return errorResponse(JsonNull.INSTANCE, -32700, "Parse error: " + e.getMessage()).toString();
        }

        if (parsed.isJsonArray()) {
            JsonArray responses = new JsonArray();
            for (JsonElement element : parsed.getAsJsonArray()) {
                JsonObject response = handleMessage(element, effectiveProfile);
                if (response != null) {
                    responses.add(response);
                }
            }
            return responses.isEmpty() ? null : responses.toString();
        }

        JsonObject response = handleMessage(parsed, effectiveProfile);
        return response == null ? null : response.toString();
    }

    private JsonObject handleMessage(JsonElement element, String profile) {
        if (!element.isJsonObject()) {
            return errorResponse(JsonNull.INSTANCE, -32600, "Invalid request");
        }
        JsonObject message = element.getAsJsonObject();

        // Responses from the client (we never send requests) and notifications get no reply.
        if (!message.has("method")) {
            return null;
        }
        String method = message.get("method").getAsString();
        JsonElement id = message.get("id");
        if (id == null || id.isJsonNull()) {
            return null;
        }

        JsonObject params = message.has("params") && message.get("params").isJsonObject()
            ? message.getAsJsonObject("params") : new JsonObject();

        try {
            return switch (method) {
                case "initialize" -> {
                    this.guideDelivered = false;
                    yield resultResponse(id, initialize(params));
                }
                case "ping" -> resultResponse(id, new JsonObject());
                case "tools/list" -> {
                    JsonArray tools = new JsonArray();
                    tools.add(Docs.guideToolDefinition());
                    for (JsonElement tool : this.host.listTools()) {
                        if (!(tool.isJsonObject() && Docs.GUIDE_TOOL.equals(name(tool.getAsJsonObject())))) {
                            tools.add(tool);
                        }
                    }
                    JsonObject result = new JsonObject();
                    result.add("tools", ToolProfiles.filter(tools, profile));
                    yield resultResponse(id, result);
                }
                case "tools/call" -> resultResponse(id, callTool(params));
                case "resources/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("resources", Docs.resourceList());
                    yield resultResponse(id, result);
                }
                case "resources/templates/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("resourceTemplates", new JsonArray());
                    yield resultResponse(id, result);
                }
                case "resources/read" -> {
                    String uri = params.has("uri") ? params.get("uri").getAsString() : "";
                    JsonObject result = Docs.readResource(uri);
                    yield result != null ? resultResponse(id, result) : errorResponse(id, -32002, "Resource not found: " + uri);
                }
                case "prompts/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("prompts", Docs.promptList());
                    yield resultResponse(id, result);
                }
                case "prompts/get" -> {
                    String promptName = params.has("name") ? params.get("name").getAsString() : "";
                    JsonObject args = params.has("arguments") && params.get("arguments").isJsonObject()
                        ? params.getAsJsonObject("arguments") : new JsonObject();
                    JsonObject result = Docs.getPrompt(promptName, args);
                    yield result != null ? resultResponse(id, result) : errorResponse(id, -32602, "Unknown prompt: " + promptName);
                }
                default -> errorResponse(id, -32601, "Method not found: " + method);
            };
        } catch (Exception e) {
            return errorResponse(id, -32603, "Internal error: " + e);
        }
    }

    private JsonObject initialize(JsonObject params) {
        String requested = params.has("protocolVersion") ? params.get("protocolVersion").getAsString() : null;
        String version = requested != null && SUPPORTED_PROTOCOL_VERSIONS.contains(requested)
            ? requested : SUPPORTED_PROTOCOL_VERSIONS.get(0);

        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", version);

        if (params.has("clientInfo") && params.get("clientInfo").isJsonObject()
            && params.getAsJsonObject("clientInfo").has("name")) {
            this.lastClientName = params.getAsJsonObject("clientInfo").get("name").getAsString();
        }

        JsonObject capabilities = new JsonObject();
        JsonObject tools = new JsonObject();
        tools.addProperty("listChanged", false);
        capabilities.add("tools", tools);
        JsonObject resources = new JsonObject();
        resources.addProperty("listChanged", false);
        resources.addProperty("subscribe", false);
        capabilities.add("resources", resources);
        JsonObject prompts = new JsonObject();
        prompts.addProperty("listChanged", false);
        capabilities.add("prompts", prompts);
        result.add("capabilities", capabilities);

        JsonObject serverInfo = new JsonObject();
        serverInfo.addProperty("name", this.host.serverName());
        serverInfo.addProperty("version", this.host.serverVersion());
        result.add("serverInfo", serverInfo);

        String instructions = this.host.instructions();
        if (instructions != null) {
            result.addProperty("instructions", instructions);
        }
        return result;
    }

    private JsonObject callTool(JsonObject params) {
        if (!params.has("name")) {
            return ToolResults.error("tools/call is missing 'name'");
        }
        String name = params.get("name").getAsString();
        JsonObject arguments = params.has("arguments") && params.get("arguments").isJsonObject()
            ? params.getAsJsonObject("arguments") : new JsonObject();
        if (Docs.GUIDE_TOOL.equals(name)) {
            if (!arguments.has("topic") || "guide".equals(arguments.get("topic").getAsString())) {
                this.guideDelivered = true;
            }
            return Docs.callGuideTool(arguments);
        }
        JsonObject result = runTool(name, arguments);
        return withGuide(name, result);
    }

    /**
     * Not every AI client shows the server's initialize instructions, so the first time a tool
     * that does real work is used in a session, the main guide is put in front of its result.
     */
    private JsonObject withGuide(String name, JsonObject result) {
        if (this.guideDelivered || NO_GUIDE_NEEDED.contains(name)) {
            return result;
        }
        JsonObject guide = Docs.callGuideTool(new JsonObject());
        if (guide.has("isError") && guide.get("isError").getAsBoolean()) {
            return result;
        }
        this.guideDelivered = true;
        JsonArray merged = new JsonArray();
        JsonObject note = new JsonObject();
        note.addProperty("type", "text");
        note.addProperty("text", "[flashback-mcp] First tool call this session: here is the main guide (get_guide topic "
            + "'guide'), included automatically. Read it, and use get_guide topic 'camera' before building camera moves. "
            + "The result of your call follows after the guide.\n\n" + guide.getAsJsonArray("content").get(0)
            .getAsJsonObject().get("text").getAsString());
        merged.add(note);
        if (result.has("content") && result.get("content").isJsonArray()) {
            merged.addAll(result.getAsJsonArray("content"));
        }
        result.add("content", merged);
        return result;
    }

    private JsonObject runTool(String name, JsonObject arguments) {

        CompletableFuture<JsonObject> future;
        try {
            future = this.host.callTool(name, arguments);
        } catch (Exception e) {
            return ToolResults.error("Tool '" + name + "' failed: " + e);
        }
        try {
            return future.get(this.callTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return ToolResults.error("Tool '" + name + "' timed out after " + (this.callTimeoutMillis / 1000)
                + "s. Long operations should be started as jobs and polled with wait_job.");
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return ToolResults.error("Tool '" + name + "' failed: " + cause);
        }
    }

    private static String name(JsonObject tool) {
        return tool.has("name") ? tool.get("name").getAsString() : "";
    }

    private static JsonObject resultResponse(JsonElement id, JsonObject result) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id);
        response.add("result", result);
        return response;
    }

    private static JsonObject errorResponse(JsonElement id, int code, String message) {
        JsonObject response = new JsonObject();
        response.addProperty("jsonrpc", "2.0");
        response.add("id", id);
        JsonObject error = new JsonObject();
        error.addProperty("code", code);
        error.addProperty("message", message);
        response.add("error", error);
        return response;
    }
}
