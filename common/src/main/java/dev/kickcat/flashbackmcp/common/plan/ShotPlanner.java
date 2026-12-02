package dev.kickcat.flashbackmcp.common.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turns a shot intent ("orbit player A from tick 4200 to 4500") into a short list of camera
 * keyframes that keep the target in frame and out of walls. Pure Java so it can be unit-tested
 * without Minecraft; the world is reached through {@link WorldProbe}.
 */
public final class ShotPlanner {

    public enum ShotType {
        ORBIT, FOLLOW, FRONT, SIDE, FLYBY, STATIC, CRANE, TOP_DOWN;

        public static ShotType parse(String name) {
            return valueOf(name.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_'));
        }
    }

    /** What to shoot. Unset numbers fall back to per-type defaults. */
    public static final class ShotRequest {
        public ShotType type = ShotType.ORBIT;
        public int startTick;
        public int endTick;
        /** Horizontal distance from the target, blocks. */
        public Double distance;
        /** Camera height above the target's eyes, blocks. */
        public Double height;
        /** Where the camera sits around the target, degrees: 0 behind, 90 right, 180 front, 270 left. */
        public Double angle;
        /** ORBIT only: how far to circle, degrees (negative = other direction). */
        public Double orbitDegrees;
        /** STATIC only: fixed camera position (otherwise derived from angle/distance). */
        public Vec3 fixedPosition;
        /** Ticks between generated keyframes before simplification. */
        public int keyInterval = 20;
        /** Smoothing window for the target path, ticks. */
        public int smoothing = 10;
        /** Height of the point the camera looks at, above the target's feet. */
        public double lookHeight = 1.6;
        /** Vertical field of view and aspect ratio used for the framing report. */
        public double fov = 70;
        public double aspect = 16.0 / 9.0;
    }

    public record CameraKey(int tick, Vec3 position, float yaw, float pitch) {
    }

    public record FramingReport(int samples, double inFramePercent, double centeredPercent, double occludedPercent) {
    }

    public record ShotPlan(List<CameraKey> keys, FramingReport framing, List<String> notes) {
    }

    private ShotPlanner() {
    }

