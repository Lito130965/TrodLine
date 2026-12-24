package dev.lito.trodline.test;

import static dev.lito.trodline.test.Course.TEMPLATE;
import static dev.lito.trodline.test.Course.cross;

import dev.lito.trodline.TrodLine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Steps set round a column with nothing between them: each is reached only past the column's corner. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CornerTests {
    /** Low, for the test's own ceiling is ten blocks up, and in the middle of its seven blocks of width. */
    private static final BlockPos COLUMN = new BlockPos(8, 1, 3);
    private static final int STEPS = 5;

    /** The place of a step, turning clockwise or the other way, one block higher each quarter. */
    private static BlockPos step(int i, boolean clockwise, int rise) {
        return COLUMN.relative(side(i, clockwise)).above(i * rise);
    }

    private static Direction side(int i, boolean clockwise) {
        return Direction.from2DDataValue(Math.floorMod(Direction.NORTH.get2DDataValue() + (clockwise ? i : -i), 4));
    }

    private static void column(GameTestHelper helper) {
        for (int y = 0; y <= STEPS + 2; y++) {
            helper.setBlock(COLUMN.above(y), Blocks.STONE);
        }
    }

    /** The steps of stairs, their high half to the column. */
    private static void stairs(GameTestHelper helper, boolean clockwise) {
        column(helper);
        for (int i = 0; i < STEPS; i++) {
            helper.setBlock(step(i, clockwise, 1), Blocks.WARPED_STAIRS.defaultBlockState().setValue(StairBlock.FACING, side(i, clockwise).getOpposite()));
        }
    }

    private static void blocks(GameTestHelper helper, Block block, int rise) {
        column(helper);
        for (int i = 0; i < STEPS; i++) {
            helper.setBlock(step(i, true, rise), block);
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 100)
    public static void goesRoundTheFirstCornerOfASpiralStair(GameTestHelper helper) {
        stairs(helper, true);
        cross(helper, step(0, true, 1).above(), step(1, true, 1).above());
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void climbsASpiralStair(GameTestHelper helper) {
        stairs(helper, true);
        cross(helper, step(0, true, 1).above(), step(STEPS - 1, true, 1).above());
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void climbsASpiralStairTurningTheOtherWay(GameTestHelper helper) {
        stairs(helper, false);
        cross(helper, step(0, false, 1).above(), step(STEPS - 1, false, 1).above());
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void comesDownASpiralStair(GameTestHelper helper) {
        stairs(helper, true);
        cross(helper, step(STEPS - 1, true, 1).above(), step(0, true, 1).above());
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void climbsASpiralOfWholeBlocks(GameTestHelper helper) {
        blocks(helper, Blocks.STONE, 1);
        cross(helper, step(0, true, 1).above(), step(STEPS - 1, true, 1).above());
    }

    /** All on one level: from side to side of the column. */
    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void goesRoundAColumnByLedgesOnOneLevel(GameTestHelper helper) {
        blocks(helper, Blocks.STONE, 0);
        cross(helper, step(0, true, 0).above(), step(2, true, 0).above());
    }

    /** With walls on both sides of the corner there is no room for a body, however it jumps. */
    @GameTest(template = TEMPLATE)
    public static void refusesACornerWalledOnBothSides(GameTestHelper helper) {
        stairs(helper, true);
        BlockPos from = step(0, true, 1).above();
        BlockPos to = step(1, true, 1).above();
        BlockPos outer = new BlockPos(to.getX(), 0, from.getZ());
        for (int y = COLUMN.getY(); y <= COLUMN.getY() + 5; y++) {
            helper.setBlock(outer.above(y), Blocks.STONE);
        }
        helper.assertTrue(Course.refusal(helper, from, to) != null, "went through a corner with no room");
        helper.succeed();
    }

    /** The far step is taken away once the body has run up: it must stay on the step it stands on. */
    @GameTest(template = TEMPLATE, timeoutTicks = 120)
    public static void doesNotLeapRoundACornerWhenTheStepIsGone(GameTestHelper helper) {
        stairs(helper, true);
        BlockPos to = step(1, true, 1);
        BlockPos from = step(0, true, 1);
        TestBody body = Course.at(helper, from.getX() + 0.5, from.getY() + 1, from.getZ() + 0.5);
        double floor = body.getY();
        helper.runAfterDelay(10, () -> body.walkTo(helper.absolutePos(to.above())));
        helper.onEachTick(() -> {
            if (body.keys() != null) {
                helper.setBlock(to, Blocks.AIR);
            }
            if (body.outcome != null) {
                helper.assertTrue(!body.outcome.ok() && body.getY() > floor - 0.6, "left the step: " + body.outcome.message());
                body.discard();
                helper.succeed();
            }
        });
    }
}
