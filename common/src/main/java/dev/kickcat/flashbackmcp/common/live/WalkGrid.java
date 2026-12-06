package dev.kickcat.flashbackmcp.common.live;

/**
 * What the path finder needs to know about blocks. The mod implements it on the client level; tests
 * use a small in-memory world. Coordinates are block coordinates.
 */
public interface WalkGrid {

    /** Value of {@link #top} for blocks that are not loaded (never walk there). */
    double UNKNOWN = Double.NaN;

    /**
     * Height of the top of the block's collision shape inside its cell: 0 for passable blocks (air,
     * grass, flowers, open doors...), 0.5 for a bottom slab, 1 for a full block, above 1 for fences and
     * walls. {@link #UNKNOWN} when the block is not loaded.
     */
    double top(int x, int y, int z);

    /** Blocks that hurt or trap a player: lava, fire, cactus, magma, sweet berries, powder snow... */
    boolean danger(int x, int y, int z);

    /** True for water (walkable but slow). */
    boolean water(int x, int y, int z);
}
