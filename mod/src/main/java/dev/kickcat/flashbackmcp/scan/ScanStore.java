package dev.kickcat.flashbackmcp.scan;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.common.scan.HighlightFinder;
import dev.kickcat.flashbackmcp.common.scan.ReplayEvent;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Scan results per replay, kept in memory and on disk (config/flashback-mcp/scans). */
public final class ScanStore {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create();

    /** Everything a scan learned about one replay. Merged across partial scans. */
    public static final class ScanData {
        public String replayName;
        public String replayId;
        public int totalTicks;
        /** Tick ranges already scanned, [start, end] pairs. */
        public List<int[]> scannedRanges = new ArrayList<>();
        public List<ReplayEvent> events = new ArrayList<>();
        public List<PositionSampler.Sample> samples = new ArrayList<>();
        public Map<String, String> playerUuids = new LinkedHashMap<>();
        public long updated;

        public Map<String, Trajectory> trajectories() {
            Map<String, Trajectory> map = new LinkedHashMap<>();
            for (PositionSampler.Sample s : this.samples) {
                map.computeIfAbsent(s.name(), k -> new Trajectory()).add(s.tick(), new Vec3(s.x(), s.y(), s.z()), s.yaw());
            }
            return map;
        }

        public Trajectory trajectory(String player) {
            Trajectory t = new Trajectory();
            for (PositionSampler.Sample s : this.samples) {
                if (s.name().equalsIgnoreCase(player) || s.uuid().equalsIgnoreCase(player)) {
                    t.add(s.tick(), new Vec3(s.x(), s.y(), s.z()), s.yaw());
                }
            }
            return t;
        }

        public boolean covers(int start, int end) {
            for (int[] range : this.scannedRanges) {
                if (range[0] <= start && range[1] >= end) {
                    return true;
                }
            }
            return false;
        }

        public List<ReplayEvent> allEvents() {
            List<ReplayEvent> all = new ArrayList<>(this.events);
            all.addAll(HighlightFinder.movementEvents(trajectories()));
            all.sort((a, b) -> Integer.compare(a.tick(), b.tick()));
            return all;
        }

        public List<HighlightFinder.Highlight> highlights(int window, int max) {
            return HighlightFinder.find(allEvents(), this.totalTicks, window, max, null);
        }
    }

    private static final Map<String, ScanData> CACHE = new HashMap<>();

    private ScanStore() {
    }

    private static Path file(String replayId) {
        return FabricLoader.getInstance().getConfigDir().resolve("flashback-mcp").resolve("scans").resolve(replayId + ".json");
    }

    public static synchronized ScanData get(UUID replayId) {
        String id = replayId.toString();
        ScanData data = CACHE.get(id);
        if (data == null) {
            Path path = file(id);
            if (Files.exists(path)) {
                try {
                    data = GSON.fromJson(Files.readString(path), ScanData.class);
                } catch (Exception e) {
                    FlashbackMcpMod.LOGGER.warn("Could not read scan {}", path, e);
                }
            }
            if (data != null) {
                CACHE.put(id, data);
            }
        }
        return data;
    }

    /** Merges new results into the stored scan for this replay. */
    public static synchronized ScanData merge(UUID replayId, String replayName, int totalTicks, int start, int end,
                                              List<ReplayEvent> events, List<PositionSampler.Sample> samples) {
        ScanData data = get(replayId);
        if (data == null) {
            data = new ScanData();
            data.replayId = replayId.toString();
        }
        data.replayName = replayName;
        data.totalTicks = totalTicks;
        // Replace anything previously stored for the re-scanned range.
        data.events.removeIf(e -> e.tick() >= start && e.tick() <= end);
        data.samples.removeIf(s -> s.tick() >= start && s.tick() <= end);
        data.events.addAll(events);
        data.samples.addAll(samples);
        data.events.sort((a, b) -> Integer.compare(a.tick(), b.tick()));
        data.samples.sort((a, b) -> Integer.compare(a.tick(), b.tick()));
        for (PositionSampler.Sample s : samples) {
            data.playerUuids.put(s.name(), s.uuid());
        }
        data.scannedRanges.add(new int[]{start, end});
        data.scannedRanges = mergeRanges(data.scannedRanges);
        data.updated = System.currentTimeMillis();
        CACHE.put(data.replayId, data);
        try {
            Path path = file(data.replayId);
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(data));
        } catch (IOException e) {
            FlashbackMcpMod.LOGGER.warn("Could not save scan", e);
        }
        return data;
    }

    static List<int[]> mergeRanges(List<int[]> ranges) {
        List<int[]> sorted = new ArrayList<>(ranges);
        sorted.sort((a, b) -> Integer.compare(a[0], b[0]));
        List<int[]> merged = new ArrayList<>();
        for (int[] r : sorted) {
            if (!merged.isEmpty() && r[0] <= merged.get(merged.size() - 1)[1] + 1) {
                int[] last = merged.get(merged.size() - 1);
                last[1] = Math.max(last[1], r[1]);
            } else {
                merged.add(new int[]{r[0], r[1]});
            }
        }
        return merged;
    }

    /** Compact summary used as tool output and uploaded to the relay cache. */
    public static JsonObject summary(ScanData data, int maxHighlights) {
        JsonObject json = new JsonObject();
        json.addProperty("replay", data.replayName);
        json.addProperty("replayId", data.replayId);
        json.addProperty("totalTicks", data.totalTicks);
        JsonArray ranges = new JsonArray();
        for (int[] r : data.scannedRanges) {
            JsonArray pair = new JsonArray();
            pair.add(r[0]);
            pair.add(r[1]);
            ranges.add(pair);
        }
        json.add("scannedRanges", ranges);

        JsonObject players = new JsonObject();
        data.playerUuids.forEach(players::addProperty);
        json.add("players", players);

        Map<String, Integer> counts = new LinkedHashMap<>();
        List<ReplayEvent> all = data.allEvents();
        for (ReplayEvent e : all) {
            counts.merge(e.type(), 1, Integer::sum);
        }
        JsonObject countsJson = new JsonObject();
        counts.forEach(countsJson::addProperty);
        json.add("eventCounts", countsJson);

        JsonArray highlights = new JsonArray();
        int rank = 1;
        for (HighlightFinder.Highlight h : HighlightFinder.find(all, data.totalTicks, 400, maxHighlights, null)) {
            JsonObject hj = new JsonObject();
            hj.addProperty("rank", rank++);
            hj.addProperty("startTick", h.startTick());
            hj.addProperty("endTick", h.endTick());
            hj.addProperty("start", dev.kickcat.flashbackmcp.flashback.FB.timecode(h.startTick()));
            hj.addProperty("durationSeconds", Math.round((h.endTick() - h.startTick()) / 2.0) / 10.0);
            hj.addProperty("label", h.label());
            hj.addProperty("score", h.score());
            JsonArray who = new JsonArray();
            h.players().forEach(who::add);
            hj.add("players", who);
            JsonObject ec = new JsonObject();
            h.eventCounts().forEach(ec::addProperty);
            hj.add("events", ec);
            if (h.center() != null) {
                JsonArray c = new JsonArray();
                c.add(Math.round(h.center().x()));
                c.add(Math.round(h.center().y()));
                c.add(Math.round(h.center().z()));
                hj.add("center", c);
            }
            highlights.add(hj);
        }
        json.add("highlights", highlights);
        return json;
    }
}