    public static ShotPlan plan(ShotRequest request, Trajectory target, WorldProbe world) {
        if (request.endTick <= request.startTick) {
            throw new IllegalArgumentException("end tick must be after start tick");
        }
        if (target.isEmpty()) {
            throw new IllegalArgumentException("no positions recorded for the target in this range");
        }
        List<String> notes = new ArrayList<>();
        double distance = request.distance != null ? request.distance : defaultDistance(request.type);
        double height = request.height != null ? request.height : defaultHeight(request.type);
        double angle = request.angle != null ? request.angle : defaultAngle(request.type);
        double orbit = request.orbitDegrees != null ? request.orbitDegrees : 180.0;

        int start = request.startTick;
        int end = request.endTick;
        int duration = end - start;
        int interval = Math.max(2, Math.min(request.keyInterval, Math.max(2, duration / 2)));

        Vec3 heading0 = target.headingAt(start + Math.min(20, duration / 2.0), 20);
        Vec3 right0 = heading0.cross(new Vec3(0, 1, 0)).normalize(); // player's right-hand side
        Vec3 staticCamera = null;
        if (request.type == ShotType.STATIC) {
            staticCamera = request.fixedPosition != null ? request.fixedPosition
                : eye(target, (start + end) / 2.0, request).add(around(heading0, angle).scale(distance)).add(0, height, 0);
        }

        List<CameraKey> dense = new ArrayList<>();
        int fixes = 0;
        int unresolved = 0;
        Float previousYaw = null;

        for (int tick = start; ; tick = Math.min(end, tick + interval)) {
            double u = (tick - start) / (double) duration;
            Vec3 eye = eye(target, tick, request);
            Vec3 heading = target.headingAt(tick, 30);

            Vec3 desired = switch (request.type) {
                case ORBIT -> eye.add(around(heading0, angle + orbit * u).scale(distance)).add(0, height, 0);
                case FOLLOW -> eye.add(around(heading, angle).scale(distance)).add(0, height, 0);
                case FRONT -> eye.add(around(heading, angle).scale(distance)).add(0, height, 0);
                case SIDE -> eye.add(right0.scale(distance)).add(0, height, 0);
                case FLYBY -> {
                    Vec3 from = eye(target, start, request).add(heading0.scale(distance * 1.5)).add(right0.scale(distance * 0.6));
                    Vec3 to = eye(target, end, request).sub(heading0.scale(distance * 1.5)).add(right0.scale(distance * 0.6));
                    yield from.lerp(to, u).add(0, height, 0);
                }
                case STATIC -> staticCamera;
                case CRANE -> eye.add(around(heading0, angle).scale(distance * (1 + u))).add(0, 0.3 + height * 3 * u, 0);
                case TOP_DOWN -> eye.add(0, height, 0).add(heading0.scale(0.01));
            };

            Vec3 camera = desired;
            if (request.type != ShotType.STATIC) {
                Placement placement = place(eye, desired, world);
                camera = placement.position;
                if (placement.fixed) {
                    fixes++;
                }
                if (!placement.clear) {
                    unresolved++;
                }
            }

            float yaw;
            float pitch;
            if (request.type == ShotType.TOP_DOWN) {
                yaw = (float) heading0.yawDegrees();
                pitch = 90f;
            } else {
                Vec3 look = eye.sub(camera);
                yaw = (float) look.yawDegrees();
                pitch = (float) look.pitchDegrees();
            }
            if (previousYaw != null) {
                yaw = unwrap(previousYaw, yaw);
            }
            previousYaw = yaw;
            dense.add(new CameraKey(tick, camera, yaw, pitch));

            if (tick >= end) {
                break;
            }
        }

        if (fixes > 0) {
            notes.add(fixes + " keyframe(s) moved to avoid blocks between camera and target");
        }
        if (unresolved > 0) {
            notes.add(unresolved + " keyframe(s) still have blocks in the way; check them in the editor");
        }

        List<CameraKey> keys = request.type == ShotType.STATIC && request.fixedPosition != null
            ? dense : simplify(dense, 0.35, 3.0);
        for (CameraKey key : keys) {
            if (!world.hasTerrain(key.position())) {
                notes.add("camera at tick " + key.tick() + " is over unrecorded terrain (the area may look empty)");
                break;
            }
        }

        FramingReport framing = framing(keys, target, request, world);
        if (framing.inFramePercent() < 90) {
            notes.add(String.format(Locale.ROOT, "target is out of frame %.0f%% of the time", 100 - framing.inFramePercent()));
        }
        return new ShotPlan(keys, framing, notes);
    }

    // ------------------------------------------------------------------ placement

    private record Placement(Vec3 position, boolean fixed, boolean clear) {
    }

    /** Pull the camera in front of any wall between it and the target; try other angles if that gets too close. */
    static Placement place(Vec3 eye, Vec3 desired, WorldProbe world) {
        if (isClear(eye, desired, world)) {
            return new Placement(desired, false, true);
        }

        double desiredDistance = desired.distance(eye);
        Vec3 offset = desired.sub(eye);
        double[] turns = {20, -20, 40, -40, 65, -65, 90, -90};
        double[] lifts = {0, 1, 2, 4};
        for (double lift : lifts) {
            for (double turn : turns) {
                Vec3 candidate = eye.add(rotateY(offset, turn)).add(0, lift, 0);
                if (isClear(eye, candidate, world)) {
                    return new Placement(candidate, true, true);
                }
            }
            Vec3 lifted = desired.add(0, lift, 0);
            if (lift > 0 && isClear(eye, lifted, world)) {
                return new Placement(lifted, true, true);
            }
        }

        // Last resort: stop just short of the wall.
        Vec3 hit = world.raycast(eye, desired);
        if (hit != null) {
            Vec3 dir = desired.sub(eye).normalize();
            Vec3 pulled = hit.sub(dir.scale(0.5));
            if (pulled.distance(eye) >= Math.min(1.5, desiredDistance * 0.5) && !world.isSolidAt(pulled)) {
                return new Placement(pulled, true, true);
            }
        }
        return new Placement(desired, false, false);
    }

