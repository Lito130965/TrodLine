package io.github.lito130965.trodline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Blocks and their collision shapes, each asked of the level once. Lives as long as one search or one forecast. */
final class Remembered {
    /** A cell's block and its shape where it stands, null when a body passes through; a whole cube also as a box, which needs no shape work. */
    record Cell(BlockState state, VoxelShape shape, AABB cube) {
    }

    /** As the game does: it looks at the cells touching the box from outside too, but only for blocks that reach out of their cell. */
    private static final double TOUCH = 1.0E-7;
    private static final int FACE = 1;
    private static final int EDGE = 2;

    /** The cells about a body, by their two far corners. A body stays among the same ones for several ticks, and every jump tried there passes them. */
    private record Around(long min, long max) {
    }

    private final Level level;
    private final Map<Around, List<Cell>> solid = new HashMap<>();
    private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<Boolean> standable = new Long2ObjectOpenHashMap<>();
    private final Map<Spot, Optional<Vec3>> holds = new HashMap<>();
    private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

    Remembered(Level level) {
        this.level = level;
    }

    Cell cell(BlockPos pos) {
        Cell cell = cells.get(pos.asLong());
        if (cell == null) {
            BlockState state = level.getBlockState(pos);
            VoxelShape shape = state.getCollisionShape(level, pos);
            cell = new Cell(state, shape.isEmpty() ? null : shape.move(pos.getX(), pos.getY(), pos.getZ()), shape == Shapes.block() ? new AABB(pos) : null);
            cells.put(pos.asLong(), cell);
        }
        return cell;
    }

    boolean standable(BlockPos feet, Predicate<BlockPos> judge) {
        Boolean known = standable.get(feet.asLong());
        if (known == null) {
            known = judge.test(feet);
            standable.put(feet.asLong(), known);
        }
        return known;
    }

    /** Where a body is that holds on in a spot, null for nowhere. */
    Vec3 hold(Spot spot, Function<Spot, Vec3> judge) {
        return holds.computeIfAbsent(spot, s -> Optional.ofNullable(judge.apply(s))).orElse(null);
    }

    /** What {@link Level#getBlockCollisions} gives for no entity in particular. */
    List<VoxelShape> colliders(AABB box) {
        Around around = new Around(
                BlockPos.asLong(Mth.floor(box.minX - TOUCH) - 1, Mth.floor(box.minY - TOUCH) - 1, Mth.floor(box.minZ - TOUCH) - 1),
                BlockPos.asLong(Mth.floor(box.maxX + TOUCH) + 1, Mth.floor(box.maxY + TOUCH) + 1, Mth.floor(box.maxZ + TOUCH) + 1));
        List<VoxelShape> shapes = new ArrayList<>();
        VoxelShape body = null;
        for (Cell cell : solid.computeIfAbsent(around, this::solid)) {
            if (cell.cube != null) {
                if (box.intersects(cell.cube)) {
                    shapes.add(cell.shape);
                }
                continue;
            }
            if (body == null) {
                body = Shapes.create(box);
            }
            if (Shapes.joinIsNotEmpty(cell.shape, body, BooleanOp.AND)) {
                shapes.add(cell.shape);
            }
        }
        return shapes;
    }

    /** The cells of a range that may stop a body in its middle, in the order the game takes them. */
    private List<Cell> solid(Around around) {
        int minX = BlockPos.getX(around.min);
        int maxX = BlockPos.getX(around.max);
        int minY = BlockPos.getY(around.min);
        int maxY = BlockPos.getY(around.max);
        int minZ = BlockPos.getZ(around.min);
        int maxZ = BlockPos.getZ(around.max);
        List<Cell> found = new ArrayList<>();
        for (int z = minZ; z <= maxZ; z++) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    int outside = (x == minX || x == maxX ? 1 : 0) + (y == minY || y == maxY ? 1 : 0) + (z == minZ || z == maxZ ? 1 : 0);
                    if (outside > EDGE) {
                        continue;
                    }
                    Cell cell = present(at.set(x, y, z));
                    if (cell != null && cell.shape != null && (outside != FACE || cell.state.hasLargeCollisionShape())
                            && (outside != EDGE || cell.state.is(Blocks.MOVING_PISTON))) {
                        found.add(cell);
                    }
                }
            }
        }
        return found;
    }

    /** Null where the chunk is not there: a look must not load it. */
    private Cell present(BlockPos pos) {
        Cell cell = cells.get(pos.asLong());
        if (cell != null) {
            return cell;
        }
        boolean there = level.getChunkForCollisions(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ())) != null;
        return there ? cell(pos) : null;
    }
}
