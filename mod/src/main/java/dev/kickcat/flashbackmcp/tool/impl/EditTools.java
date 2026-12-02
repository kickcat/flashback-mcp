package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.flashback.FlashbackGson;
import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.keyframe.KeyframeRegistry;
import com.moulberry.flashback.keyframe.KeyframeType;
import com.moulberry.flashback.keyframe.impl.CameraKeyframe;
import com.moulberry.flashback.keyframe.impl.CameraOrbitKeyframe;
import com.moulberry.flashback.keyframe.impl.CameraShakeKeyframe;
import com.moulberry.flashback.keyframe.impl.FOVKeyframe;
import com.moulberry.flashback.keyframe.impl.FreezeKeyframe;
import com.moulberry.flashback.keyframe.impl.TickrateKeyframe;
import com.moulberry.flashback.keyframe.impl.TimeOfDayKeyframe;
import com.moulberry.flashback.keyframe.impl.TimelapseKeyframe;
import com.moulberry.flashback.keyframe.impl.TrackEntityKeyframe;
import com.moulberry.flashback.keyframe.interpolation.InterpolationType;
import com.moulberry.flashback.keyframe.types.CameraKeyframeType;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.record.FlashbackMeta;
import com.moulberry.flashback.record.ReplayMarker;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.KeyframeTrack;
import com.moulberry.flashback.combo_options.TrackingBodyPart;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.flashback.MarkerStore;
import dev.kickcat.flashbackmcp.flashback.SceneEdit;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Timeline editing: in/out, markers, keyframes, tracks, scenes, undo. */
public final class EditTools {

    /** Default colour for Claude's markers (orange, 0xRRGGBB). */
    public static final int CLAUDE_MARKER_COLOUR = 0xFF8800;

    private EditTools() {
    }

