package dev.kickcat.flashbackmcp.capture;

import com.google.gson.JsonObject;
import com.moulberry.flashback.Flashback;
import com.moulberry.flashback.combo_options.ExportProjection;
import com.moulberry.flashback.combo_options.VideoCodec;
import com.moulberry.flashback.combo_options.VideoContainer;
import com.moulberry.flashback.exporting.ExportJob;
import com.moulberry.flashback.exporting.ExportSettings;
import com.moulberry.flashback.playback.ReplayServer;
import com.moulberry.flashback.state.EditorState;
import dev.kickcat.flashbackmcp.FlashbackMcpMod;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.tool.ToolException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

/**
 * Renders frames through Flashback's own exporter (as a PNG sequence into a temp folder), so what
 * Claude sees is exactly what an export would produce. One capture runs at a time; the editor UI
 * hides for the moment it takes, the same as Flashback's "Export Screenshot".
 */
public final class FrameCapture {

    /** Export name used to recognise our jobs (their "export finished" popups are suppressed). */
    public static final String EXPORT_NAME = "flashback-mcp-capture";

    public record Frame(int index, byte[] data, String mimeType) {
    }

    public static final class Request {
        public int startTick;
        public int endTick;
        /** Number of frames wanted (spread evenly over the range). */
        public int frames = 1;
        public int width = 960;
        public int height = 540;
        /** Apply the scene's keyframes (camera paths etc.). False = use the camera below as is. */
        public boolean applyKeyframes = true;
        public Vec3 cameraPosition;
        public float yaw;
        public float pitch;
        public float jpegQuality = 0.82f;

        final CompletableFuture<List<Frame>> result = new CompletableFuture<>();
    }

    private static final Deque<Request> QUEUE = new ArrayDeque<>();
    private static Request active;
    private static ExportJob activeJob;
    private static Path activeDir;
    private static long activeStarted;
    private static RestoreState restore;

    private record RestoreState(Vec3 position, float yaw, float pitch, int tick, boolean paused) {
    }

    private FrameCapture() {
    }

    /** Queues a capture. Call on the client thread. */
    /** Applies the performance limits (low-end mode); call before computing frame reports. */
    public static void applyLimits(Request request) {
        var config = dev.kickcat.flashbackmcp.FlashbackMcpMod.config();
        if (request.width > config.maxCaptureWidth()) {
            request.width = config.maxCaptureWidth();
            request.height = (int) Math.round(request.width * 9 / 16.0);
        }
        request.frames = Math.max(1, Math.min(request.frames, config.maxFrames()));
    }

    private static void requireVisibleWindow() {
        if (Minecraft.getInstance().getWindow().isMinimized()) {
            throw new ToolException("The Minecraft window is minimized, so frames cannot be captured. Ask the user to restore the window "
                + "(and keep it open while you work), then try again.");
        }
    }

    public static CompletableFuture<List<Frame>> submit(Request request) {
        applyLimits(request);
        requireVisibleWindow();
        if (Minecraft.getInstance().getWindow().isFullscreen()) {
            throw new ToolException("Minecraft is in fullscreen; Flashback cannot capture frames in fullscreen. Leave fullscreen (F11) first.");
        }
        FB.server();
        request.width = Math.max(64, request.width & ~1);
        request.height = Math.max(36, request.height & ~1);
        QUEUE.add(request);
        return request.result;
    }

    /** True while one of our export jobs is running (used to hide its "export finished" popup). */
    public static boolean isCapturing() {
        return active != null && Flashback.EXPORT_JOB == activeJob;
    }

    /** Frees the thumbnail of a suppressed "export finished" entry. */
    public static void discardThumbnail(Object entry) {
        try {
            java.lang.reflect.Field field = entry.getClass().getDeclaredField("thumbnail");
            field.setAccessible(true);
            Object thumbnail = field.get(entry);
            if (thumbnail instanceof AutoCloseable closeable) {
                closeable.close();
            }
        } catch (Throwable ignored) {
        }
    }

    public static boolean busy() {
        return active != null || !QUEUE.isEmpty();
    }

