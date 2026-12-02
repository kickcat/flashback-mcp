package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Base64;

/** Builders for MCP CallToolResult objects. */
public final class ToolResults {

    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private ToolResults() {
    }

    public static JsonObject text(String text) {
        JsonObject result = new JsonObject();
        JsonArray content = new JsonArray();
        content.add(textContent(text));
        result.add("content", content);
        return result;
    }

    /** A result whose single text block is the given JSON, pretty-printed. */
    public static JsonObject json(JsonElement element) {
        return text(PRETTY.toJson(element));
    }

    public static JsonObject error(String message) {
        JsonObject result = text(message);
        result.addProperty("isError", true);
        return result;
    }

    public static JsonObject textContent(String text) {
        JsonObject block = new JsonObject();
        block.addProperty("type", "text");
        block.addProperty("text", text);
        return block;
    }

    public static JsonObject imageContent(byte[] data, String mimeType) {
        JsonObject block = new JsonObject();
        block.addProperty("type", "image");
        block.addProperty("data", Base64.getEncoder().encodeToString(data));
        block.addProperty("mimeType", mimeType);
        return block;
    }

    /** Appends a content block to an existing result. */
    public static JsonObject add(JsonObject result, JsonObject block) {
        result.getAsJsonArray("content").add(block);
        return result;
    }

    public static boolean isError(JsonObject result) {
        return result.has("isError") && result.get("isError").getAsBoolean();
    }

    public static String pretty(JsonElement element) {
        return PRETTY.toJson(element);
    }
}
