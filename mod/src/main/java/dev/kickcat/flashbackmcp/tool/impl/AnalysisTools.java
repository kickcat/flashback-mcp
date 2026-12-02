package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.moulberry.flashback.keyframe.impl.CameraKeyframe;
import com.moulberry.flashback.keyframe.impl.FOVKeyframe;
import com.moulberry.flashback.keyframe.interpolation.InterpolationType;
import com.moulberry.flashback.keyframe.types.CameraKeyframeType;
import com.moulberry.flashback.keyframe.types.FOVKeyframeType;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.state.EditorScene;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.capture.FrameCapture;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner;
import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.common.plan.WorldProbe;
import dev.kickcat.flashbackmcp.common.scan.ReplayEvent;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.flashback.SceneEdit;
import dev.kickcat.flashbackmcp.job.Jobs;
import dev.kickcat.flashbackmcp.scan.PositionSampler;
import dev.kickcat.flashbackmcp.scan.ScanJob;
import dev.kickcat.flashbackmcp.scan.ScanStore;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.joml.Vector3d;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Replay scanning, highlights, trajectories, and automatic shot building. */
public final class AnalysisTools {

    private AnalysisTools() {
    }

    public static void register(ToolRegistry r) {
        r.register("scan_replay",
            "Starts a background job that fast-forwards through the replay (or a tick range) and records events (damage, kills, deaths, explosions, totems, advancements, block breaks, chat kill messages) and every player's path. "
                + "Returns a job id: call wait_job. A 1.5 h replay takes a few minutes. The result lists highlights ranked by score. The current playback position is restored afterwards.",
            Schema.object()
                .integer("start_tick", "Range start (default 0)")
                .integer("end_tick", "Range end (default end of replay)")
                .integer("sample_every", "Record player positions every N ticks (default 5)")
                .build(),
            a -> {
                ReplayServer server = FB.server();
                FB.requireNotExporting();
                int start = FB.clampTick(a.intValue("start_tick", 0));
                int end = FB.clampTick(a.intValue("end_tick", server.getTotalReplayTicks()));
                if (end <= start) {
                    throw new ToolException("end_tick must be after start_tick");
                }
                String id = Jobs.start("scan", new ScanJob(start, end, Math.max(1, Math.min(40, a.intValue("sample_every", 5)))));
                JsonObject json = new JsonObject();
                json.addProperty("job", id);
                json.addProperty("ticks", end - start);
                json.addProperty("hint", "call wait_job with this id");
                return ToolResults.json(json);
            });

        r.registerQuiet("get_scan_summary",
            "Results of earlier scans of the open replay (kept on disk): players, event counts, top highlights with tick ranges and centre positions.",
            Schema.object().integer("max_highlights", "How many highlights (default 15)").build(),
            a -> ToolResults.json(ScanStore.summary(scan(), a.intValue("max_highlights", 15))));

        r.registerQuiet("find_highlights",
            "Re-ranks highlights from the scan with your own window length and event weights, e.g. weights {\"player_death\": 15, \"explosion\": 2}.",
            Schema.object()
                .integer("window_seconds", "Highlight window length (default 20)")
                .integer("max", "Max results (default 15)")
                .anyObject("weights", "Event type -> weight")
                .build(),
            AnalysisTools::findHighlights);

        r.registerQuiet("query_events",
            "Lists scanned events, filtered by type, player and tick range.",
            Schema.object()
                .stringArray("types", "Event types: player_death, death, kill_message, damage, player_damage, crit, explosion, totem, advancement, challenge, title, lightning, boss, chat, block_break, fast_travel, big_fall, gathering")
                .string("player", "Only events involving this player")
                .integer("start_tick", "From tick").integer("end_tick", "To tick")
                .integer("limit", "Max events (default 100)")
                .build(),
            AnalysisTools::queryEvents);

        r.registerQuiet("get_trajectory",
            "A player's recorded path from the scan: tick, position, yaw, health, every N ticks.",
            Schema.object()
                .string("player", "Player name or UUID").required("player")
                .integer("start_tick", "From tick").integer("end_tick", "To tick")
                .integer("every", "One sample per N ticks (default 20)")
                .build(),
            AnalysisTools::trajectory);

        r.registerAsync("make_shot",
            "Builds a camera shot following a player and writes it as sparse, smooth camera keyframes in the current scene (one undo step), sets the scene's in/out to the shot, and returns preview frames. "
                + "Types: orbit (circles the player), follow (behind, over the shoulder), front (facing the player), side (tracking from the side), flyby (passes by), static (fixed tripod that pans), crane (rises up and back), top_down. "
                + "Avoids walls by moving the camera. If the range was not scanned yet it scans it first. Use new_scene to put the shot in its own scene.",
            Schema.object()
                .enumString("type", "Shot type", "orbit", "follow", "front", "side", "flyby", "static", "crane", "top_down")
                .string("player", "Player to film (name or UUID)")
                .numberArray("target_position", "Film a fixed point instead of a player: [x, y, z]")
                .integer("start_tick", "Shot start").integer("end_tick", "Shot end")
                .number("distance", "Camera distance in blocks (type default if omitted)")
                .number("height", "Camera height above the player's eyes")
                .number("angle", "Angle around the player in degrees (0 behind, 90 right side, 180 front)")
                .number("orbit_degrees", "For orbit: how far to circle (default 180, negative = other way)")
                .numberArray("camera_position", "For static: fixed camera eye position")
                .number("fov", "Vertical FOV for the shot (adds an FOV keyframe; default leaves FOV alone)")
                .integer("key_interval", "Ticks between keyframes before simplification (default 20)")
                .string("new_scene", "Create a new scene with this name for the shot")
                .bool("set_in_out", "Set the scene's in/out to the shot (default true)")
                .integer("preview_frames", "Frames to render for review (default 4, 0 = none, max 8)")
                .required("type", "start_tick", "end_tick").build(),
            AnalysisTools::makeShot);
    }

