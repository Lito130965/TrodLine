package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.TrodLine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The engine walks a body that is not the assistant's avatar, in a game where the assistant is not installed. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BodyTests {
    private static final String COURSE = "course_32";
    private static final int FLOOR = 4;
    private static final int WALK_TICKS = 400;
    private static final BlockPos END = new BlockPos(12, FLOOR + 1, 3);

    private static void floor(GameTestHelper helper, int gapFrom, int gapTo) {
        for (int x = 1; x <= 14; x++) {
            for (int z = 1; z <= 5; z++) {
                if (x < gapFrom || x > gapTo) {
                    helper.setBlock(new BlockPos(x, FLOOR, z), Blocks.STONE);
                }
            }
        }
    }

    /** A wall across the whole floor at x, three high, open at z = opening. */
    private static void wall(GameTestHelper helper, int x, int opening) {
        for (int z = 0; z <= 6; z++) {
            for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
                if (z != opening || y == FLOOR + 3) {
                    helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
                }
            }
        }
    }

    private static TestBody arrives(GameTestHelper helper, Runnable then) {
        Vec3 start = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(2, FLOOR + 1, 3)));
        TestBody body = new TestBody(helper.getLevel(), start);
        helper.runAfterDelay(10, () -> body.walkTo(helper.absolutePos(END)));
        helper.succeedWhen(() -> {
            helper.assertTrue(body.outcome != null, "still walking, at " + helper.relativeVec(body.position()));
            helper.assertTrue(body.outcome.ok(), body.outcome.message());
            helper.assertTrue(body.blockPosition().equals(helper.absolutePos(END)), "ended at " + helper.relativeVec(body.position()));
            helper.assertTrue(body.keys() == null, "the keys are still held");
            then.run();
            body.discard();
        });
        return body;
    }

    @GameTest(template = COURSE, timeoutTicks = WALK_TICKS)
    public static void anyBodyWalksRoundAWall(GameTestHelper helper) {
        floor(helper, 0, 0);
        wall(helper, 7, 5);
        arrives(helper, () -> { });
    }

    @GameTest(template = COURSE, timeoutTicks = WALK_TICKS)
    public static void anyBodyJumpsAGap(GameTestHelper helper) {
        floor(helper, 6, 7);
        arrives(helper, () -> { });
    }

    @GameTest(template = COURSE, timeoutTicks = WALK_TICKS)
    public static void anyBodyOpensADoorAndClosesIt(GameTestHelper helper) {
        floor(helper, 0, 0);
        wall(helper, 7, 3);
        BlockPos door = new BlockPos(7, FLOOR + 1, 3);
        var lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        helper.setBlock(door, lower);
        helper.setBlock(door.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        boolean[] opened = new boolean[1];
        helper.onEachTick(() -> opened[0] |= helper.getBlockState(door).getValue(DoorBlock.OPEN));
        arrives(helper, () -> {
            helper.assertTrue(opened[0], "it did not go through the door");
            helper.assertFalse(helper.getBlockState(door).getValue(DoorBlock.OPEN), "the door was left open");
        });
    }
}
