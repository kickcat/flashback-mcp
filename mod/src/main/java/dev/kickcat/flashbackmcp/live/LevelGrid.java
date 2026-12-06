package dev.kickcat.flashbackmcp.live;

import dev.kickcat.flashbackmcp.common.live.WalkGrid;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/** {@link WalkGrid} on a Minecraft level (client thread only). */
public final class LevelGrid implements WalkGrid {

    private final Level level;
    private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

    public LevelGrid(Level level) {
        this.level = level;
    }

    private BlockState state(int x, int y, int z) {
        return this.level.getBlockState(this.pos.set(x, y, z));
    }

    public boolean loaded(int x, int z) {
        return this.level.hasChunk(x >> 4, z >> 4);
    }

    @Override
    public double top(int x, int y, int z) {
        if (!loaded(x, z) || y < this.level.getMinY()) {
            return UNKNOWN;
        }
        if (y > this.level.getMaxY()) {
            return 0;
        }
        BlockState state = state(x, y, z);
        if (state.isAir()) {
            return 0;
        }
        if (state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.OPEN)) {
            return 0;
        }
        VoxelShape shape = state.getCollisionShape(this.level, this.pos);
        if (shape.isEmpty()) {
            return 0;
        }
        return shape.max(Direction.Axis.Y);
    }

    @Override
    public boolean danger(int x, int y, int z) {
        if (!loaded(x, z)) {
            return false;
        }
        BlockState state = state(x, y, z);
        if (state.isAir()) {
            return false;
        }
        if (state.getFluidState().is(FluidTags.LAVA)) {
            return true;
        }
        return state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.CACTUS)
            || state.is(Blocks.SWEET_BERRY_BUSH) || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.WITHER_ROSE)
            || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.COBWEB)
            || state.is(Blocks.POINTED_DRIPSTONE) || state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL)
            || state.is(Blocks.END_GATEWAY);
    }

    @Override
    public boolean water(int x, int y, int z) {
        return loaded(x, z) && state(x, y, z).getFluidState().is(FluidTags.WATER);
    }

    /** Registry id of the block, e.g. "minecraft:nether_portal". */
    public String blockId(int x, int y, int z) {
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state(x, y, z).getBlock()).toString();
    }

    public BlockState blockState(int x, int y, int z) {
        return state(x, y, z);
    }
}