    public static void register(ToolRegistry r) {
        r.registerQuiet("get_timeline",
            "The current scene's timeline: scenes, in/out (export range), every track with its keyframes (Flashback JSON), and markers. Use before editing.",
            Schema.object().bool("include_keyframes", "Include keyframe data (default true)").build(),
            EditTools::timeline);

        r.register("set_in_out",
            "Sets the export range (in/out) of the current scene in ticks. Omit a side to keep it; pass clear=true to remove both.",
            Schema.object().integer("start_tick", "In point").integer("end_tick", "Out point").bool("clear", "Remove in/out").build(),
            EditTools::setInOut);

        r.register("add_marker",
            "Adds a marker on the timeline at a tick, with a description shown on hover. Claude's markers are saved by flashback-mcp per replay and reappear when the replay is opened.",
            Schema.object()
                .integer("tick", "Tick for the marker")
                .string("description", "What happens here / why it matters")
                .string("color", "Hex colour like #FF8800 (default orange)")
                .numberArray("position", "Optional [x, y, z] world position; clicking the marker then points the camera at it")
                .required("tick", "description").build(),
            EditTools::addMarker);

        r.register("remove_marker", "Removes a marker Claude added (recorded markers cannot be removed).",
            Schema.object().integer("tick", "Tick of the marker").required("tick").build(),
            a -> {
                FlashbackMeta meta = FB.meta();
                int tick = a.intValue("tick");
                if (!MarkerStore.remove(meta, tick)) {
                    throw new ToolException(meta.replayMarkers.containsKey(tick)
                        ? "That marker was recorded in the replay and cannot be removed" : "No Claude marker at tick " + tick);
                }
                return ToolResults.text("Removed marker at tick " + tick);
            });

        r.registerQuiet("list_markers", "All markers in the replay (recorded and Claude's).",
            Schema.object().build(), a -> ToolResults.json(markers(FB.meta())));

        r.register("add_keyframes",
            "Adds keyframes of one type to the current scene (one undo step). Types: camera {position:[x,y,z] feet position, yaw, pitch, roll}, "
                + "camera_orbit {center:[x,y,z], distance, yaw, pitch}, track_entity {entity (name/uuid), body_part HEAD|BODY|ROOT, yaw_offset, pitch_offset, position_offset:[x,y,z], view_offset:[x,y,z], roll}, "
                + "fov {fov}, tickrate {tickrate: 20 normal, 10 half speed}, freeze {frozen, delay}, time_of_day {time 0-24000}, "
                + "camera_shake {frequency_x, amplitude_x, frequency_y, amplitude_y}, timelapse {ticks}. "
                + "Each keyframe object needs tick and may set interpolation (smooth, linear, ease_in, ease_out, ease_in_out, hold, hermite). "
                + "Alternatively pass raw Flashback keyframe JSON in 'json' (as returned by get_timeline).",
            Schema.object()
                .enumString("type", "Keyframe type", "camera", "camera_orbit", "track_entity", "fov", "tickrate", "freeze",
                    "time_of_day", "camera_shake", "timelapse")
                .objectArray("keyframes", "Keyframes: [{tick, ...fields, interpolation?}]")
                .integer("track_index", "Put them in this existing track (default: first enabled track of the type, created if missing)")
                .bool("new_track", "Create a new track for these keyframes")
                .string("track_name", "Name for a newly created track")
                .string("description", "Short text for the undo history")
                .required("type", "keyframes").build(),
            EditTools::addKeyframes);

        r.register("remove_keyframes",
            "Removes keyframes from a track: list ticks, or a tick range (inclusive). One undo step.",
            Schema.object()
                .integer("track_index", "Track index (from get_timeline)")
                .integerArray("ticks", "Exact ticks to remove")
                .integer("from_tick", "Range start")
                .integer("to_tick", "Range end")
                .required("track_index").build(),
            EditTools::removeKeyframes);

        r.register("set_track",
            "Renames, recolours, enables or disables a track.",
            Schema.object()
                .integer("track_index", "Track index")
                .string("name", "New name")
                .bool("enabled", "Enable/disable")
                .string("color", "Hex colour like #44AAFF")
                .required("track_index").build(),
            EditTools::setTrack);

        r.register("remove_track", "Deletes a whole track (undoable).",
            Schema.object().integer("track_index", "Track index").required("track_index").build(),
            a -> FB.writeScene((state, scene) -> {
                SceneEdit edit = new SceneEdit(scene);
                edit.removeTrack(a.intValue("track_index"));
                edit.commit("removed track");
                return ToolResults.text("Removed track " + a.intValue("track_index"));
            }));

        r.register("create_scene",
            "Creates a new empty scene (like a new sequence) and switches to it. Use one scene per shot so the user can review and export them separately.",
            Schema.object().string("name", "Scene name, e.g. '01 orbit fight Alice'").bool("switch_to", "Switch to it (default true)")
                .required("name").build(),
            a -> FB.writeScenes(s -> {
                EditorScene scene = new EditorScene(a.string("name"));
                s.scenes().add(scene);
                int index = s.scenes().size() - 1;
                if (a.bool("switch_to", true)) {
                    s.select(index);
                }
                return ToolResults.text("Created scene " + index + " '" + scene.name + "'" + (a.bool("switch_to", true) ? " (now current)" : ""));
            }));

        r.register("switch_scene", "Makes another scene current (by index or name).",
            Schema.object().integer("index", "Scene index").string("name", "Scene name").build(),
            a -> FB.writeScenes(s -> {
                int index = sceneIndex(s.scenes(), a);
                s.select(index);
                return ToolResults.text("Current scene: " + index + " '" + s.scenes().get(index).name + "'");
            }));

        r.register("rename_scene", "Renames a scene (current one by default).",
            Schema.object().integer("index", "Scene index (default current)").string("new_name", "New name").required("new_name").build(),
            a -> FB.writeScenes(s -> {
                int index = a.has("index") ? a.intValue("index") : s.index();
                if (index < 0 || index >= s.scenes().size()) {
                    throw new ToolException("No scene " + index);
                }
                s.scenes().get(index).name = a.string("new_name");
                return ToolResults.text("Renamed scene " + index);
            }));

        r.register("delete_scene", "Deletes a scene (not undoable; cannot delete the last one).",
            Schema.object().integer("index", "Scene index").required("index").build(),
            a -> FB.writeScenes(s -> {
                int index = a.intValue("index");
                if (s.scenes().size() <= 1) {
                    throw new ToolException("Cannot delete the only scene");
                }
                if (index < 0 || index >= s.scenes().size()) {
                    throw new ToolException("No scene " + index);
                }
                String name = s.scenes().remove(index).name;
                if (s.index() >= s.scenes().size()) {
                    s.select(s.scenes().size() - 1);
                }
                return ToolResults.text("Deleted scene '" + name + "'");
            }));

        r.register("undo", "Undoes the last change in the current scene (same as Ctrl+Z in Flashback).",
            Schema.object().integer("steps", "How many steps (default 1)").build(),
            a -> FB.writeScene((state, scene) -> {
                List<String> done = new ArrayList<>();
                for (int i = 0; i < a.intValue("steps", 1); i++) {
                    scene.undo(done::add);
                }
                return ToolResults.text(done.isEmpty() ? "Nothing to undo" : String.join("\n", done));
            }));

        r.register("redo", "Redoes the last undone change in the current scene.",
            Schema.object().integer("steps", "How many steps (default 1)").build(),
            a -> FB.writeScene((state, scene) -> {
                List<String> done = new ArrayList<>();
                for (int i = 0; i < a.intValue("steps", 1); i++) {
                    scene.redo(done::add);
                }
                return ToolResults.text(done.isEmpty() ? "Nothing to redo" : String.join("\n", done));
            }));
    }

