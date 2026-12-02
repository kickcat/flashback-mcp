package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.capture.FrameCapture;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.job.Jobs;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Looking at the replay: screenshots, frame strips, top-down maps, and job control. */
public final class CaptureTools {

    private CaptureTools() {
    }

    public static void register(ToolRegistry r) {
        r.registerAsync("screenshot",
            "Renders one frame exactly as an export would (with shaders/visuals) and returns it as an image. Default: current tick and current camera. "
                + "Give tick to look at another moment, and camera_position + yaw/pitch or look_at to look from elsewhere. use_keyframes=true renders through the scene's camera keyframes instead.",
            Schema.object()
                .integer("tick", "Tick to render (default current)")
                .numberArray("camera_position", "[x, y, z] camera eye position")
                .number("yaw", "Yaw degrees")
                .number("pitch", "Pitch degrees")
                .numberArray("look_at", "[x, y, z] point to face from camera_position")
                .bool("use_keyframes", "Render through the scene's keyframes (default false)")
                .integer("width", "Width in pixels (default from config, 960)")
                .build(),
            a -> capture(a, 1, true));

        r.registerAsync("sample_frames",
            "Renders N frames spread evenly over a tick range (default: through the scene's keyframes, i.e. what the shot will look like) and returns them as images. Use to review a shot or skim a moment. Max 12 frames.",
            Schema.object()
                .integer("start_tick", "Range start").integer("end_tick", "Range end")
                .integer("frames", "How many frames (default 6, max 12)")
                .bool("use_keyframes", "Apply the scene's keyframes (default true)")
                .numberArray("camera_position", "Fixed camera instead of keyframes: [x, y, z] eye position")
                .number("yaw", "Yaw for the fixed camera").number("pitch", "Pitch for the fixed camera")
                .numberArray("look_at", "Point the fixed camera faces")
                .integer("width", "Width in pixels (default 960)")
                .required("start_tick", "end_tick").build(),
            a -> capture(a, Math.max(1, Math.min(12, a.intValue("frames", 6))), false));

        r.registerAsync("top_down_map",
            "Renders a straight-down view centred on a point (or the camera) to see the layout of an area: buildings, paths, where players are. height = blocks above the centre (default 60).",
            Schema.object()
                .numberArray("center", "[x, y, z] centre (default camera position)")
                .number("height", "Blocks above centre (default 60)")
                .integer("tick", "Tick (default current)")
                .integer("width", "Width in pixels (default 960)")
                .build(),
            CaptureTools::topDown);

        r.registerQuiet("job_status", "Progress of a background job (scan_replay etc.).",
            Schema.object().string("id", "Job id").required("id").build(),
            a -> {
                JsonObject status = Jobs.status(a.string("id"));
                if (status == null) {
                    throw new ToolException("No job " + a.string("id"));
                }
                return ToolResults.json(status);
            });

        r.registerAsync("wait_job",
            "Waits for a background job to finish (up to timeout_seconds, default 90) and returns its result, or its progress if still running.",
            Schema.object().string("id", "Job id").integer("timeout_seconds", "Max wait (default 90, max 100)").required("id").build(),
            a -> Jobs.await(a.string("id"), Math.max(1, Math.min(100, a.intValue("timeout_seconds", 90))) * 1000L));

        r.register("cancel_job", "Cancels a background job.",
            Schema.object().string("id", "Job id").required("id").build(),
            a -> ToolResults.text(Jobs.cancel(a.string("id")) ? "Cancelled" : "Job not running"));

        r.registerQuiet("list_jobs", "Background jobs and their state.", Schema.object().build(), a -> ToolResults.json(Jobs.list()));
    }

    /** Runs a supplier on the client thread and flattens the returned future. */
    static <T> CompletableFuture<T> onClient(Supplier<CompletableFuture<T>> supplier) {
        return Minecraft.getInstance().submit(supplier).thenCompose(f -> f);
    }

    static int defaultWidth(Args a) {
        int width = a.intValue("width", FlashbackMcpMod.config().captureWidth);
        return Math.max(160, Math.min(1920, width));
    }

    private static CompletableFuture<JsonObject> capture(Args a, int frames, boolean single) {
        return onClient(() -> {
            FB.requireNotExporting();
            int now = FB.server().getReplayTick();
            FrameCapture.Request request = new FrameCapture.Request();
            if (single) {
                request.startTick = FB.clampTick(a.intValue("tick", now));
                request.endTick = request.startTick;
                request.applyKeyframes = a.bool("use_keyframes", false);
            } else {
                request.startTick = FB.clampTick(a.intValue("start_tick"));
                request.endTick = FB.clampTick(a.intValue("end_tick"));
                if (request.endTick < request.startTick || (request.endTick == request.startTick && frames > 1)) {
                    throw new ToolException("end_tick must be after start_tick");
                }
                request.applyKeyframes = a.bool("use_keyframes", !a.has("camera_position"));
            }
            request.frames = frames;
            request.width = defaultWidth(a);
            request.height = (int) Math.round(request.width * 9 / 16.0);
            request.jpegQuality = (float) FlashbackMcpMod.config().jpegQuality;
            applyCamera(a, request);
            FrameCapture.applyLimits(request);
            JsonObject info = FrameCapture.describe(request);
            List<String> reports = reports(request);
            return FrameCapture.submit(request).thenApply(list -> imagesResult(info, list, request, reports));
        });
    }

