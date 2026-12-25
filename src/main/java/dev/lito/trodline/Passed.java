package dev.lito.trodline;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/** The blocks a body goes by on one piece of its way, as they were when the piece was foreseen: while they are the same, so is the piece. */
final class Passed {
    private final Long2ObjectMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private long lastMin = Long.MIN_VALUE;
    private long lastMax = Long.MIN_VALUE;

    /** Takes in the cells about the body: a ring round it as wide as anything that can stop or carry it reaches. */
    void by(Physics.State body, Level level) {
        int minX = Mth.floor(body.x - Physics.HALF_WIDTH) - 1;
        int minY = Mth.floor(body.y) - 1;
        int minZ = Mth.floor(body.z - Physics.HALF_WIDTH) - 1;
        int maxX = Mth.floor(body.x + Physics.HALF_WIDTH) + 1;
        int maxY = Mth.floor(body.y + Physics.HEIGHT) + 1;
        int maxZ = Mth.floor(body.z + Physics.HALF_WIDTH) + 1;
        long min = BlockPos.asLong(minX, minY, minZ);
        long max = BlockPos.asLong(maxX, maxY, maxZ);
        if (min == lastMin && max == lastMax) {
            return;
        }
        lastMin = min;
        lastMax = max;
        for (int x = minX; x <= maxX; x++) {
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    if (!blocks.containsKey(BlockPos.asLong(x, y, z))) {
                        blocks.put(BlockPos.asLong(x, y, z), level.getBlockState(at.set(x, y, z)));
                    }
                }
            }
        }
    }

    /** Whether any of them is another now. Away from loaded chunks nothing is asked: the look must not load them. */
    boolean changed(Level level) {
        for (var entry : blocks.long2ObjectEntrySet()) {
            at.set(entry.getLongKey());
            if (level.isLoaded(at) && level.getBlockState(at) != entry.getValue()) {
                return true;
            }
        }
        return false;
    }

    /** The piece was gone over again and holds with the blocks as they are now. */
    void renew(Level level) {
        for (var entry : blocks.long2ObjectEntrySet()) {
            at.set(entry.getLongKey());
            if (level.isLoaded(at)) {
                entry.setValue(level.getBlockState(at));
            }
        }
    }
}