    private static boolean isClear(Vec3 eye, Vec3 camera, WorldProbe world) {
        return !world.isSolidAt(camera) && world.raycast(eye, camera) == null;
    }

    // ------------------------------------------------------------------ simplification

    /**
     * Drops keyframes that the neighbouring ones already describe (within the given position and
     * angle tolerance), so the user gets a few clean keyframes to drag instead of dozens.
     */
    public static List<CameraKey> simplify(List<CameraKey> keys, double positionTolerance, double angleTolerance) {
        if (keys.size() <= 2) {
            return new ArrayList<>(keys);
        }
        boolean[] keep = new boolean[keys.size()];
        keep[0] = true;
        keep[keys.size() - 1] = true;
        simplifyRange(keys, 0, keys.size() - 1, positionTolerance, angleTolerance, keep);
        List<CameraKey> result = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            if (keep[i]) {
                result.add(keys.get(i));
            }
        }
        return result;
    }

    private static void simplifyRange(List<CameraKey> keys, int from, int to, double posTol, double angTol, boolean[] keep) {
        if (to - from < 2) {
            return;
        }
        CameraKey a = keys.get(from);
        CameraKey b = keys.get(to);
        double worst = 0;
        int worstIndex = -1;
        for (int i = from + 1; i < to; i++) {
            CameraKey k = keys.get(i);
            double t = (k.tick() - a.tick()) / (double) (b.tick() - a.tick());
            double posError = a.position().lerp(b.position(), t).distance(k.position()) / posTol;
            double yawError = Math.abs(lerp(a.yaw(), b.yaw(), t) - k.yaw()) / angTol;
            double pitchError = Math.abs(lerp(a.pitch(), b.pitch(), t) - k.pitch()) / angTol;
            double error = Math.max(posError, Math.max(yawError, pitchError));
            if (error > worst) {
                worst = error;
                worstIndex = i;
            }
        }
        if (worst > 1.0) {
            keep[worstIndex] = true;
            simplifyRange(keys, from, worstIndex, posTol, angTol, keep);
            simplifyRange(keys, worstIndex, to, posTol, angTol, keep);
        }
    }

    // ------------------------------------------------------------------ framing

    /** Samples the (linearly interpolated) camera path every 5 ticks and checks where the target lands on screen. */
    public static FramingReport framing(List<CameraKey> keys, Trajectory target, ShotRequest request, WorldProbe world) {
        if (keys.isEmpty()) {
            return new FramingReport(0, 0, 0, 0);
        }
        int first = keys.get(0).tick();
        int last = keys.get(keys.size() - 1).tick();
        int samples = 0;
        int inFrame = 0;
        int centered = 0;
        int occluded = 0;
        for (int tick = first; tick <= last; tick += 5) {
            CameraKey camera = interpolate(keys, tick);
            Vec3 eye = eye(target, tick, request);
            double[] ndc = project(camera.position(), camera.yaw(), camera.pitch(), eye, request.fov, request.aspect);
            samples++;
            if (ndc != null && Math.abs(ndc[0]) <= 1 && Math.abs(ndc[1]) <= 1) {
                inFrame++;
                if (Math.abs(ndc[0]) <= 0.5 && Math.abs(ndc[1]) <= 0.5) {
                    centered++;
                }
            }
            if (world.raycast(eye, camera.position()) != null) {
                occluded++;
            }
        }
        return new FramingReport(samples, 100.0 * inFrame / samples, 100.0 * centered / samples, 100.0 * occluded / samples);
    }