    // ------------------------------------------------------------------

    private static ScanStore.ScanData scan() {
        ScanStore.ScanData data = ScanStore.get(FB.meta().replayIdentifier);
        if (data == null) {
            throw new ToolException("This replay has not been scanned yet. Run scan_replay first.");
        }
        return data;
    }

    private static JsonObject findHighlights(Args a) {
        ScanStore.ScanData data = scan();
        java.util.Map<String, Double> weights = new java.util.HashMap<>(dev.kickcat.flashbackmcp.common.scan.HighlightFinder.DEFAULT_WEIGHTS);
        if (a.has("weights")) {
            a.object("weights").entrySet().forEach(e -> weights.put(e.getKey(), e.getValue().getAsDouble()));
        }
        var highlights = dev.kickcat.flashbackmcp.common.scan.HighlightFinder.find(data.allEvents(), data.totalTicks,
            a.intValue("window_seconds", 20) * 20, a.intValue("max", 15), weights);
        JsonArray array = new JsonArray();
        for (var h : highlights) {
            JsonObject hj = new JsonObject();
            hj.addProperty("startTick", h.startTick());
            hj.addProperty("endTick", h.endTick());
            hj.addProperty("start", FB.timecode(h.startTick()));
            hj.addProperty("label", h.label());
            hj.addProperty("score", h.score());
            JsonArray players = new JsonArray();
            h.players().forEach(players::add);
            hj.add("players", players);
            JsonObject counts = new JsonObject();
            h.eventCounts().forEach(counts::addProperty);
            hj.add("events", counts);
            if (h.center() != null) {
                hj.add("center", Json.vec(h.center().x(), h.center().y(), h.center().z()));
            }
            array.add(hj);
        }
        JsonObject json = new JsonObject();
        json.add("highlights", array);
        return ToolResults.json(json);
    }