    // ------------------------------------------------------------------ timeline

    private static JsonObject timeline(Args a) {
        boolean includeKeyframes = a.bool("include_keyframes", true);
        ReplayServer server = FB.server();
        JsonObject json = new JsonObject();
        json.addProperty("tick", server.getReplayTick());
        json.addProperty("totalTicks", server.getTotalReplayTicks());
        FB.readScenes(s -> {
            JsonArray scenes = new JsonArray();
            for (int i = 0; i < s.scenes().size(); i++) {
                EditorScene scene = s.scenes().get(i);
                JsonObject sj = new JsonObject();
                sj.addProperty("index", i);
                sj.addProperty("name", scene.name);
                sj.addProperty("current", i == s.index());
                sj.addProperty("in", scene.exportStartTicks);
                sj.addProperty("out", scene.exportEndTicks);
                sj.addProperty("tracks", scene.keyframeTracks.size());
                scenes.add(sj);
            }
            json.add("scenes", scenes);

            EditorScene current = s.scenes().get(s.index());
            json.addProperty("currentScene", current.name);
            json.addProperty("inTick", current.exportStartTicks);
            json.addProperty("outTick", current.exportEndTicks);
            JsonArray tracks = new JsonArray();
            for (int i = 0; i < current.keyframeTracks.size(); i++) {
                KeyframeTrack track = current.keyframeTracks.get(i);
                JsonObject tj = new JsonObject();
                tj.addProperty("index", i);
                tj.addProperty("type", track.keyframeType.id());
                if (track.customName != null) {
                    tj.addProperty("name", track.customName);
                }
                tj.addProperty("enabled", track.enabled);
                tj.addProperty("keyframeCount", track.keyframesByTick.size());
                if (includeKeyframes) {
                    JsonArray keyframes = new JsonArray();
                    for (Map.Entry<Integer, Keyframe> entry : track.keyframesByTick.entrySet()) {
                        JsonObject kj = new JsonObject();
                        kj.addProperty("tick", entry.getKey());
                        kj.add("json", FlashbackGson.COMPRESSED.toJsonTree(entry.getValue(), Keyframe.class));
                        keyframes.add(kj);
                    }
                    tj.add("keyframes", keyframes);
                }
                tracks.add(tj);
            }
            json.add("tracks", tracks);
            return null;
        });
        json.add("markers", markers(server.getMetadata()));
        return ToolResults.json(json);
    }

