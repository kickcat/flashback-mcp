package dev.kickcat.flashbackmcp.capture;

import com.moulberry.flashback.keyframe.change.KeyframeChange;
import com.moulberry.flashback.keyframe.change.KeyframeChangeCameraPosition;
import com.moulberry.flashback.keyframe.change.KeyframeChangeCameraPositionOrbit;
import com.moulberry.flashback.keyframe.change.KeyframeChangeFov;
import com.moulberry.flashback.keyframe.change.KeyframeChangeTrackEntity;
import com.moulberry.flashback.keyframe.handler.KeyframeHandler;
import dev.kickcat.flashbackmcp.common.plan.ShotPlanner;
import dev.kickcat.flashbackmcp.common.plan.Trajectory;
import dev.kickcat.flashbackmcp.common.plan.Vec3;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.scan.ScanStore;
import dev.kickcat.flashbackmcp.tool.impl.AnalysisTools;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A text description of what a captured frame shows (camera pose, where each player is on screen,
 * whether blocks hide them). It goes next to every image, so AI clients or models without vision
 * can still judge framing. Must run on the client thread, before the capture changes anything.
 */
public final class FrameReport {

    private static final double MAX_DISTANCE = 128;
    private static final int MAX_PLAYERS = 6;

    private FrameReport() {
    }

    record Pose(Vec3 eye, double yaw, double pitch, double fov) {
    }

    /** Records the camera pose Flashback's keyframes would apply at a tick. */
    private static final class Recorder implements KeyframeHandler {
        Vector3d position;
        double yaw;
        double pitch;
        Float fov;

        @Override
        public boolean supportsKeyframeChange(Class<? extends KeyframeChange> clazz) {
            return clazz == KeyframeChangeCameraPosition.class || clazz == KeyframeChangeCameraPositionOrbit.class
                || clazz == KeyframeChangeTrackEntity.class || clazz == KeyframeChangeFov.class;
        }

        @Override
        public Minecraft getMinecraft() {
            return Minecraft.getInstance();
        }

        @Override
        public void applyCameraPosition(Vector3d position, double yaw, double pitch, double roll) {
            this.position = new Vector3d(position);
            this.yaw = yaw;
            this.pitch = pitch;
        }

        @Override
        public void applyFov(float fov) {
            this.fov = fov;
        }
    }

    /** One line per frame tick (same order as ticks). */
    public static List<String> describe(FrameCapture.Request request, List<Integer> ticks) {
        List<String> lines = new ArrayList<>();
        Map<String, Trajectory> paths = null;
        try {
            ScanStore.ScanData data = ScanStore.get(FB.meta().replayIdentifier);
            if (data != null) {
                paths = data.trajectories();
            }
        } catch (Throwable ignored) {
        }
        int now = FB.server().getReplayTick();
        for (int tick : ticks) {
            try {
                lines.add(describeOne(request, tick, now, paths));
            } catch (Throwable t) {
                lines.add("(no frame report: " + t.getClass().getSimpleName() + ")");
            }
        }
        return lines;
    }

