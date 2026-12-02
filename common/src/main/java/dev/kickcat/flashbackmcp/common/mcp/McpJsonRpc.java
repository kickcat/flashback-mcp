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
 * Minimal MCP server-side JSON-RPC handling (no SDK): initialize, ping, tools/list, tools/call.
 * Transport-agnostic: give it a request body, get a response body (or null for notifications).
 */
public final class McpJsonRpc {

    public static final List<String> SUPPORTED_PROTOCOL_VERSIONS = List.of(
        "2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");

    private final ToolHost host;
    private final long callTimeoutMillis;

    public McpJsonRpc(ToolHost host, long callTimeoutMillis) {
        this.host = host;
        this.callTimeoutMillis = callTimeoutMillis;
    }

    /**
     * Handles one HTTP body. Returns the JSON response text, or null when the body held only
     * notifications/responses (the transport should then answer 202 Accepted).
     */
    public String handle(String body) {
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(body);
        } catch (JsonParseException e) {
            return errorResponse(JsonNull.INSTANCE, -32700, "Parse error: " + e.getMessage()).toString();
        }

        if (parsed.isJsonArray()) {
            JsonArray responses = new JsonArray();
            for (JsonElement element : parsed.getAsJsonArray()) {
                JsonObject response = handleMessage(element);
                if (response != null) {
                    responses.add(response);
                }
            }
            return responses.isEmpty() ? null : responses.toString();
        }

        JsonObject response = handleMessage(parsed);
        return response == null ? null : response.toString();
    }

    private JsonObject handleMessage(JsonElement element) {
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
                case "initialize" -> resultResponse(id, initialize(params));
                case "ping" -> resultResponse(id, new JsonObject());
                case "tools/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("tools", this.host.listTools());
                    yield resultResponse(id, result);
                }
                case "tools/call" -> resultResponse(id, callTool(params));
                case "resources/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("resources", new JsonArray());
                    yield resultResponse(id, result);
                }
                case "prompts/list" -> {
                    JsonObject result = new JsonObject();
                    result.add("prompts", new JsonArray());
                    yield resultResponse(id, result);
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

        JsonObject capabilities = new JsonObject();
        JsonObject tools = new JsonObject();
        tools.addProperty("listChanged", false);
        capabilities.add("tools", tools);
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
