package dev.kickcat.flashbackmcp.common.scan;

/**
 * One thing that happened in a replay, extracted from its packets.
 *
 * @param tick   replay tick (20 per second)
 * @param type   event type, e.g. "damage", "death", "explosion", "chat", "advancement"
 * @param actor  name or UUID of who caused it (may be null)
 * @param target name or UUID of who it happened to (may be null)
 * @param x      world position (NaN when unknown)
 * @param detail free text (chat message, sound id, damage type...)
 */
public record ReplayEvent(int tick, String type, String actor, String target, double x, double y, double z, String detail) {

    public static ReplayEvent of(int tick, String type, String actor, String target, String detail) {
        return new ReplayEvent(tick, type, actor, target, Double.NaN, Double.NaN, Double.NaN, detail);
    }

    public boolean hasPosition() {
        return !Double.isNaN(this.x);
    }
}