    /** Drives captures; call every client tick. */
    public static void tick() {
        if (active != null) {
            if (Flashback.EXPORT_JOB == activeJob) {
                // Still waiting for Flashback to run it (it runs inside the next frame).
                if (System.currentTimeMillis() - activeStarted > 120_000) {
                    Flashback.EXPORT_JOB = null;
                    finish(new ToolException("Capture did not start within 2 minutes"));
                }
                return;
            }
            finish(null);
        }

        if (!QUEUE.isEmpty() && FB.inReplay() && !settled()) {
            // The previous capture's seek back is still running: starting now would leave Flashback's
            // loading screen up, its UI would never hand over, and the export would never run.
            return;
        }

        if (QUEUE.isEmpty() || Flashback.EXPORT_JOB != null || !FB.inReplay()) {
            if (!QUEUE.isEmpty() && !FB.inReplay()) {
                for (Iterator<Request> it = QUEUE.iterator(); it.hasNext(); ) {
                    it.next().result.completeExceptionally(new ToolException("The replay was closed before the capture ran"));
                    it.remove();
                }
            }
            return;
        }

        if (Minecraft.getInstance().getWindow().isMinimized()) {
            // Never start an export while minimized: the game would freeze until it ends and the
            // window could not be restored. Fail the queued requests with a clear message instead.
            for (Iterator<Request> it = QUEUE.iterator(); it.hasNext(); ) {
                it.next().result.completeExceptionally(new ToolException("The Minecraft window was minimized; restore it and try again."));
                it.remove();
            }
            return;
        }

        Request request = QUEUE.poll();
        try {
            start(request);
        } catch (Throwable t) {
            request.result.completeExceptionally(t);
            active = null;
            activeJob = null;
        }
    }

    private static int settleTicks;

    /** True once no seek is pending and no loading screen is shown for a few ticks in a row. */
    private static boolean settled() {
        Minecraft mc = Minecraft.getInstance();
        ReplayServer server = Flashback.getReplayServer();
        boolean busy = mc.gui.screen() instanceof net.minecraft.client.gui.screens.ProgressScreen
            || mc.gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen
            || (server != null && (server.jumpToTick >= 0 || server.isProcessingSnapshot || server.fastForwarding));
        settleTicks = busy ? 0 : settleTicks + 1;
        return settleTicks >= Math.max(3, dev.kickcat.flashbackmcp.FlashbackMcpMod.config().captureGapTicks());
    }

    private static void start(Request request) throws IOException {
        ReplayServer server = FB.server();
        EditorState editor = FB.editor();
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) {
            throw new ToolException("No camera player");
        }
        restore = new RestoreState(player.position(), player.getYRot(), player.getXRot(), server.getReplayTick(), server.replayPaused);

        Path dir = Files.createTempDirectory("flashback-mcp-capture");
        int start = request.startTick;
        int end = Math.max(start, request.endTick);
        double seconds = (end - start) / 20.0;
        double framerate = request.frames <= 1 || end == start ? 1.0 : Math.max(0.05, request.frames / seconds);

        Vec3 camera = request.cameraPosition != null ? request.cameraPosition : player.position();
        float yaw = request.cameraPosition != null ? request.yaw : player.getYRot();
        float pitch = request.cameraPosition != null ? request.pitch : player.getXRot();
        if (request.cameraPosition != null) {
            // ExportJob only applies its initial camera when it has to seek to the start tick,
            // so put the camera there ourselves too (restored when the capture ends).
            if (Minecraft.getInstance().getCameraEntity() != player) {
                Minecraft.getInstance().setCameraEntity(player);
            }
            player.snapTo(camera.x, camera.y, camera.z, yaw, pitch);
            player.setDeltaMovement(Vec3.ZERO);
        }

        EditorState copy = request.applyKeyframes ? editor.copy() : editor.copyWithoutKeyframes();
        VideoCodec codec = VideoContainer.PNG_SEQUENCE.getSupportedVideoCodecs(false)[0];
        String encoder = codec.getEncoders()[0];