    private static JsonObject queryEvents(Args a) {
        ScanStore.ScanData data = scan();
        List<String> types = a.has("types") ? a.stringList("types").stream().map(t -> t.toLowerCase(Locale.ROOT)).toList() : null;
        String player = a.has("player") ? a.string("player").toLowerCase(Locale.ROOT) : null;
        int start = a.intValue("start_tick", Integer.MIN_VALUE);
        int end = a.intValue("end_tick", Integer.MAX_VALUE);
        int limit = a.intValue("limit", 100);
        JsonArray array = new JsonArray();
        int total = 0;
        for (ReplayEvent e : data.allEvents()) {
            if (e.tick() < start || e.tick() > end) {
                continue;
            }
            if (types != null && !types.contains(e.type())) {
                continue;
            }
            if (player != null && !(lower(e.actor()).equals(player) || lower(e.target()).equals(player))) {
                continue;
            }
            total++;
            if (array.size() >= limit) {
                continue;
            }
            JsonObject ej = new JsonObject();
            ej.addProperty("tick", e.tick());
            ej.addProperty("time", FB.timecode(e.tick()));
            ej.addProperty("type", e.type());
            if (e.actor() != null) {
                ej.addProperty("actor", e.actor());
            }
            if (e.target() != null) {
                ej.addProperty("target", e.target());
            }
            if (e.hasPosition()) {
                ej.add("position", Json.vec(e.x(), e.y(), e.z()));
            }
            if (e.detail() != null) {
                ej.addProperty("detail", e.detail());
            }
            array.add(ej);
        }
        JsonObject json = new JsonObject();
        json.addProperty("matching", total);
        json.addProperty("returned", array.size());
        json.add("events", array);
        return ToolResults.json(json);
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    private static JsonObject trajectory(Args a) {
        ScanStore.ScanData data = scan();
        String player = a.string("player");
        int start = a.intValue("start_tick", Integer.MIN_VALUE);
        int end = a.intValue("end_tick", Integer.MAX_VALUE);
        int every = Math.max(1, a.intValue("every", 20));
        JsonArray array = new JsonArray();
        int lastTick = -1_000_000;
        for (PositionSampler.Sample s : data.samples) {
            if (s.tick() < start || s.tick() > end) {
                continue;
            }
            if (!s.name().equalsIgnoreCase(player) && !s.uuid().equalsIgnoreCase(player)) {
                continue;
            }
            if (s.tick() - lastTick < every) {
                continue;
            }
            lastTick = s.tick();
            JsonObject sj = new JsonObject();
            sj.addProperty("tick", s.tick());
            sj.add("position", Json.vec(s.x(), s.y(), s.z()));
            sj.addProperty("yaw", Math.round(s.yaw()));
            sj.addProperty("health", s.health());
            sj.addProperty("dimension", s.dimension());
            array.add(sj);
            if (array.size() >= 2000) {
                break;
            }
        }
        if (array.isEmpty()) {
            throw new ToolException("No samples for '" + player + "' in that range. Known players: " + data.playerUuids.keySet());
        }
        JsonObject json = new JsonObject();
        json.addProperty("player", player);
        json.add("samples", array);
        return ToolResults.json(json);
    }

    // ------------------------------------------------------------------ make_shot

    private static CompletableFuture<JsonObject> makeShot(Args a) {
        return CaptureTools.onClient(() -> {
            FB.requireNotExporting();
            int start = FB.clampTick(a.intValue("start_tick"));
            int end = FB.clampTick(a.intValue("end_tick"));
            if (end <= start) {
                throw new ToolException("end_tick must be after start_tick");
            }
            if (!a.has("player") && !a.has("target_position")) {
                throw new ToolException("Give player or target_position");
            }
            if (a.has("player")) {
                ScanStore.ScanData data = ScanStore.get(FB.meta().replayIdentifier);
                if (data == null || !data.covers(start, end)) {
                    // Scan just this range first, then build the shot.
                    int from = Math.max(0, start - 40);
                    int to = FB.clampTick(end + 40);
                    String id = Jobs.start("scan", new ScanJob(from, to, 2));
                    return Jobs.await(id, 100_000).thenCompose(result -> {
                        if (ToolResults.isError(result)) {
                            return CompletableFuture.completedFuture(result);
                        }
                        return CaptureTools.onClient(() -> buildShot(a, start, end));
                    });
                }
            }
            return buildShot(a, start, end);
        });
    }

    private static CompletableFuture<JsonObject> buildShot(Args a, int start, int end) {
        Trajectory target;
        String subject;
        if (a.has("player")) {
            ScanStore.ScanData data = scan();
            target = data.trajectory(a.string("player"));
            subject = a.string("player");
            Trajectory clipped = new Trajectory();
            for (Trajectory.Sample s : target.samples()) {
                if (s.tick() >= start - 60 && s.tick() <= end + 60) {
                    clipped.add(s.tick(), s.position(), s.yaw());
                }
            }
            target = clipped;
            if (target.isEmpty()) {
                throw new ToolException("'" + subject + "' has no recorded positions between ticks " + start + " and " + end
                    + ". Known players: " + data.playerUuids.keySet());
            }
        } else {
            double[] p = a.vec3("target_position");
            target = new Trajectory();
            target.add(start, new Vec3(p[0], p[1], p[2]), 0);
            target.add(end, new Vec3(p[0], p[1], p[2]), 0);
            subject = "point " + (int) p[0] + " " + (int) p[1] + " " + (int) p[2];
        }

        ShotPlanner.ShotRequest request = new ShotPlanner.ShotRequest();
        request.type = ShotPlanner.ShotType.parse(a.string("type"));
        request.startTick = start;
        request.endTick = end;
        request.distance = a.optDouble("distance");
        request.height = a.optDouble("height");
        request.angle = a.optDouble("angle");
        request.orbitDegrees = a.optDouble("orbit_degrees");
        request.keyInterval = Math.max(4, a.intValue("key_interval", 20));
        if (a.has("fov")) {
            request.fov = a.doubleValue("fov");
        } else {
            request.fov = Minecraft.getInstance().options.fov().get();
        }
        if (a.has("camera_position")) {
            double[] c = a.vec3("camera_position");
            request.fixedPosition = new Vec3(c[0], c[1], c[2]);
        }

        ShotPlanner.ShotPlan plan;
        try {
            plan = ShotPlanner.plan(request, target, new LevelProbe(Minecraft.getInstance().level));
        } catch (IllegalArgumentException e) {
            throw new ToolException(e.getMessage());
        }

        double eyeHeight = Minecraft.getInstance().player == null ? 1.62 : Minecraft.getInstance().player.getEyeHeight();
        int totalTicks = FB.server().getTotalReplayTicks();
        String sceneName = a.string("new_scene", null);
        boolean setInOut = a.bool("set_in_out", true);

        String sceneInfo = FB.writeScenes(s -> {
            if (sceneName != null) {
                s.scenes().add(new EditorScene(sceneName));
                s.select(s.scenes().size() - 1);
            }
            EditorScene scene = s.scenes().get(s.index());
            SceneEdit edit = new SceneEdit(scene);
            int track = edit.addTrack(CameraKeyframeType.INSTANCE);
            for (ShotPlanner.CameraKey key : plan.keys()) {
                Vector3d feet = new Vector3d(key.position().x(), key.position().y() - eyeHeight, key.position().z());
                edit.setKeyframe(track, key.tick(), new CameraKeyframe(feet, key.yaw(), key.pitch(), 0f, InterpolationType.SMOOTH));
            }
            if (a.has("fov")) {
                int fovTrack = edit.findOrAddTrack(FOVKeyframeType.INSTANCE);
                edit.setKeyframe(fovTrack, start, new FOVKeyframe((float) a.doubleValue("fov"), InterpolationType.HOLD));
            }
            edit.commit(request.type.name().toLowerCase(Locale.ROOT) + " shot of " + subject);
            if (track < scene.keyframeTracks.size()) {
                scene.keyframeTracks.get(track).customName = "AI " + request.type.name().toLowerCase(Locale.ROOT) + " " + subject;
            }
            if (setInOut) {
                scene.setExportTicks(start, end, totalTicks);
            }
            return s.index() + " '" + scene.name + "'";
        });

        JsonObject info = new JsonObject();
        info.addProperty("scene", sceneInfo);
        info.addProperty("type", request.type.name().toLowerCase(Locale.ROOT));
        info.addProperty("subject", subject);
        info.addProperty("startTick", start);
        info.addProperty("endTick", end);
        info.addProperty("keyframes", plan.keys().size());
        JsonObject framing = new JsonObject();
        framing.addProperty("subjectInFramePercent", plan.framing().inFramePercent());
        framing.addProperty("subjectCenteredPercent", plan.framing().centeredPercent());
        framing.addProperty("subjectOccludedPercent", plan.framing().occludedPercent());
        info.add("framing", framing);
        JsonArray notes = new JsonArray();
        plan.notes().forEach(notes::add);
        info.add("notes", notes);
        JsonArray keys = new JsonArray();
        for (ShotPlanner.CameraKey key : plan.keys()) {
            JsonObject kj = new JsonObject();
            kj.addProperty("tick", key.tick());
            kj.add("eye", Json.vec(key.position().x(), key.position().y(), key.position().z()));
            kj.addProperty("yaw", Math.round(key.yaw() * 10) / 10.0);
            kj.addProperty("pitch", Math.round(key.pitch() * 10) / 10.0);
            keys.add(kj);
        }
        info.add("cameraKeys", keys);

        int previews = Math.max(0, Math.min(8, a.intValue("preview_frames", FlashbackMcpMod.config().lowEndMode ? 2 : 4)));
        if (previews == 0) {
            return CompletableFuture.completedFuture(ToolResults.json(info));
        }
        FrameCapture.Request capture = new FrameCapture.Request();
        capture.startTick = start;
        capture.endTick = end;
        capture.frames = previews;
        capture.applyKeyframes = true;
        capture.width = Math.min(FlashbackMcpMod.config().captureWidth, 768);
        capture.height = (int) Math.round(capture.width * 9 / 16.0);
        capture.jpegQuality = (float) FlashbackMcpMod.config().jpegQuality;
        FrameCapture.applyLimits(capture);
        List<String> reports = CaptureTools.reports(capture);
        return FrameCapture.submit(capture)
            .thenApply(frames -> CaptureTools.imagesResult(info, frames, capture, reports))
            .exceptionally(t -> {
                info.addProperty("previewError", String.valueOf(t.getCause() != null ? t.getCause().getMessage() : t.getMessage()));
                return ToolResults.json(info);
            });
    }

    /** WorldProbe backed by the replay's client level. Unloaded chunks count as empty. */
    public static final class LevelProbe implements WorldProbe {

        private final ClientLevel level;

        public LevelProbe(ClientLevel level) {
            this.level = level;
        }

        @Override
        public boolean isSolidAt(Vec3 point) {
            if (this.level == null) {
                return false;
            }
            BlockPos pos = BlockPos.containing(point.x(), point.y(), point.z());
            if (!this.level.isLoaded(pos)) {
                return false;
            }
            return !this.level.getBlockState(pos).getCollisionShape(this.level, pos).isEmpty();
        }

        @Override
        public Vec3 raycast(Vec3 from, Vec3 to) {
            if (this.level == null || Minecraft.getInstance().player == null) {
                return null;
            }
            BlockHitResult hit = this.level.clip(new ClipContext(
                new net.minecraft.world.phys.Vec3(from.x(), from.y(), from.z()),
                new net.minecraft.world.phys.Vec3(to.x(), to.y(), to.z()),
                ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, Minecraft.getInstance().player));
            if (hit.getType() == HitResult.Type.MISS) {
                return null;
            }
            return new Vec3(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z);
        }

        @Override
        public boolean hasTerrain(Vec3 point) {
            if (this.level == null) {
                return true;
            }
            BlockPos pos = BlockPos.containing(point.x(), point.y(), point.z());
            if (!this.level.isLoaded(pos)) {
                return true; // unknown: don't warn about chunks that simply aren't loaded right now
            }
            // Look for any block in a column below the point.
            for (int dy = 0; dy < 64; dy++) {
                BlockPos below = pos.below(dy);
                if (!this.level.getBlockState(below).isAir()) {
                    return true;
                }
            }
            return false;
        }
    }
}
