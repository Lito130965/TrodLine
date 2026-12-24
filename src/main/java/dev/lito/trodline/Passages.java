package dev.aiassist.nav;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.aiassist.avatar.AvatarEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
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

    static boolean panel(BlockState state) {
        return state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock;
    }

    static boolean canOpen(BlockState state) {
        return (state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()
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
                    if (canOpen(state)) {
                        changes.put(pos, state.setValue(BlockStateProperties.OPEN, true));
                    }
                }
            }
        }
        return changes.isEmpty() ? world : new World(world.level(), changes);
    }

    boolean enter(AvatarEntity avatar, BlockPos cell) {
        if (!cell.closerToCenterThan(avatar.position(), REACH)) {
            return true;
        }
        Level level = avatar.level();
        for (int dy = 0; dy <= 1; dy++) {
            BlockPos pos = cell.above(dy);
            BlockState state = level.getBlockState(pos);
            if (!canOpen(state)) {
                continue;
            }
            if (state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                pos = pos.below();
            }
            if (!use(avatar, pos, true)) {
                return false;
            }
            opened.put(pos, level.getBlockState(pos));
        }
        return true;
    }

    void closeBehind(AvatarEntity avatar, boolean done) {
        opened.entrySet().removeIf(entry -> {
            BlockPos pos = entry.getKey();
            if (avatar.level().getBlockState(pos) != entry.getValue()) {
                return true;
            }
            AABB doorway = new AABB(pos).inflate(0, 1, 0);
            if (doorway.intersects(avatar.getBoundingBox())) {
                return false;
            }
            if (!done && !crossed.contains(pos)) {
                return false;
            }
            return use(avatar, pos, false);
        });
        for (BlockPos pos : opened.keySet()) {
            if (new AABB(pos).inflate(0, 1, 0).intersects(avatar.getBoundingBox())) {
                crossed.add(pos);
            }
        }
    }

    private final java.util.Set<BlockPos> crossed = new java.util.HashSet<>();

    private static boolean use(AvatarEntity avatar, BlockPos pos, boolean open) {
        Level level = avatar.level();
        BlockState state = level.getBlockState(pos);
        if (!pos.closerToCenterThan(avatar.position(), REACH)) {
            return false;
        }
        // Aim at the panel, not at empty space in the middle of an open door.
        var player = avatar.hands();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        for (AABB box : state.getShape(level, pos).toAabbs()) {
            Vec3 aim = box.move(pos).getCenter();
            var hit = level.clip(new ClipContext(player.getEyePosition(), aim, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (hit.getBlockPos().equals(pos) || state.getBlock() instanceof DoorBlock && hit.getBlockPos().equals(pos.above())) {
                player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
                BlockState after = level.getBlockState(pos);
                return after.is(state.getBlock()) && after.getValue(BlockStateProperties.OPEN) == open;
            }
        }
        return false;
    }
}
