package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.concurrent.CompletableFuture;

/**
 * Something that can list and run MCP tools: the mod itself (direct mode) or the relay
 * (which forwards calls to the game).
 */
public interface ToolHost {

    /** Tool definitions in MCP format: [{name, description, inputSchema}, ...]. */
    JsonArray listTools();

    /**
     * Runs a tool. The future completes with an MCP CallToolResult object
     * ({content: [...], isError?}). Failures should be reported as isError results,
     * not exceptional completion, so the model can read them.
     */
    CompletableFuture<JsonObject> callTool(String name, JsonObject arguments);

    /** Server name reported in initialize. */
    default String serverName() {
        return "flashback-mcp";
    }

    default String serverVersion() {
        return "0.2.1";
    }

    /** Free-form instructions returned in initialize (shown to the model). */
    default String instructions() {
        return null;
    }
}
