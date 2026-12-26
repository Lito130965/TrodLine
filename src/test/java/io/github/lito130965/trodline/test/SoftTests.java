package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.TrodLine;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Blocks that slow a body, hold it back from jumping or throw it up, a block wide with nothing beside them. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SoftTests {
    private static final BlockPos START = new BlockPos(3, Course.FLOOR + 1, 3);
    private static final BlockPos END = new BlockPos(15, Course.FLOOR + 1, 11);
    private static final int LAST_SOFT = 8;
    private static final int GAP = 8;
    private static final int GAP_WIDTH = 2;
    private static final int NO_GAP = -1;
    private static final int SETTLE = 10;
    /** Feet in soul sand are this much under the floor of whole blocks, and a body lower than that has fallen. */
    private static final double SUNK = 0.13;
    /** Empty, 28 by 28 and 18 high. */
    private static final String YARD = "yard_28";

    private SoftTests() {
    }

    /** Along the block, round a corner and on to stone, or back; the gap is on the first stretch. */
    private static void walks(GameTestHelper h, Block block, BlockPos from, BlockPos to, int gap) {
        for (int x = START.getX(); x <= END.getX(); x++) {
            boolean open = gap != NO_GAP && x >= gap && x < gap + GAP_WIDTH;
            h.setBlock(new BlockPos(x, Course.FLOOR, START.getZ()), open ? Blocks.AIR : block);
        }
        for (int z = START.getZ() + 1; z <= END.getZ(); z++) {
            h.setBlock(new BlockPos(END.getX(), Course.FLOOR, z), z > LAST_SOFT ? Blocks.STONE : block);
        }
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(from)));
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(to)));
        double[] low = {Double.MAX_VALUE};
        h.onEachTick(() -> low[0] = Math.min(low[0], h.relativeVec(body.position()).y));
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            h.assertTrue(body.blockPosition().atY(0).equals(h.absolutePos(to).atY(0)), "ended at " + h.relativeVec(body.position()));
            h.assertTrue(low[0] > Course.FLOOR + 1 - SUNK, "it was down at " + low[0]);
            h.assertTrue(body.outcome.message().contains("0 new ways") || !body.outcome.message().contains("new way"),
                    "the model and the game parted: " + body.outcome.message());
            body.discard();
        });
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void roundACornerOfSoulSand(GameTestHelper h) {
        walks(h, Blocks.SOUL_SAND, START, END, NO_GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void backRoundACornerOfSoulSand(GameTestHelper h) {
        walks(h, Blocks.SOUL_SAND, END, START, NO_GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void overAGapFromSoulSand(GameTestHelper h) {
        walks(h, Blocks.SOUL_SAND, START, END, GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void roundACornerOfHoney(GameTestHelper h) {
        walks(h, Blocks.HONEY_BLOCK, START, END, NO_GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void backRoundACornerOfHoney(GameTestHelper h) {
        walks(h, Blocks.HONEY_BLOCK, END, START, NO_GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void overAGapFromHoney(GameTestHelper h) {
        walks(h, Blocks.HONEY_BLOCK, START, END, GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void roundACornerOfSlime(GameTestHelper h) {
        walks(h, Blocks.SLIME_BLOCK, START, END, NO_GAP);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void backRoundACornerOfSlime(GameTestHelper h) {
        walks(h, Blocks.SLIME_BLOCK, END, START, NO_GAP);
    }

    /** Slime throws up whoever comes down on it, unless it sneaks. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void overAGapOntoSlime(GameTestHelper h) {
        walks(h, Blocks.SLIME_BLOCK, START, END, GAP);
    }
}