    /** Frame ticks for a request, matching how frames are spread over the range. */
    static List<Integer> frameTicks(FrameCapture.Request request) {
        List<Integer> ticks = new java.util.ArrayList<>();
        int n = Math.max(1, request.frames);
        int span = request.endTick - request.startTick;
        for (int i = 0; i < n; i++) {
            ticks.add(n <= 1 ? request.startTick : request.startTick + (int) Math.round(i * span / (double) (n - 1)));
        }
        return ticks;
    }

    /** Text frame reports; call on the client thread before submitting the capture. */
    static List<String> reports(FrameCapture.Request request) {
        try {
            return dev.kickcat.flashbackmcp.capture.FrameReport.describe(request, frameTicks(request));
        } catch (Throwable t) {
            return List.of();
        }
    }

    /** Applies camera_position/yaw/pitch/look_at (eye coordinates) to a capture request. */
    static void applyCamera(Args a, FrameCapture.Request request) {
        if (!a.has("camera_position")) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        double eyeHeight = player == null ? 1.62 : player.getEyeHeight();
        double[] p = a.vec3("camera_position");
        float yaw = (float) a.doubleValue("yaw", player == null ? 0 : player.getYRot());
        float pitch = (float) a.doubleValue("pitch", 0);
        if (a.has("look_at")) {
            double[] t = a.vec3("look_at");
            var dir = new dev.kickcat.flashbackmcp.common.plan.Vec3(t[0] - p[0], t[1] - p[1], t[2] - p[2]);
            yaw = (float) dir.yawDegrees();
            pitch = (float) dir.pitchDegrees();
        }
        request.cameraPosition = new Vec3(p[0], p[1] - eyeHeight, p[2]);
        request.yaw = yaw;
        request.pitch = pitch;
    }

    static JsonObject imagesResult(JsonObject info, List<FrameCapture.Frame> frames, FrameCapture.Request request, List<String> reports) {
        JsonObject result = ToolResults.json(info);
        int span = request.endTick - request.startTick;
        for (FrameCapture.Frame frame : frames) {
            int tick = frames.size() <= 1 ? request.startTick
                : request.startTick + (int) Math.round(frame.index() * span / (double) (frames.size() - 1));
            String report = reports != null && frame.index() < reports.size() ? "\n" + reports.get(frame.index()) : "";
            ToolResults.add(result, ToolResults.textContent("Frame " + (frame.index() + 1) + "/" + frames.size()
                + " ~tick " + tick + " (" + FB.timecode(tick) + ")" + report));
            ToolResults.add(result, ToolResults.imageContent(frame.data(), frame.mimeType()));
        }
        return result;
    }

    private static CompletableFuture<JsonObject> topDown(Args a) {
        return onClient(() -> {
            FB.requireNotExporting();
            FrameCapture.Request request = new FrameCapture.Request();
            request.startTick = FB.clampTick(a.intValue("tick", FB.server().getReplayTick()));
            request.endTick = request.startTick;
            request.applyKeyframes = false;
            request.width = defaultWidth(a);
            request.height = (int) Math.round(request.width * 9 / 16.0);
            request.jpegQuality = (float) FlashbackMcpMod.config().jpegQuality;
            FrameCapture.applyLimits(request);
            Vec3 center;
            if (a.has("center")) {
                double[] c = a.vec3("center");
                center = new Vec3(c[0], c[1], c[2]);
            } else {
                center = ReplayTools.cameraPosition();
            }
            double height = a.doubleValue("height", 60);
            request.cameraPosition = center.add(0, height, 0);
            request.yaw = 180; // north at the top of the image
            request.pitch = 90;
            JsonObject info = FrameCapture.describe(request);
            info.add("center", Json.vec(center));
            info.addProperty("cameraHeight", height);
            // Visible half-width at the ground with the default 70° vertical FOV, for orientation.
            double halfHeight = height * Math.tan(Math.toRadians(35));
            info.addProperty("approxVisibleBlocksX", Math.round(halfHeight * 2 * 16 / 9.0));
            info.addProperty("approxVisibleBlocksZ", Math.round(halfHeight * 2));
            info.addProperty("orientation", "image top = north (-Z), right = east (+X)");
            List<String> reports = reports(request);
            return FrameCapture.submit(request).thenApply(list -> imagesResult(info, list, request, reports));
        });
    }
}
