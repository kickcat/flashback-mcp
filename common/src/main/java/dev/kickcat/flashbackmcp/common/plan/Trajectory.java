package dev.kickcat.flashbackmcp.common.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Positions of one entity over replay ticks, with interpolation and smoothing. */
public final class Trajectory {

    public record Sample(int tick, Vec3 position, float yaw) {
    }

    private final TreeMap<Integer, Sample> samples = new TreeMap<>();

    public void add(int tick, Vec3 position, float yaw) {
        this.samples.put(tick, new Sample(tick, position, yaw));
    }

    public boolean isEmpty() {
        return this.samples.isEmpty();
    }

    public int size() {
        return this.samples.size();
    }

    public List<Sample> samples() {
        return new ArrayList<>(this.samples.values());
    }

    public int firstTick() {
        return this.samples.firstKey();
    }

    public int lastTick() {
        return this.samples.lastKey();
    }

    /** Linearly interpolated position; clamps outside the sampled range. */
    public Vec3 positionAt(double tick) {
        if (this.samples.isEmpty()) {
            throw new IllegalStateException("empty trajectory");
        }
        Map.Entry<Integer, Sample> lower = this.samples.floorEntry((int) Math.floor(tick));
        Map.Entry<Integer, Sample> upper = this.samples.ceilingEntry((int) Math.ceil(tick));
        if (lower == null) {
            return upper.getValue().position();
        }
        if (upper == null || upper.getKey().equals(lower.getKey())) {
            return lower.getValue().position();
        }
        double t = (tick - lower.getKey()) / (double) (upper.getKey() - lower.getKey());
        return lower.getValue().position().lerp(upper.getValue().position(), t);
    }

    /** Yaw of the nearest sample at or before the tick. */
    public float yawAt(double tick) {
        Map.Entry<Integer, Sample> lower = this.samples.floorEntry((int) Math.floor(tick));
        if (lower == null) {
            lower = this.samples.firstEntry();
        }
        return lower.getValue().yaw();
    }

    /**
     * Position averaged over a window of +/- halfWindow ticks, so the camera does not copy every
     * small jitter of the player's movement.
     */
    public Vec3 smoothedPositionAt(double tick, int halfWindow) {
        if (halfWindow <= 0) {
            return positionAt(tick);
        }
        int steps = 8;
        Vec3 sum = Vec3.ZERO;
        for (int i = -steps; i <= steps; i++) {
            sum = sum.add(positionAt(tick + halfWindow * (i / (double) steps)));
        }
        return sum.scale(1.0 / (2 * steps + 1));
    }

    /** Horizontal movement direction around a tick (falls back to facing yaw when standing still). */
    public Vec3 headingAt(double tick, int span) {
        Vec3 delta = positionAt(tick + span).sub(positionAt(tick - span));
        Vec3 horizontal = new Vec3(delta.x(), 0, delta.z());
        if (horizontal.length() < 0.3) {
            return Vec3.fromYawPitch(yawAt(tick), 0);
        }
        return horizontal.normalize();
    }

    /** Average speed in blocks/second between two ticks. */
    public double speedBetween(int fromTick, int toTick) {
        if (toTick <= fromTick) {
            return 0;
        }
        double dist = 0;
        Vec3 last = positionAt(fromTick);
        for (int t = fromTick + 5; t <= toTick; t += 5) {
            Vec3 p = positionAt(t);
            dist += p.distance(last);
            last = p;
        }
        return dist / ((toTick - fromTick) / 20.0);
    }
}
