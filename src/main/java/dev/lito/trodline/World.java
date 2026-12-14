package dev.aiassist.nav;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The blocks as the engine sees them: where a body can stand (ground under its feet, room for its 1.8 blocks over
 * it), what is solid, and what is dangerous to step into.
 */
public final class World implements Physics.Terrain {
    private final Level level;

    public World(Level level) {
        this.level = level;
    }

    public Level level() {
        return level;
    }

    @Override
    public boolean solid(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return !level.getBlockState(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** Room for a body part: no collision and no lava or fire to burn in. */
    public boolean open(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && !state.getFluidState().is(FluidTags.LAVA)
                && !state.isBurning(level, pos) && !(state.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock);
    }

    /** Whether a body can stand with its feet in this cell: solid ground under it, the cell and the one above open. */
    public boolean standable(BlockPos feet) {
        return solid(feet.getX(), feet.getY() - 1, feet.getZ()) && open(feet.getX(), feet.getY(), feet.getZ())
                && open(feet.getX(), feet.getY() + 1, feet.getZ())
                && !level.getBlockState(feet.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
    }

    public boolean water(BlockPos pos) {
        return level.getFluidState(pos).is(FluidTags.WATER);
    }

    public boolean loaded(BlockPos pos) {
        return level.isLoaded(pos);
    }
}
