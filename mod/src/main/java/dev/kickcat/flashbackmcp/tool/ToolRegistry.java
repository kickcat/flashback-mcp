package dev.kickcat.flashbackmcp.tool;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.mcp.ToolHost;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.ui.ActivityLog;
import net.minecraft.client.Minecraft;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** All tools the game offers. Most run on the render thread, where Flashback state lives. */
public final class ToolRegistry implements ToolHost {

    public enum Thread {
        /** Runs inside Minecraft's task queue (safe to touch the level, editor state, ImGui-free). */
        CLIENT,
        /** Runs on the calling network thread; the handler returns a future itself. */
        ASYNC
    }

    public interface AsyncHandler {
        CompletableFuture<JsonObject> run(Args args);
    }

    private record Tool(String name, String description, JsonObject schema, Thread thread,
                        Function<Args, JsonObject> handler, AsyncHandler asyncHandler, boolean logged) {
    }

    private final Map<String, Tool> tools = new LinkedHashMap<>();

    /** Registers a tool that runs on the client thread. */
    public void register(String name, String description, JsonObject schema, Function<Args, JsonObject> handler) {
        this.tools.put(name, new Tool(name, description, schema, Thread.CLIENT, handler, null, true));
    }

    /** Registers a read-only client tool that is not shown in the activity log (status polling). */
    public void registerQuiet(String name, String description, JsonObject schema, Function<Args, JsonObject> handler) {
        this.tools.put(name, new Tool(name, description, schema, Thread.CLIENT, handler, null, false));
    }

    /** Registers a tool that manages its own threading and completes a future. */
    public void registerAsync(String name, String description, JsonObject schema, AsyncHandler handler) {
        this.tools.put(name, new Tool(name, description, schema, Thread.ASYNC, null, handler, true));
    }

    @Override
    public JsonArray listTools() {
        JsonArray array = new JsonArray();
        for (Tool tool : this.tools.values()) {
            JsonObject json = new JsonObject();
            json.addProperty("name", tool.name);
            json.addProperty("description", tool.description);
            json.add("inputSchema", tool.schema);
            array.add(json);
        }
        return array;
    }

    @Override
    public CompletableFuture<JsonObject> callTool(String name, JsonObject arguments) {
        Tool tool = this.tools.get(name);
        if (tool == null) {
            return CompletableFuture.completedFuture(ToolResults.error("Unknown tool '" + name + "'"));
        }
        Args args = new Args(arguments);

        CompletableFuture<JsonObject> future;
        if (tool.thread == Thread.CLIENT) {
            future = new CompletableFuture<>();
            CompletableFuture<JsonObject> target = future;
            Minecraft.getInstance().execute(() -> target.complete(runSafely(tool, args)));
        } else {
            try {
                future = tool.asyncHandler.run(args).exceptionally(t -> errorResult(tool.name, unwrap(t)));
            } catch (Throwable t) {
                future = CompletableFuture.completedFuture(errorResult(tool.name, t));
            }
        }

        if (tool.logged) {
            future = future.whenComplete((result, error) -> log(tool.name, arguments, result));
        }
        return future;
    }

    private static JsonObject runSafely(Tool tool, Args args) {
        try {
            JsonObject result = tool.handler.apply(args);
            return result == null ? ToolResults.text("ok") : result;
        } catch (Throwable t) {
            return errorResult(tool.name, t);
        }
    }

    private static JsonObject errorResult(String tool, Throwable t) {
        if (t instanceof ToolException) {
            return ToolResults.error(t.getMessage());
        }
        if (t instanceof NoClassDefFoundError || t instanceof NoSuchMethodError || t instanceof NoSuchFieldError) {
            FlashbackMcpMod.LOGGER.error("Tool {} hit an incompatible Flashback/Minecraft version", tool, t);
            return ToolResults.error("This tool is not compatible with the installed Flashback/Minecraft version (" + t + "). "
                + "flashback-mcp was built for Flashback 0.43.x on Minecraft 26.2.");
        }
        FlashbackMcpMod.LOGGER.error("Tool {} failed", tool, t);
        return ToolResults.error("Tool '" + tool + "' failed: " + t);
    }

    private static Throwable unwrap(Throwable t) {
        while ((t instanceof java.util.concurrent.CompletionException || t instanceof java.util.concurrent.ExecutionException)
            && t.getCause() != null) {
            t = t.getCause();
        }
        return t;
    }

    private static void log(String tool, JsonObject arguments, JsonObject result) {
        boolean error = result != null && ToolResults.isError(result);
        String message;
        if (error) {
            message = firstText(result);
        } else {
            String args = arguments == null ? "" : arguments.toString();
            message = args.length() > 160 ? args.substring(0, 157) + "..." : args;
        }
        int tick = -1;
        if (arguments != null) {
            for (String key : new String[]{"tick", "start_tick", "start"}) {
                if (arguments.has(key) && arguments.get(key).isJsonPrimitive() && arguments.get(key).getAsJsonPrimitive().isNumber()) {
                    tick = arguments.get(key).getAsInt();
                    break;
                }
            }
        }
        ActivityLog.add(error ? ActivityLog.Kind.ERROR : ActivityLog.Kind.TOOL, tool, message, tick);
    }

    private static String firstText(JsonObject result) {
        try {
            String text = result.getAsJsonArray("content").get(0).getAsJsonObject().get("text").getAsString();
            return text.length() > 200 ? text.substring(0, 197) + "..." : text;
        } catch (Exception e) {
            return "error";
        }
    }

    @Override
    public String serverVersion() {
        return FlashbackMcpMod.version();
    }

    @Override
    public String instructions() {
        return ToolGuide.INSTRUCTIONS;
    }
}
