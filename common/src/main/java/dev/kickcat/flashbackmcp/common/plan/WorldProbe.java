package dev.kickcat.flashbackmcp.common.plan;

/** What the shot planner needs to know about the world. Implemented by the mod on the client level. */
public interface WorldProbe {

    /** True if a camera at this point would be inside a solid block. */
    boolean isSolidAt(Vec3 point);

    /**
     * Ray from {@code from} to {@code to} against blocks. Returns the first hit point, or null
     * when the segment is clear.
     */
    Vec3 raycast(Vec3 from, Vec3 to);

    /** True if this position has recorded/loaded terrain (false = void that would look empty on camera). */
    boolean hasTerrain(Vec3 point);

    /** A probe for open space with no blocks at all (tests, or when no level is available). */
    WorldProbe EMPTY = new WorldProbe() {
        @Override
        public boolean isSolidAt(Vec3 point) {
            return false;
        }

        @Override
        public Vec3 raycast(Vec3 from, Vec3 to) {
            return null;
        }

        @Override
        public boolean hasTerrain(Vec3 point) {
            return true;
        }
    };
}
