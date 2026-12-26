package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Stones over a pond, as they lie at a real place. A long jump aslant from the shore is short by its count, but come to on
 * the run it needs a stand-off: the body turned its back on the way and crept off for it, with a quicker way beside it.
 */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StandOffTests {
    private static final String YARD = "yard_28";
    private static final int SETTLE = 10;
    private static final int GROUND = Course.FLOOR;
    /** From the corner of the shore on: x, height over the ground, z. */
    private static final int[][] STONES = {{12, 0, 9}, {8, 0, 7}, {9, 0, 7}, {10, 0, 6}, {7, 1, 8}, {7, 1, 9}, {6, 0, 5}, {7, 0, 5}, {5, 0, 7},
        {6, 0, 4}, {4, 0, 3}, {5, 0, 3}, {6, 0, 3}};
    /** On the stone before the last, as a rail there. */
    private static final BlockPos RAIL = new BlockPos(6, GROUND + 1, 5);

    private static void lay(GameTestHelper h) {
        for (BlockPos p : BlockPos.betweenClosed(9, GROUND, 13, 14, GROUND, 18)) {
            h.setBlock(p.immutable(), Blocks.DIRT);
        }
        for (int[] at : STONES) {
            h.setBlock(new BlockPos(at[0], GROUND + at[1], at[2]), Blocks.STONE);
        }
        h.setBlock(RAIL, Blocks.OAK_FENCE);
        h.setBlock(new BlockPos(12, GROUND, 12), Blocks.DIRT);
        h.setBlock(new BlockPos(13, GROUND, 12), Blocks.DIRT);
    }

    /** On the shore: x, z, and the ticks it may take. With the stand-off each took twelve more at the least. */
    private static final int[][] STARTS = {{11, 16, 62}, {11, 18, 68}, {12, 17, 68}};

    @GameTest(template = YARD, timeoutTicks = 300)
    public static void doesNotTurnItsBackForAJump(GameTestHelper h) {
        lay(h);
        World world = new World(h.getLevel());
        BlockPos to = h.absolutePos(new BlockPos(6, GROUND + 1, 3));
        for (int[] start : STARTS) {
            Navigator.Start way = Navigator.start(world, h.absolutePos(new BlockPos(start[0], GROUND + 1, start[1])), to);
            h.assertTrue(way.navigator() != null, "no way from " + start[0] + ", " + start[1]);
            h.assertTrue(way.navigator().foreseenTicks() <= start[2], way.navigator().foreseenTicks() + " ticks from " + start[0] + ", " + start[1]
                    + ": " + way.navigator().segments());
        }
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(STARTS[0][0], GROUND + 1, STARTS[0][1]))));
        h.runAfterDelay(SETTLE, () -> body.walkTo(to));
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            TrodLine.LOGGER.info("[test] {}: {}", h.testInfo.getTestName(), body.outcome.message());
            body.discard();
        });
    }
}