    static JsonArray markers(FlashbackMeta meta) {
        JsonArray array = new JsonArray();
        for (Map.Entry<Integer, ReplayMarker> entry : meta.replayMarkers.entrySet()) {
            JsonObject mj = new JsonObject();
            mj.addProperty("tick", entry.getKey());
            mj.addProperty("time", FB.timecode(entry.getKey()));
            mj.addProperty("color", String.format("#%06X", entry.getValue().colour() & 0xFFFFFF));
            if (entry.getValue().description() != null) {
                mj.addProperty("description", entry.getValue().description());
            }
            if (entry.getValue().position() != null) {
                var p = entry.getValue().position().position();
                mj.add("position", Json.vec(p.x, p.y, p.z));
            }
            mj.addProperty("byClaude", MarkerStore.isClaudeMarker(meta, entry.getKey()));
            array.add(mj);
        }
        return array;
    }

    private static JsonObject setInOut(Args a) {
        int total = FB.server().getTotalReplayTicks();
        return FB.writeScene((state, scene) -> {
            if (a.bool("clear", false)) {
                scene.exportStartTicks = -1;
                scene.exportEndTicks = -1;
                return ToolResults.text("Cleared in/out");
            }
            int start = a.has("start_tick") ? FB.clampTick(a.intValue("start_tick")) : -1;
            int end = a.has("end_tick") ? FB.clampTick(a.intValue("end_tick")) : -1;
            if (start >= 0 && end >= 0 && end <= start) {
                throw new ToolException("end_tick must be after start_tick");
            }
            scene.setExportTicks(start, end, total);
            return ToolResults.text("In/out: " + scene.exportStartTicks + " - " + scene.exportEndTicks
                + " (" + FB.timecode(Math.max(0, scene.exportStartTicks)) + " - " + FB.timecode(Math.max(0, scene.exportEndTicks)) + ")");
        });
    }

    private static JsonObject addMarker(Args a) {
        FlashbackMeta meta = FB.meta();
        int tick = FB.clampTick(a.intValue("tick"));
        int colour = parseColour(a.string("color", null), CLAUDE_MARKER_COLOUR);
        Double x = null, y = null, z = null;
        String dimension = null;
        if (a.has("position")) {
            double[] p = a.vec3("position");
            x = p[0];
            y = p[1];
            z = p[2];
            dimension = Minecraft.getInstance().level.dimension().toString();
        }
        MarkerStore.put(meta, tick, new MarkerStore.StoredMarker(colour, a.string("description"), x, y, z, dimension));
        return ToolResults.text("Marker at tick " + tick + " (" + FB.timecode(tick) + ")");
    }

