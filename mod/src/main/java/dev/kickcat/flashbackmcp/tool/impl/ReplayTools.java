package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.record.FlashbackMeta;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Stream;

/** Replay navigation, camera and entities. */
public final class ReplayTools {

    private ReplayTools() {
    }

    public static void register(ToolRegistry r) {
        r.registerQuiet("get_status",
            "Current state: whether a replay is open, its name, current tick and length, play/pause, speed, current scene, camera position and versions. Call this first.",
            Schema.object().build(), a -> status());

        r.register("list_replays",
            "Lists replay files in Flashback's replay folder (newest first) with name, length and recording date.",
            Schema.object().integer("limit", "Max replays to list (default 30)").build(), ReplayTools::listReplays);

        r.register("open_replay",
            "Opens a replay in Flashback (closes the current world/replay first). Use a file name from list_replays. Loading takes a few seconds; poll get_status until inReplay is true.",
            Schema.object().string("file", "Replay file name (e.g. '2026-12-01T20_15_00.zip') or absolute path").required("file").build(),
            ReplayTools::openReplay);

        r.register("recording",
            "Controls Flashback recording while playing in a world (not in a replay): start, pause, resume, finish (saves the replay; with Flashback's quicksave off it shows the save dialog to the user).",
            Schema.object().enumString("action", "What to do", "start", "pause", "resume", "finish").required("action").build(),
            a -> {
                if (FB.inReplay()) {
                    throw new ToolException("Recording controls work in a normal world, not inside a replay");
                }
                if (Minecraft.getInstance().player == null) {
                    throw new ToolException("Not in a world");
                }
                String action = a.string("action");
                boolean recording = Flashback.RECORDER != null;
                switch (action) {
                    case "start" -> {
                        if (recording) {
                            throw new ToolException("Already recording");
                        }
                        Flashback.startRecordingReplay();
                    }
                    case "pause", "resume" -> {
                        if (!recording) {
                            throw new ToolException("Not recording");
                        }
                        Flashback.pauseRecordingReplay(action.equals("pause"));
                    }
                    case "finish" -> {
                        if (!recording) {
                            throw new ToolException("Not recording");
                        }
                        Flashback.finishRecordingReplay();
                    }
                    default -> throw new ToolException("Unknown action " + action);
                }
                return ToolResults.text("Recording: " + action + (action.equals("finish") ? " (saved to " + Flashback.getReplayFolder() + ")" : ""));
            });

        r.register("seek",
            "Jumps the replay to a tick (20 ticks = 1 s). Give tick, or seconds.",
            Schema.object().integer("tick", "Target tick").number("seconds", "Target time in seconds (alternative to tick)").build(),
            a -> {
                ReplayServer server = FB.server();
                if (!a.has("tick") && !a.has("seconds")) {
                    throw new ToolException("Give tick or seconds");
                }
                int tick = a.has("tick") ? a.intValue("tick") : (int) Math.round(a.doubleValue("seconds") * 20);
                server.goToReplayTick(FB.clampTick(tick));
                return ToolResults.text("Seeking to tick " + tick + " (" + FB.timecode(tick) + ")");
            });

        r.register("play", "Starts playback.", Schema.object().build(), a -> {
            FB.server().replayPaused = false;
            return ToolResults.text("Playing");
        });

        r.register("pause", "Pauses playback.", Schema.object().build(), a -> {
            FB.server().replayPaused = true;
            return ToolResults.text("Paused at tick " + FB.server().getReplayTick());
        });

        r.register("set_speed",
            "Sets playback speed as a multiplier of normal speed (1 = normal, 0.25 = quarter, 4 = 4x). Only affects viewing, not the export; use tickrate keyframes for slow motion in the video.",
            Schema.object().number("multiplier", "Speed multiplier").required("multiplier").build(),
            a -> {
                double multiplier = a.doubleValue("multiplier");
                if (multiplier <= 0 || multiplier > 50) {
                    throw new ToolException("multiplier must be between 0 and 50");
                }
                FB.server().setDesiredTickRate((float) (20 * multiplier), true);
                return ToolResults.text("Playback speed " + multiplier + "x");
            });

        r.registerQuiet("get_camera",
            "Camera position and rotation, FOV override, and who is being spectated (if anyone).",
            Schema.object().build(), a -> camera());

        r.register("set_camera",
            "Moves the free camera. Give position [x,y,z] and either yaw/pitch or look_at [x,y,z] or look_at_entity (name/uuid). Stops spectating. Does not create keyframes (use add_keyframes or make_shot for that).",
            Schema.object()
                .numberArray("position", "[x, y, z] camera position (eye height is added by Minecraft: this is the feet position)")
                .number("yaw", "Yaw degrees (0 south, 90 west)")
                .number("pitch", "Pitch degrees (negative up)")
                .numberArray("look_at", "[x, y, z] point to face")
                .string("look_at_entity", "Player name or entity UUID to face")
                .build(),
            ReplayTools::setCamera);

        r.register("spectate",
            "Puts the camera in a player's view (first person), like Flashback's Spectate button. Pass no player to stop spectating.",
            Schema.object().string("player", "Player name or UUID; omit to stop spectating").build(),
            a -> {
                FB.server();
                LocalPlayer player = Minecraft.getInstance().player;
                if (player == null) {
                    throw new ToolException("No camera player");
                }
                if (!a.has("player")) {
                    Minecraft.getInstance().setCameraEntity(player);
                    return ToolResults.text("Stopped spectating");
                }
                Entity target = findEntity(a.string("player"));
                player.connection.sendCommand("spectate " + target.getUUID());
                return ToolResults.text("Spectating " + target.getName().getString() + " (takes effect on the next tick)");
            });

        r.registerQuiet("list_entities",
            "Entities loaded around the camera (in a replay, at the current tick) or around the player (in a live world): players by default. "
                + "Position, speed (blocks/s), size, state (sprinting, sneaking, flying...), health, distance.",
            Schema.object()
                .bool("players_only", "Only players (default true)")
                .number("radius", "Only within this many blocks of the camera (default unlimited)")
                .integer("limit", "Max entities (default 50)")
                .build(),
            ReplayTools::listEntities);

        r.registerQuiet("get_entity",
            "Everything about one entity (player name or UUID), in a replay or a live world: position, velocity and speed, size, "
                + "pose, attributes (movement_speed, scale, step_height, jump_strength, gravity), effects, equipment, custom name, "
                + "hologram text, game mode and ping, and whether a player is a server NPC (not in the tab list).",
            Schema.object().string("entity", "Player name or entity UUID").required("entity").build(),
            a -> ToolResults.json(Json.entityDetail(findEntity(a.string("entity")), cameraPosition())));
    }

