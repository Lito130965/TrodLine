package io.github.lito130965.trodline;

import java.util.ArrayList;
import java.util.List;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** The blocks a body goes by on one piece of its way, as they were when the piece was foreseen: while they are the same, so is the piece. */
final class Passed {
    private final Long2ObjectMap<BlockState> blocks = new Long2ObjectLinkedOpenHashMap<>();
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
    private long lastMin = Long.MIN_VALUE;
    private long lastMax = Long.MIN_VALUE;
    private final List<Vec3> track = new ArrayList<>();
    private double room = Double.MAX_VALUE;

    /** The feet on every tick of the piece as foreseen. */
    List<Vec3> track() {
        return track;
    }

    /** The least height there is for the body on this piece. */
    double room() {
        return room;
    }

    /** Takes in the cells about the body: a ring round it as wide as anything that can stop or carry it reaches. */
    void by(Physics.State body, Level level) {
        track.add(new Vec3(body.x, body.y, body.z));
        room = Math.min(room, body.height);
        double half = body.body.halfWidth();
        int minX = Mth.floor(body.x - half) - 1;
        int minY = Mth.floor(body.y) - 1;
        int minZ = Mth.floor(body.z - half) - 1;
        int maxX = Mth.floor(body.x + half) + 1;
        int maxY = Mth.floor(body.y + body.height) + 1;
        int maxZ = Mth.floor(body.z + half) + 1;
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
