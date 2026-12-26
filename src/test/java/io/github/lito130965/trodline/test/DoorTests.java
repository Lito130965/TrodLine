package io.github.lito130965.trodline.test;

import static io.github.lito130965.trodline.test.Course.FLOOR;

import io.github.lito130965.trodline.MovementProfile;
import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** {@link MovementProfile#openingDoors}: what a body does with doors when it may not open them. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class DoorTests {
    private static final int WALK_TICKS = 400;

    private static void wall(GameTestHelper helper, int x) {
        for (int z = 0; z <= 6; z++) {
            for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
                helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
    }

    /** A shut thing in the only opening of a wall: a wall itself for a body that opens nothing, and left as it is. */
    private static void staysShut(GameTestHelper helper, BlockState low, BlockState high) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        BlockPos feet = new BlockPos(6, FLOOR + 1, 3);
        helper.setBlock(feet, low);
        helper.setBlock(feet.above(), high);
        var from = helper.absolutePos(new BlockPos(2, FLOOR + 1, 3));
        var to = helper.absolutePos(new BlockPos(10, FLOOR + 1, 3));
        var opens = MovementProfile.PLAYER;
        helper.assertTrue(Navigator.start(new World(helper.getLevel(), opens), from, to).navigator() != null, "no way with the flag on");
        var refused = Navigator.start(new World(helper.getLevel(), opens.openingDoors(false)), from, to).refused();
        helper.assertTrue(refused != null && refused.reason() == Navigator.Reason.NO_WAY, "with the flag off: " + refused);
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void leavesADoorShut(GameTestHelper helper) {
        var door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        staysShut(helper, door, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void leavesAGateShut(GameTestHelper helper) {
        staysShut(helper, Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.WEST), Blocks.AIR.defaultBlockState());
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void leavesATrapdoorShut(GameTestHelper helper) {
        staysShut(helper, Blocks.AIR.defaultBlockState(), Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.NORTH));
    }

    /** Past the shut door in the middle, through the open one at the side. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void takesTheOpenDoorWhenItOpensNone(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        var door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        for (int z : new int[]{3, 5}) {
            var state = door.setValue(DoorBlock.OPEN, z == 5);
            helper.setBlock(new BlockPos(6, FLOOR + 1, z), state);
            helper.setBlock(new BlockPos(6, FLOOR + 2, z), state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }
        var body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, FLOOR + 1, 3))),
                MovementProfile.PLAYER.openingDoors(false));
        Course.arrives(helper, body, new BlockPos(10, FLOOR + 1, 3), done -> {
            helper.assertFalse(helper.getBlockState(new BlockPos(6, FLOOR + 1, 3)).getValue(DoorBlock.OPEN), "opened the shut door");
            helper.assertTrue(helper.getBlockState(new BlockPos(6, FLOOR + 1, 5)).getValue(DoorBlock.OPEN), "shut the open door");
        });
    }
}