    private static String describeOne(FrameCapture.Request request, int tick, int now, Map<String, Trajectory> paths) {
        Pose pose = pose(request, tick);
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "camera eye [%.1f, %.1f, %.1f] yaw %.0f pitch %.0f fov %.0f",
            pose.eye.x(), pose.eye.y(), pose.eye.z(), pose.yaw, pose.pitch, pose.fov));

        List<Subject> subjects = subjects(tick, now, paths, pose.eye);
        if (subjects == null) {
            sb.append(" | player positions unknown at this tick (run scan_replay to record them)");
            return sb.toString();
        }
        if (subjects.isEmpty()) {
            sb.append(" | no players within ").append((int) MAX_DISTANCE).append(" blocks");
            return sb.toString();
        }
        double aspect = request.height > 0 ? request.width / (double) request.height : 16 / 9.0;
        AnalysisTools.LevelProbe probe = new AnalysisTools.LevelProbe(Minecraft.getInstance().level);
        for (Subject s : subjects) {
            Vec3 head = s.feet.add(0, 1.6, 0);
            Vec3 body = s.feet.add(0, 0.9, 0);
            double distance = pose.eye.distance(body);
            double[] ndc = ShotPlanner.project(pose.eye, pose.yaw, pose.pitch, body, pose.fov, aspect);
            sb.append(" | ").append(s.name).append(": ");
            if (pose.eye.distance(s.feet.add(0, 0.9, 0)) < 1.5 && Math.abs(pose.eye.x() - s.feet.x()) < 0.8 && Math.abs(pose.eye.z() - s.feet.z()) < 0.8) {
                sb.append("the camera is INSIDE or touching this player (move the camera away)");
                continue;
            }
            if (ndc == null) {
                sb.append(String.format(Locale.ROOT, "behind the camera, %.0f blocks", distance));
                continue;
            }
            boolean inFrame = Math.abs(ndc[0]) <= 1 && Math.abs(ndc[1]) <= 1;
            if (!inFrame) {
                String side = Math.abs(ndc[0]) > Math.abs(ndc[1]) ? (ndc[0] < 0 ? "left" : "right") : (ndc[1] > 0 ? "above" : "below");
                sb.append(String.format(Locale.ROOT, "off-screen (%s), %.0f blocks", side, distance));
                continue;
            }
            double x = (ndc[0] + 1) / 2 * 100;
            double y = (1 - ndc[1]) / 2 * 100;
            // Screen height the player occupies, as a hint for shot size.
            double[] top = ShotPlanner.project(pose.eye, pose.yaw, pose.pitch, s.feet.add(0, 1.8, 0), pose.fov, aspect);
            double[] bottom = ShotPlanner.project(pose.eye, pose.yaw, pose.pitch, s.feet, pose.fov, aspect);
            String size = "";
            if (top != null && bottom != null) {
                double heightPct = Math.abs(top[1] - bottom[1]) / 2 * 100;
                size = String.format(Locale.ROOT, ", %.0f%% of frame height (%s)", heightPct, shotSize(heightPct));
            }
            boolean blocked = probe.raycast(pose.eye, head) != null && probe.raycast(pose.eye, body) != null;
            sb.append(String.format(Locale.ROOT, "in frame at x %.0f%% y %.0f%% (%s)%s, %.0f blocks, %s",
                x, y, region(x, y), size, distance, blocked ? "HIDDEN behind blocks" : "visible"));
        }
        return sb.toString();
    }

    private static String shotSize(double heightPct) {
        if (heightPct > 120) {
            return "close-up";
        }
        if (heightPct > 70) {
            return "medium";
        }
        if (heightPct > 40) {
            return "full";
        }
        if (heightPct > 12) {
            return "wide";
        }
        return "extreme wide";
    }

    private static String region(double x, double y) {
        String h = x < 33.3 ? "left third" : x > 66.7 ? "right third" : "centre";
        String v = y < 33.3 ? "top" : y > 66.7 ? "bottom" : "middle";
        return v + ", " + h;
    }

    private record Subject(String name, Vec3 feet) {
    }

    /** Players near the camera at a tick; null when positions are unknown for that tick. */
    private static List<Subject> subjects(int tick, int now, Map<String, Trajectory> paths, Vec3 eye) {
        List<Subject> list = new ArrayList<>();
        if (Math.abs(tick - now) <= 2) {
            LocalPlayer self = Minecraft.getInstance().player;
            for (Player p : Minecraft.getInstance().level.players()) {
                if (p == self || p.isSpectator()) {
                    continue;
                }
                list.add(new Subject(p.getGameProfile().name(), new Vec3(p.getX(), p.getY(), p.getZ())));
            }
        } else if (paths != null && !paths.isEmpty()) {
            boolean any = false;
            for (Map.Entry<String, Trajectory> e : paths.entrySet()) {
                Trajectory t = e.getValue();
                if (t.isEmpty() || tick < t.firstTick() - 10 || tick > t.lastTick() + 10) {
                    continue;
                }
                any = true;
                list.add(new Subject(e.getKey(), t.positionAt(tick)));
            }
            if (!any) {
                return null;
            }
        } else {
            return null;
        }
        list.removeIf(s -> s.feet.distance(eye) > MAX_DISTANCE);
        list.sort(Comparator.comparingDouble(s -> s.feet.distance(eye)));
        return list.size() > MAX_PLAYERS ? list.subList(0, MAX_PLAYERS) : list;
    }

    private static Pose pose(FrameCapture.Request request, int tick) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        double eyeHeight = player == null ? 1.62 : player.getEyeHeight();
        double fov = defaultFov();

        if (request.applyKeyframes) {
            Recorder recorder = new Recorder();
            FB.editor().applyKeyframes(recorder, tick);
            if (recorder.fov != null) {
                fov = recorder.fov;
            }
            if (recorder.position != null) {
                return new Pose(new Vec3(recorder.position.x, recorder.position.y + eyeHeight, recorder.position.z),
                    recorder.yaw, recorder.pitch, fov);
            }
        }
        if (request.cameraPosition != null) {
            var p = request.cameraPosition;
            return new Pose(new Vec3(p.x, p.y + eyeHeight, p.z), request.yaw, request.pitch, fov);
        }
        if (player != null) {
            return new Pose(new Vec3(player.getX(), player.getY() + eyeHeight, player.getZ()), player.getYRot(), player.getXRot(), fov);
        }
        return new Pose(Vec3.ZERO, 0, 0, fov);
    }

    private static double defaultFov() {
        try {
            var visuals = FB.editor().replayVisuals;
            if (visuals.overrideFov && visuals.overrideFovAmount > 0) {
                return visuals.overrideFovAmount;
            }
        } catch (Throwable ignored) {
        }
        return Minecraft.getInstance().options.fov().get();
    }
}