    // ------------------------------------------------------------------

    static JsonObject status() {
        JsonObject json = new JsonObject();
        json.addProperty("modVersion", FlashbackMcpMod.version());
        json.addProperty("flashbackVersion", FlashbackMcpMod.modVersion("flashback"));
        json.addProperty("minecraftVersion", FlashbackMcpMod.modVersion("minecraft"));
        json.addProperty("irisLoaded", !FlashbackMcpMod.modVersion("iris").equals("missing"));
        json.addProperty("connection", FlashbackMcpMod.connectionStatus());
        boolean inReplay = FB.inReplay();
        json.addProperty("inReplay", inReplay);
        json.addProperty("exporting", Flashback.isExporting());
        json.addProperty("recording", Flashback.RECORDER != null);
        if (FlashbackMcpMod.config().lowEndMode) {
            json.addProperty("performance", "LOW-END PC: captures are limited to 480 px and 4 frames and are spaced out; "
                + "the game freezes while each capture renders. Capture sparingly (prefer one screenshot or 2-3 frames), "
                + "make_shot with preview_frames 2, scan only the range you need, and never queue many captures at once.");
        }
        if (!inReplay) {
            String server = dev.kickcat.flashbackmcp.live.LiveGuard.serverKey();
            if (server != null && Minecraft.getInstance().player != null) {
                json.addProperty("inWorld", server);
                json.addProperty("aiMayMovePlayer", dev.kickcat.flashbackmcp.live.LiveGuard.autoMoveAllowed());
                var script = dev.kickcat.flashbackmcp.live.ScriptRunner.current();
                if (script != null && script.isRunning()) {
                    json.addProperty("script", "running (see script_status)");
                }
                json.addProperty("hint", "In a live world (not a replay). Live tools: get_player_state, scan_area, find_path, plan_tour, "
                    + "run_script, script_status, stop_script, recording. Read get_guide topic \"live\" first. "
                    + "To edit a replay: list_replays and open_replay.");
            } else {
                json.addProperty("hint", "No replay open. Use list_replays and open_replay.");
            }
            return ToolResults.json(json);
        }
        ReplayServer server = FB.server();
        FlashbackMeta meta = server.getMetadata();
        json.addProperty("replayName", meta.name);
        json.addProperty("replayId", meta.replayIdentifier.toString());
        json.addProperty("worldName", meta.worldName);
        json.addProperty("tick", server.getReplayTick());
        json.addProperty("time", FB.timecode(server.getReplayTick()));
        json.addProperty("totalTicks", server.getTotalReplayTicks());
        json.addProperty("length", FB.timecode(server.getTotalReplayTicks()));
        json.addProperty("paused", server.replayPaused);
        json.addProperty("speed", server.getDesiredTickRate(true) / 20.0);
        json.addProperty("markers", meta.replayMarkers.size());
        if (!Flashback.isExporting()) {
            FB.readScenes(s -> {
                json.addProperty("scene", s.scenes().get(s.index()).name);
                json.addProperty("sceneIndex", s.index());
                json.addProperty("sceneCount", s.scenes().size());
                return null;
            });
        }
        json.add("camera", cameraJson());
        return ToolResults.json(json);
    }

