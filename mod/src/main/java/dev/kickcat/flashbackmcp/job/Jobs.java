package dev.kickcat.flashbackmcp.job;

import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Long-running work (scans, multi-frame captures). A job ticks on the client thread until it
 * reports done; tools return the job id at once and Claude waits with wait_job.
 */
public final class Jobs {

    public interface Job {
        /** Called once per client tick. Return true when finished. */
        boolean tick();

        /** 0..1 */
        double progress();

        String describe();

        /** Final MCP result (valid once finished). */
        JsonObject result();

        default void cancel() {
        }
    }

    private record Entry(String id, String kind, Job job, CompletableFuture<JsonObject> done, long started) {
    }

    private static final Map<String, Entry> JOBS = new LinkedHashMap<>();
    private static final AtomicInteger NEXT = new AtomicInteger(1);

    private Jobs() {
    }

    /** Must be called on the client thread. */
    public static synchronized String start(String kind, Job job) {
        String id = kind + "-" + NEXT.getAndIncrement();
        JOBS.put(id, new Entry(id, kind, job, new CompletableFuture<>(), System.currentTimeMillis()));
        // Keep the map small.
        if (JOBS.size() > 30) {
            JOBS.entrySet().removeIf(e -> e.getValue().done.isDone() && JOBS.size() > 20);
        }
        return id;
    }

    /** Ticks running jobs; call from END_CLIENT_TICK. */
    public static void tickAll() {
        Entry[] entries;
        synchronized (Jobs.class) {
            entries = JOBS.values().toArray(new Entry[0]);
        }
        for (Entry entry : entries) {
            if (entry.done.isDone()) {
                continue;
            }
            try {
                if (entry.job.tick()) {
                    entry.done.complete(entry.job.result());
                }
            } catch (Throwable t) {
                entry.done.complete(ToolResults.error("Job " + entry.id + " failed: " + t));
            }
        }
    }

    public static synchronized JsonObject status(String id) {
        Entry entry = JOBS.get(id);
        if (entry == null) {
            return null;
        }
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("kind", entry.kind);
        json.addProperty("done", entry.done.isDone());
        json.addProperty("progress", Math.round(entry.job.progress() * 1000) / 10.0);
        json.addProperty("status", entry.job.describe());
        json.addProperty("elapsedSeconds", (System.currentTimeMillis() - entry.started) / 1000);
        return json;
    }

    /** Future that completes with the job's result, or with a progress note after the timeout. */
    public static CompletableFuture<JsonObject> await(String id, long timeoutMillis) {
        Entry entry;
        synchronized (Jobs.class) {
            entry = JOBS.get(id);
        }
        if (entry == null) {
            return CompletableFuture.completedFuture(ToolResults.error("No job with id '" + id + "'"));
        }
        return entry.done.copy()
            .completeOnTimeout(null, timeoutMillis, TimeUnit.MILLISECONDS)
            .thenApply(result -> {
                if (result != null) {
                    return result;
                }
                JsonObject status = status(id);
                return ToolResults.text("Job still running, call wait_job again.\n" + ToolResults.pretty(status));
            });
    }

    public static synchronized boolean cancel(String id) {
        Entry entry = JOBS.get(id);
        if (entry == null || entry.done.isDone()) {
            return false;
        }
        entry.job.cancel();
        entry.done.complete(ToolResults.error("Job " + id + " was cancelled"));
        return true;
    }

    public static synchronized JsonObject list() {
        JsonObject json = new JsonObject();
        com.google.gson.JsonArray array = new com.google.gson.JsonArray();
        for (String id : JOBS.keySet()) {
            array.add(status(id));
        }
        json.add("jobs", array);
        return json;
    }
}
