package io.github.lito130965.trodline.test;

import static io.github.lito130965.trodline.test.Course.TEMPLATE;
import static io.github.lito130965.trodline.test.Course.cross;

import io.github.lito130965.trodline.TrodLine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A roof with a ladder to it, as on the house of the survival run: 8 rescues came down from places like it. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class LadderTests {
    private static final int GROUND = 1;
    private static final int ROOF = 6;
    private static final BlockPos YARD = new BlockPos(3, GROUND + 1, 3);
    private static final BlockPos TOP = new BlockPos(11, ROOF + 1, 3);

    /** The ground from x = 1 to 8, the house from 9 on, its ladder outside from the given height up. */
    private static void house(GameTestHelper helper, int lowestRung) {
        Course.floor(helper, 1, 8, GROUND);
        for (int y = GROUND; y <= ROOF; y++) {
            Course.floor(helper, 9, 13, y);
        }
        for (int y = lowestRung; y <= ROOF; y++) {
            helper.setBlock(new BlockPos(8, y, 3), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST));
        }
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void climbsALadderToTheRoof(GameTestHelper helper) {
        house(helper, GROUND + 1);
        cross(helper, YARD, TOP);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void comesDownALadderFromTheRoof(GameTestHelper helper) {
        house(helper, GROUND + 1);
        cross(helper, TOP, YARD);
    }

    /** The lowest rung is broken off two blocks above the ground: it drops the rest. */
    @GameTest(template = TEMPLATE, timeoutTicks = 300)
    public static void dropsOffALadderThatEndsAboveTheGround(GameTestHelper helper) {
        house(helper, GROUND + 3);
        cross(helper, TOP, YARD);
    }

    @GameTest(template = TEMPLATE)
    public static void refusesALadderThatEndsTooHigh(GameTestHelper helper) {
        house(helper, ROOF);
        helper.assertTrue(Course.refusal(helper, TOP, YARD) != null, "jumped down four blocks");
        helper.succeed();
    }
}
