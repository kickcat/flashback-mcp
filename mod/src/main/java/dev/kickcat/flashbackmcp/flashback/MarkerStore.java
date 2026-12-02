package dev.kickcat.flashbackmcp.flashback;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.record.FlashbackMeta;
import com.moulberry.flashback.record.ReplayMarker;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import net.fabricmc.loader.api.FabricLoader;
import org.joml.Vector3f;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Markers Claude adds. Flashback only saves markers while recording, so these are kept in a
 * side file per replay (config/flashback-mcp/markers/&lt;replay uuid&gt;.json) and put into the
 * replay's in-memory marker list whenever that replay is opened. They then show on the timeline
 * like normal markers, with their description as the tooltip.
 */
public final class MarkerStore {

    /** Stored form (ReplayMarker uses JOML types; keep the file simple). */
    public record StoredMarker(int colour, String description, Double x, Double y, Double z, String dimension) {
        ReplayMarker toReplayMarker() {
            ReplayMarker.MarkerPosition position = x == null ? null
                : new ReplayMarker.MarkerPosition(new Vector3f(x.floatValue(), y.floatValue(), z.floatValue()), dimension);
            return new ReplayMarker(colour, position, description);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Type MAP_TYPE = new TypeToken<TreeMap<Integer, StoredMarker>>() {}.getType();

    private static ReplayServer appliedTo = null;

    private MarkerStore() {
    }

    private static Path file(UUID replay) {
        return FabricLoader.getInstance().getConfigDir().resolve("flashback-mcp").resolve("markers").resolve(replay + ".json");
    }

    public static TreeMap<Integer, StoredMarker> load(UUID replay) {
        Path path = file(replay);
        if (!Files.exists(path)) {
            return new TreeMap<>();
        }
        try {
            TreeMap<Integer, StoredMarker> map = GSON.fromJson(Files.readString(path), MAP_TYPE);
            return map == null ? new TreeMap<>() : map;
        } catch (Exception e) {
            FlashbackMcpMod.LOGGER.error("Could not read markers {}", path, e);
            return new TreeMap<>();
        }
    }

    private static void save(UUID replay, TreeMap<Integer, StoredMarker> markers) {
        Path path = file(replay);
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(markers, MAP_TYPE));
        } catch (IOException e) {
            FlashbackMcpMod.LOGGER.error("Could not save markers {}", path, e);
        }
    }

    public static void put(FlashbackMeta meta, int tick, StoredMarker marker) {
        TreeMap<Integer, StoredMarker> markers = load(meta.replayIdentifier);
        markers.put(tick, marker);
        save(meta.replayIdentifier, markers);
        meta.replayMarkers.put(tick, marker.toReplayMarker());
    }

    /** Removes a Claude marker. Recorded markers (from the replay file) are left alone. */
    public static boolean remove(FlashbackMeta meta, int tick) {
        TreeMap<Integer, StoredMarker> markers = load(meta.replayIdentifier);
        if (markers.remove(tick) == null) {
            return false;
        }
        save(meta.replayIdentifier, markers);
        meta.replayMarkers.remove(tick);
        return true;
    }

    public static boolean isClaudeMarker(FlashbackMeta meta, int tick) {
        return load(meta.replayIdentifier).containsKey(tick);
    }

    /** Called every client tick: copies stored markers into a newly opened replay once. */
    public static void tick(ReplayServer server) {
        if (server == null) {
            appliedTo = null;
            return;
        }
        if (server == appliedTo) {
            return;
        }
        appliedTo = server;
        FlashbackMeta meta = server.getMetadata();
        for (Map.Entry<Integer, StoredMarker> entry : load(meta.replayIdentifier).entrySet()) {
            meta.replayMarkers.putIfAbsent(entry.getKey(), entry.getValue().toReplayMarker());
        }
    }
}
