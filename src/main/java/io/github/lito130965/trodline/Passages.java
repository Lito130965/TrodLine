package io.github.lito130965.trodline;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Only doors opened for this walk are ours to close. */
final class Passages {
    private static final double REACH = 2.5;
    private final Map<BlockPos, BlockState> opened = new HashMap<>();
    private final MovementProfile profile;

    Passages(MovementProfile profile) {
        this.profile = profile;
    }

    static boolean panel(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock;
    }

    /** Whether a body of this sort may open it, and it is shut. */
    static boolean canOpen(BlockState state, MovementProfile body) {
        return body.doors() && (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()
                || state.getBlock() instanceof FenceGateBlock || state.is(BlockTags.WOODEN_TRAPDOORS))
                && !state.getValue(BlockStateProperties.OPEN);
    }

    /** The forecast sees only the doors on the route swung open. The world stays untouched. */
    static World forecast(World world, List<Planner.Step> steps) {
        Map<BlockPos, BlockState> changes = new HashMap<>();
        for (Planner.Step step : steps) {
            if (step.kind() == Planner.Kind.WALK && !world.standable(step.to())) {
                for (int dy = 0; dy <= 1; dy++) {
                    BlockPos pos = step.to().above(dy);
                    BlockState state = world.level().getBlockState(pos);
                    if (canOpen(state, world.profile())) {
                        changes.put(pos, state.setValue(BlockStateProperties.OPEN, true));
                    }
                }
            }
        }
        return changes.isEmpty() ? world : world.with(changes);
    }

    boolean enter(Body body, BlockPos cell) {
        if (!cell.closerToCenterThan(body.entity().position(), REACH)) {
            return true;
        }
        Level level = body.entity().level();
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos pos = cell.above(dy);
            BlockState state = level.getBlockState(pos);
            if (!canOpen(state, profile)) {
                continue;
            }
            if (state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                pos = pos.below();
            }
            if (!use(body, pos, true)) {
                return false;
            }
            opened.put(pos, level.getBlockState(pos));
        }
        return true;
    }

    void closeBehind(Body body, boolean done) {
        opened.entrySet().removeIf(entry -> {
            BlockPos pos = entry.getKey();
            if (body.entity().level().getBlockState(pos) != entry.getValue()) {
                return true;
            }
            AABB doorway = new AABB(pos).inflate(0, 1, 0);
            if (doorway.intersects(body.entity().getBoundingBox())) {
                return false;
            }
            if (!done && !crossed.contains(pos)) {
                return false;
            }
            return use(body, pos, false);
        });
        for (BlockPos pos : opened.keySet()) {
            if (new AABB(pos).inflate(0, 1, 0).intersects(body.entity().getBoundingBox())) {
                crossed.add(pos);
            }
        }
    }

    private final java.util.Set<BlockPos> crossed = new java.util.HashSet<>();

    private static boolean use(Body body, BlockPos pos, boolean open) {
        Level level = body.entity().level();
        BlockState state = level.getBlockState(pos);
        if (!pos.closerToCenterThan(body.entity().position(), REACH)) {
            return false;
        }
        // Aim at the panel, not at empty space in the middle of an open door.
        LivingEntity eyes = body.entity();
        for (AABB box : state.getShape(level, pos).toAabbs()) {
            Vec3 aim = box.move(pos).getCenter();
            var hit = level.clip(new ClipContext(eyes.getEyePosition(), aim, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, eyes));
            if (hit.getBlockPos().equals(pos) || state.getBlock() instanceof DoorBlock && hit.getBlockPos().equals(pos.above())) {
                body.press(hit);
                BlockState after = level.getBlockState(pos);
                return after.is(state.getBlock()) && after.getValue(BlockStateProperties.OPEN) == open;
            }
        }
        return false;
    }
}