        ExportSettings settings = new ExportSettings(EXPORT_NAME, copy,
            camera, yaw, pitch,
            request.width, request.height, start, end,
            ExportProjection.PERSPECTIVE, 1.0f,
            framerate, false, false,
            VideoContainer.PNG_SEQUENCE, codec, encoder, 0, false, false, true,
            false, null,
            dir, "%04d");

        active = request;
        activeDir = dir;
        activeStarted = System.currentTimeMillis();
        activeJob = new ExportJob(settings);
        Flashback.EXPORT_JOB = activeJob;
    }

    private static void finish(Throwable error) {
        Request request = active;
        Path dir = activeDir;
        active = null;
        activeJob = null;
        activeDir = null;
        settleTicks = 0;

        restoreCamera();

        if (error != null) {
            request.result.completeExceptionally(error);
            deleteQuietly(dir);
            return;
        }
        try {
            List<Path> files;
            try (Stream<Path> stream = Files.list(dir)) {
                files = stream.filter(p -> p.getFileName().toString().endsWith(".png"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
            }
            if (files.isEmpty()) {
                throw new ToolException("Flashback produced no frames (check the game log for export errors)");
            }
            List<Path> picked = pickEvenly(files, Math.max(1, request.frames));
            List<Frame> frames = new ArrayList<>();
            for (int i = 0; i < picked.size(); i++) {
                byte[] png = Files.readAllBytes(picked.get(i));
                frames.add(encode(i, png, request.jpegQuality));
            }
            request.result.complete(frames);
        } catch (Throwable t) {
            request.result.completeExceptionally(t);
        } finally {
            deleteQuietly(dir);
        }
    }

    private static void restoreCamera() {
        RestoreState state = restore;
        restore = null;
        if (state == null) {
            return;
        }
        try {
            LocalPlayer player = Minecraft.getInstance().player;
            ReplayServer server = Flashback.getReplayServer();
            if (server != null) {
                server.goToReplayTick(state.tick);
                server.replayPaused = state.paused;
            }
            if (player != null) {
                player.snapTo(state.position.x, state.position.y, state.position.z, state.yaw, state.pitch);
                player.setDeltaMovement(Vec3.ZERO);
            }
        } catch (Throwable t) {
            FlashbackMcpMod.LOGGER.warn("Could not restore camera after capture", t);
        }
    }

    static List<Path> pickEvenly(List<Path> files, int count) {
        if (files.size() <= count) {
            return files;
        }
        List<Path> picked = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int index = count == 1 ? 0 : (int) Math.round(i * (files.size() - 1) / (double) (count - 1));
            picked.add(files.get(index));
        }
        return picked;
    }

    /** PNG to JPEG (smaller for the model); falls back to the PNG if ImageIO is unavailable. */
    static Frame encode(int index, byte[] png, float quality) {
        try {
            BufferedImage image = ImageIO.read(new java.io.ByteArrayInputStream(png));
            if (image == null) {
                return new Frame(index, png, "image/png");
            }
            BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            rgb.getGraphics().drawImage(image, 0, 0, null);
            Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
            if (!writers.hasNext()) {
                return new Frame(index, png, "image/png");
            }
            ImageWriter writer = writers.next();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (ImageOutputStream stream = ImageIO.createImageOutputStream(out)) {
                writer.setOutput(stream);
                ImageWriteParam param = writer.getDefaultWriteParam();
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(Math.max(0.1f, Math.min(1f, quality)));
                writer.write(null, new IIOImage(rgb, null, null), param);
            } finally {
                writer.dispose();
            }
            return new Frame(index, out.toByteArray(), "image/jpeg");
        } catch (Throwable t) {
            return new Frame(index, png, "image/png");
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    /** Describes the camera of a capture request for tool output. */
    public static JsonObject describe(Request request) {
        JsonObject json = new JsonObject();
        json.addProperty("startTick", request.startTick);
        json.addProperty("endTick", request.endTick);
        json.addProperty("frames", request.frames);
        json.addProperty("width", request.width);
        json.addProperty("height", request.height);
        json.addProperty("keyframesApplied", request.applyKeyframes);
        return json;
    }
}