    private static JsonObject listReplays(Args a) {
        int limit = a.intValue("limit", 30);
        Path folder = Flashback.getReplayFolder();
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(folder)) {
            try (Stream<Path> stream = Files.list(folder)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".zip")).forEach(files::add);
            } catch (IOException e) {
                throw new ToolException("Could not list " + folder + ": " + e.getMessage());
            }
        }
        files.sort(Comparator.comparingLong((Path p) -> p.toFile().lastModified()).reversed());
        JsonArray array = new JsonArray();
        for (Path file : files.subList(0, Math.min(limit, files.size()))) {
            JsonObject entry = new JsonObject();
            entry.addProperty("file", file.getFileName().toString());
            entry.addProperty("sizeMB", Math.round(file.toFile().length() / 10485.76) / 100.0);
            entry.addProperty("modified", java.time.Instant.ofEpochMilli(file.toFile().lastModified()).toString());
            try (FileSystem fs = FileSystems.newFileSystem(file)) {
                Path metaPath = fs.getPath("/metadata.json");
                if (Files.exists(metaPath)) {
                    JsonObject meta = JsonParser.parseString(Files.readString(metaPath)).getAsJsonObject();
                    if (meta.has("name")) {
                        entry.addProperty("name", meta.get("name").getAsString());
                    }
                    if (meta.has("total_ticks")) {
                        int ticks = meta.get("total_ticks").getAsInt();
                        entry.addProperty("totalTicks", ticks);
                        entry.addProperty("length", FB.timecode(ticks));
                    }
                    if (meta.has("world_name") && !meta.get("world_name").isJsonNull()) {
                        entry.addProperty("world", meta.get("world_name").getAsString());
                    }
                }
            } catch (Exception ignored) {
            }
            array.add(entry);
        }
        JsonObject json = new JsonObject();
        json.addProperty("folder", folder.toString());
        json.addProperty("count", files.size());
        json.add("replays", array);
        return ToolResults.json(json);
    }

    private static JsonObject openReplay(Args a) {
        String file = a.string("file");
        Path path = Path.of(file);
        if (!path.isAbsolute()) {
            path = Flashback.getReplayFolder().resolve(file);
        }
        if (!Files.isRegularFile(path)) {
            throw new ToolException("Replay not found: " + path);
        }
        if (Flashback.RECORDER != null) {
            throw new ToolException("Flashback is recording; stop the recording before opening a replay.");
        }
        Flashback.openReplayWorld(path);
        return ToolResults.text("Opening " + path.getFileName() + ". Poll get_status until inReplay is true.");
    }

    static Vec3 cameraPosition() {
        Entity camera = Minecraft.getInstance().getCameraEntity();
        if (camera == null) {
            camera = Minecraft.getInstance().player;
        }
        return camera == null ? Vec3.ZERO : camera.position();
    }

    private static JsonObject camera() {
        return ToolResults.json(cameraJson());
    }

    static JsonObject cameraJson() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        JsonObject json = new JsonObject();
        if (player == null) {
            json.addProperty("available", false);
            return json;
        }
        Entity camera = mc.getCameraEntity();
        json.add("position", Json.vec(player.position()));
        json.add("eyePosition", Json.vec(player.getEyePosition()));
        json.addProperty("yaw", Json.round(player.getYRot()));
        json.addProperty("pitch", Json.round(player.getXRot()));
        json.addProperty("dimension", player.level().dimension().identifier().toString());
        if (camera != null && camera != player) {
            json.addProperty("spectating", camera.getName().getString());
            json.addProperty("spectatingUuid", camera.getUUID().toString());
        }
        if (FB.inReplay() && !Flashback.isExporting()) {
            var visuals = FB.editor().replayVisuals;
            if (visuals.overrideFov) {
                json.addProperty("fovOverride", visuals.overrideFovAmount);
            }
            if (visuals.overrideRoll) {
                json.addProperty("roll", visuals.overrideRollAmount);
            }
        }
        return json;
    }

    private static JsonObject setCamera(Args a) {
        FB.server();
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            throw new ToolException("No camera player");
        }
        if (Minecraft.getInstance().getCameraEntity() != player) {
            Minecraft.getInstance().setCameraEntity(player);
        }
        Vec3 position = player.position();
        if (a.has("position")) {
            double[] p = a.vec3("position");
            position = new Vec3(p[0], p[1], p[2]);
        }
        float yaw = player.getYRot();
        float pitch = player.getXRot();
        Vec3 lookAt = null;
        if (a.has("look_at")) {
            double[] p = a.vec3("look_at");
            lookAt = new Vec3(p[0], p[1], p[2]);
        } else if (a.has("look_at_entity")) {
            lookAt = findEntity(a.string("look_at_entity")).getEyePosition();
        }
        if (lookAt != null) {
            Vec3 eye = position.add(0, player.getEyeHeight(), 0);
            dev.kickcat.flashbackmcp.common.plan.Vec3 dir = new dev.kickcat.flashbackmcp.common.plan.Vec3(
                lookAt.x - eye.x, lookAt.y - eye.y, lookAt.z - eye.z);
            yaw = (float) dir.yawDegrees();
            pitch = (float) dir.pitchDegrees();
        } else {
            if (a.has("yaw")) {
                yaw = (float) a.doubleValue("yaw");
            }
            if (a.has("pitch")) {
                pitch = (float) a.doubleValue("pitch");
            }
        }
        player.snapTo(position.x, position.y, position.z, yaw, Math.max(-90, Math.min(90, pitch)));
        player.setDeltaMovement(Vec3.ZERO);
        return camera();
    }

    private static JsonObject listEntities(Args a) {
        if (Minecraft.getInstance().level == null) {
            throw new ToolException("Not in a world or replay");
        }
        boolean playersOnly = a.bool("players_only", true);
        double radius = a.doubleValue("radius", Double.MAX_VALUE);
        int limit = a.intValue("limit", 50);
        Vec3 from = cameraPosition();
        LocalPlayer self = Minecraft.getInstance().player;
        List<Entity> entities = new ArrayList<>();
        for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
            if (entity == self || (playersOnly && !(entity instanceof Player))) {
                continue;
            }
            if (entity.position().distanceTo(from) <= radius) {
                entities.add(entity);
            }
        }
        entities.sort(Comparator.comparingDouble(e -> e.position().distanceTo(from)));
        JsonArray array = new JsonArray();
        for (Entity entity : entities.subList(0, Math.min(limit, entities.size()))) {
            array.add(Json.entity(entity, from));
        }
        JsonObject json = new JsonObject();
        if (FB.inReplay()) {
            json.addProperty("tick", FB.server().getReplayTick());
        }
        json.addProperty("count", entities.size());
        json.add("entities", array);
        return ToolResults.json(json);
    }

    /** Finds a loaded entity by UUID or (player) name, case-insensitive. */
    public static Entity findEntity(String query) {
        if (Minecraft.getInstance().level == null) {
            throw new ToolException("Not in a world or replay");
        }
        LocalPlayer self = Minecraft.getInstance().player;
        UUID uuid = null;
        try {
            uuid = UUID.fromString(query);
        } catch (IllegalArgumentException ignored) {
        }
        String lower = query.toLowerCase(Locale.ROOT);
        Entity byName = null;
        for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
            if (entity == self) {
                continue;
            }
            if (uuid != null && entity.getUUID().equals(uuid)) {
                return entity;
            }
            if (entity instanceof Player && entity.getName().getString().toLowerCase(Locale.ROOT).equals(lower)) {
                byName = entity;
            }
        }
        if (byName != null) {
            return byName;
        }
        // Any entity by its (custom) name, ignoring colours and quotes; nearest match wins.
        String q = lower.replaceAll("\u00a7.", "").replace("\"", "").trim();
        Entity near = null;
        double best = Double.MAX_VALUE;
        for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
            if (entity == self) {
                continue;
            }
            String name = entity.getName().getString().toLowerCase(Locale.ROOT).replaceAll("\u00a7.", "").replace("\"", "").trim();
            if (!q.isEmpty() && (name.equals(q) || name.contains(q))) {
                double d = self == null ? 0 : entity.distanceToSqr(self);
                if (name.equals(q)) {
                    d -= 1e9;
                }
                if (d < best) {
                    best = d;
                    near = entity;
                }
            }
        }
        if (near != null) {
            return near;
        }
        throw new ToolException("No loaded entity '" + query + "'" + (FB.inReplay() ? " at this tick" : " nearby")
            + ". It may be far away or not present yet; " + (FB.inReplay() ? "seek to a moment where it is near the camera, or " : "")
            + "use list_entities.");
    }
}