    static int parseColour(String hex, int fallback) {
        if (hex == null || hex.isBlank()) {
            return fallback;
        }
        String h = hex.startsWith("#") ? hex.substring(1) : hex;
        try {
            return Integer.parseInt(h, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            throw new ToolException("Bad colour '" + hex + "', use #RRGGBB");
        }
    }

    // ------------------------------------------------------------------ keyframes

    private static JsonObject addKeyframes(Args a) {
        String type = a.string("type").toLowerCase(Locale.ROOT);
        JsonArray list = a.array("keyframes");
        if (list.isEmpty()) {
            throw new ToolException("keyframes is empty");
        }
        int total = FB.server().getTotalReplayTicks();
        List<int[]> ticks = new ArrayList<>();
        List<Keyframe> keyframes = new ArrayList<>();
        for (JsonElement element : list) {
            Args k = new Args(element.getAsJsonObject());
            int tick = k.intValue("tick");
            if (tick < 0 || tick > total) {
                throw new ToolException("Keyframe tick " + tick + " is outside the replay (0.." + total + ")");
            }
            Keyframe keyframe = k.has("json") ? FlashbackGson.COMPRESSED.fromJson(k.object("json"), Keyframe.class) : build(type, k);
            if (k.has("interpolation")) {
                keyframe.interpolationType(parseInterpolation(k.string("interpolation")));
            }
            ticks.add(new int[]{tick});
            keyframes.add(keyframe);
        }

        KeyframeType<?> keyframeType = keyframes.get(0).keyframeType();
        String description = a.string("description", "added " + keyframes.size() + " " + type + " keyframe(s)");
        return FB.writeScene((state, scene) -> {
            SceneEdit edit = new SceneEdit(scene);
            int trackIndex;
            boolean created = false;
            if (a.has("track_index")) {
                trackIndex = a.intValue("track_index");
            } else if (a.bool("new_track", false)) {
                trackIndex = edit.addTrack(keyframeType);
                created = true;
            } else {
                int before = scene.keyframeTracks.size();
                trackIndex = edit.findOrAddTrack(keyframeType);
                created = trackIndex >= before;
            }
            for (int i = 0; i < keyframes.size(); i++) {
                edit.setKeyframe(trackIndex, ticks.get(i)[0], keyframes.get(i));
            }
            edit.commit(description);
            if (created && a.has("track_name") && trackIndex < scene.keyframeTracks.size()) {
                scene.keyframeTracks.get(trackIndex).customName = a.string("track_name");
            }
            return ToolResults.text("Added " + keyframes.size() + " " + keyframeType.id() + " keyframe(s) to track " + trackIndex
                + (created ? " (new track)" : ""));
        });
    }

    /** Builds a keyframe from friendly fields. */
    static Keyframe build(String type, Args k) {
        InterpolationType interpolation = InterpolationType.getDefault();
        return switch (type) {
            case "camera" -> {
                double[] p = k.vec3("position");
                yield new CameraKeyframe(new Vector3d(p[0], p[1], p[2]), (float) k.doubleValue("yaw"),
                    (float) k.doubleValue("pitch"), (float) k.doubleValue("roll", 0), interpolation);
            }
            case "camera_orbit" -> {
                double[] c = k.vec3("center");
                yield new CameraOrbitKeyframe(new Vector3d(c[0], c[1], c[2]), (float) k.doubleValue("distance"),
                    (float) k.doubleValue("yaw"), (float) k.doubleValue("pitch", 0), interpolation);
            }
            case "track_entity" -> {
                UUID uuid = resolveUuid(k.string("entity"));
                TrackingBodyPart part = TrackingBodyPart.valueOf(k.string("body_part", "HEAD").toUpperCase(Locale.ROOT));
                double[] po = k.has("position_offset") ? k.vec3("position_offset") : new double[3];
                double[] vo = k.has("view_offset") ? k.vec3("view_offset") : new double[3];
                yield new TrackEntityKeyframe(uuid, part, (float) k.doubleValue("yaw_offset", 0), (float) k.doubleValue("pitch_offset", 0),
                    new Vector3d(po[0], po[1], po[2]), new Vector3d(vo[0], vo[1], vo[2]), (float) k.doubleValue("roll", 0), interpolation);
            }
            case "fov" -> new FOVKeyframe((float) k.doubleValue("fov"), interpolation);
            case "tickrate" -> new TickrateKeyframe((float) k.doubleValue("tickrate"), interpolation);
            case "freeze" -> new FreezeKeyframe(k.bool("frozen", true), k.intValue("delay", 0), interpolation);
            case "time_of_day" -> new TimeOfDayKeyframe(k.intValue("time"), interpolation);
            case "camera_shake" -> new CameraShakeKeyframe((float) k.doubleValue("frequency_x", 1), (float) k.doubleValue("amplitude_x", 1),
                (float) k.doubleValue("frequency_y", k.doubleValue("frequency_x", 1)), (float) k.doubleValue("amplitude_y", k.doubleValue("amplitude_x", 1)),
                k.has("frequency_y") || k.has("amplitude_y"), interpolation);
            case "timelapse" -> new TimelapseKeyframe(k.intValue("ticks"));
            default -> throw new ToolException("Unknown keyframe type '" + type + "'");
        };
    }

    static UUID resolveUuid(String query) {
        try {
            return UUID.fromString(query);
        } catch (IllegalArgumentException e) {
            var connection = Minecraft.getInstance().getConnection();
            if (connection != null) {
                for (var info : connection.getOnlinePlayers()) {
                    if (info.getProfile().name().equalsIgnoreCase(query)) {
                        return info.getProfile().id();
                    }
                }
            }
            return ReplayTools.findEntity(query).getUUID();
        }
    }

    static InterpolationType parseInterpolation(String name) {
        try {
            return InterpolationType.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ToolException("Unknown interpolation '" + name + "' (smooth, linear, ease_in, ease_out, ease_in_out, hold, hermite)");
        }
    }

    private static JsonObject removeKeyframes(Args a) {
        int trackIndex = a.intValue("track_index");
        return FB.writeScene((state, scene) -> {
            if (trackIndex < 0 || trackIndex >= scene.keyframeTracks.size()) {
                throw new ToolException("No track " + trackIndex);
            }
            KeyframeTrack track = scene.keyframeTracks.get(trackIndex);
            List<Integer> ticks = new ArrayList<>();
            if (a.has("ticks")) {
                for (JsonElement e : a.array("ticks")) {
                    ticks.add(e.getAsInt());
                }
            }
            if (a.has("from_tick") || a.has("to_tick")) {
                int from = a.intValue("from_tick", Integer.MIN_VALUE);
                int to = a.intValue("to_tick", Integer.MAX_VALUE);
                ticks.addAll(track.keyframesByTick.subMap(from, true, to, true).keySet());
            }
            SceneEdit edit = new SceneEdit(scene);
            int removed = 0;
            for (int tick : ticks) {
                if (edit.removeKeyframe(trackIndex, tick)) {
                    removed++;
                }
            }
            edit.commit("removed " + removed + " keyframe(s)");
            return ToolResults.text("Removed " + removed + " keyframe(s) from track " + trackIndex);
        });
    }

    private static JsonObject setTrack(Args a) {
        int trackIndex = a.intValue("track_index");
        return FB.writeScene((state, scene) -> {
            if (trackIndex < 0 || trackIndex >= scene.keyframeTracks.size()) {
                throw new ToolException("No track " + trackIndex);
            }
            KeyframeTrack track = scene.keyframeTracks.get(trackIndex);
            if (a.has("name")) {
                track.customName = a.string("name");
            }
            if (a.has("enabled")) {
                track.enabled = a.bool("enabled", true);
            }
            if (a.has("color")) {
                int rgb = parseColour(a.string("color"), 0);
                // Flashback stores ImGui ABGR colours.
                track.customColour = 0xFF000000 | ((rgb & 0xFF) << 16) | (rgb & 0xFF00) | ((rgb >> 16) & 0xFF);
            }
            return ToolResults.text("Updated track " + trackIndex);
        });
    }

    private static int sceneIndex(List<EditorScene> scenes, Args a) {
        if (a.has("index")) {
            int index = a.intValue("index");
            if (index < 0 || index >= scenes.size()) {
                throw new ToolException("No scene " + index + " (there are " + scenes.size() + ")");
            }
            return index;
        }
        String name = a.string("name");
        for (int i = 0; i < scenes.size(); i++) {
            if (scenes.get(i).name.equalsIgnoreCase(name)) {
                return i;
            }
        }
        throw new ToolException("No scene named '" + name + "'");
    }

    /** Camera track lookup used by shot tools. */
    static KeyframeType<?> cameraType() {
        return CameraKeyframeType.INSTANCE;
    }

    @SuppressWarnings("unused")
    private static List<KeyframeType<?>> allTypes() {
        return KeyframeRegistry.getTypes();
    }
}