    /**
     * Projects a world point to normalized screen coordinates (-1..1 on both axes, +x right, +y up).
     * Returns null when the point is behind the camera.
     */
    public static double[] project(Vec3 camera, double yaw, double pitch, Vec3 point, double fovDeg, double aspect) {
        Vec3 forward = Vec3.fromYawPitch(yaw, pitch);
        Vec3 worldUp = Math.abs(forward.y()) > 0.999 ? Vec3.fromYawPitch(yaw, 0) : new Vec3(0, 1, 0);
        Vec3 right = forward.cross(worldUp).normalize();
        Vec3 up = right.cross(forward).normalize();
        Vec3 d = point.sub(camera);
        double depth = d.dot(forward);
        if (depth <= 0.05) {
            return null;
        }
        double tanV = Math.tan(Math.toRadians(fovDeg) / 2);
        double tanH = tanV * aspect;
        return new double[]{d.dot(right) / depth / tanH, d.dot(up) / depth / tanV};
    }

    static CameraKey interpolate(List<CameraKey> keys, int tick) {
        CameraKey prev = keys.get(0);
        for (CameraKey key : keys) {
            if (key.tick() >= tick) {
                if (key.tick() == prev.tick()) {
                    return key;
                }
                double t = (tick - prev.tick()) / (double) (key.tick() - prev.tick());
                return new CameraKey(tick, prev.position().lerp(key.position(), t),
                    (float) lerp(prev.yaw(), key.yaw(), t), (float) lerp(prev.pitch(), key.pitch(), t));
            }
            prev = key;
        }
        return keys.get(keys.size() - 1);
    }

    // ------------------------------------------------------------------ helpers

    private static Vec3 eye(Trajectory target, double tick, ShotRequest request) {
        return target.smoothedPositionAt(tick, request.smoothing).add(0, request.lookHeight, 0);
    }

    /** Horizontal unit vector at {@code angle} degrees around the target, measured from directly behind it. */
    static Vec3 around(Vec3 heading, double angleDeg) {
        Vec3 behind = new Vec3(-heading.x(), 0, -heading.z()).normalize();
        if (behind.length() < 1e-6) {
            behind = new Vec3(0, 0, -1);
        }
        // Positive angles go towards the target's right-hand side.
        return rotateY(behind, angleDeg);
    }

    /** Rotates around +Y; with +Z as "forward", positive degrees turn towards -X (the right-hand side). */
    static Vec3 rotateY(Vec3 v, double degrees) {
        double r = Math.toRadians(degrees);
        double cos = Math.cos(r);
        double sin = Math.sin(r);
        return new Vec3(v.x() * cos + v.z() * sin, v.y(), -v.x() * sin + v.z() * cos);
    }

    static float unwrap(float previous, float current) {
        float value = current;
        while (value - previous > 180) {
            value -= 360;
        }
        while (value - previous < -180) {
            value += 360;
        }
        return value;
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    static double defaultDistance(ShotType type) {
        return switch (type) {
            case ORBIT -> 6;
            case FOLLOW -> 4;
            case FRONT -> 5;
            case SIDE -> 6;
            case FLYBY -> 6;
            case STATIC -> 10;
            case CRANE -> 4;
            case TOP_DOWN -> 0;
        };
    }

    static double defaultHeight(ShotType type) {
        return switch (type) {
            case ORBIT -> 1.5;
            case FOLLOW -> 1.2;
            case FRONT -> 0.5;
            case SIDE -> 0.5;
            case FLYBY -> 1.0;
            case STATIC -> 3;
            case CRANE -> 2;
            case TOP_DOWN -> 20;
        };
    }

    static double defaultAngle(ShotType type) {
        return switch (type) {
            case FOLLOW -> 15; // just over the right shoulder
            case FRONT -> 180;
            case SIDE -> 90;
            case STATIC -> 45;
            case CRANE -> 160;
            default -> 0;
        };
    }
}
