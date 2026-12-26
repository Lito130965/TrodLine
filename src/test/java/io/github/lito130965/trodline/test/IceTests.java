package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Ice a block wide with nothing beside it, and what is said of a body that fell. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class IceTests {
    private static final BlockPos START = new BlockPos(3, Course.FLOOR + 1, 3);
    private static final int SETTLE = 10;
    /** Empty, 28 by 28 and 18 high. */
    private static final String YARD = "yard_28";

    private static void fill(GameTestHelper h, int x0, int x1, int z0, int z1, Block block) {
        for (BlockPos p : BlockPos.betweenClosed(x0, Course.FLOOR, z0, x1, Course.FLOOR, z1)) {
            h.setBlock(p.immutable(), block);
        }
    }

    /** Twelve blocks to gather speed, a right angle, and stone only five blocks after it. */
    private static void turnsOn(GameTestHelper h, Block ice) {
        fill(h, 3, 15, 3, 3, ice);
        fill(h, 15, 15, 3, 8, ice);
        fill(h, 15, 15, 9, 11, Blocks.STONE);
        BlockPos to = new BlockPos(15, Course.FLOOR + 1, 11);
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(START)));
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(to)));
        double[] low = {99};
        h.onEachTick(() -> low[0] = Math.min(low[0], h.relativeVec(body.position()).y));
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            h.assertTrue(low[0] > Course.FLOOR + 0.99, "it said it was there and was down at " + low[0]);
            h.assertTrue(body.blockPosition().equals(h.absolutePos(to)), "ended at " + h.relativeVec(body.position()));
            TrodLine.LOGGER.info("[test] {}: {}", h.testInfo.getTestName(), body.outcome.message());
            body.discard();
        });
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void turnsOnIce(GameTestHelper h) {
        turnsOn(h, Blocks.ICE);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void turnsOnPackedIce(GameTestHelper h) {
        turnsOn(h, Blocks.PACKED_ICE);
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void turnsOnBlueIce(GameTestHelper h) {
        turnsOn(h, Blocks.BLUE_ICE);
    }

    /** With its middle out over the edge a body still slides on the ice that holds it, and wades in the soul sand. */
    @GameTest(template = YARD)
    public static void theBlockThatHoldsItCounts(GameTestHelper h) {
        h.setBlock(START.below(), Blocks.ICE);
        h.setBlock(START.below().east(4), Blocks.SOUL_SAND);
        World world = new World(h.getLevel());
        Vec3 ice = h.absoluteVec(Vec3.atBottomCenterOf(START)).add(0.7, 0, 0);
        Vec3 sand = h.absoluteVec(Vec3.atBottomCenterOf(START.east(4))).add(0, 0, 0.7);
        h.assertTrue(world.friction(ice.x, ice.y, ice.z) == Blocks.ICE.getFriction(), "it does not slide at the edge of ice: " + world.friction(ice.x, ice.y, ice.z));
        h.assertTrue(world.speedFactor(sand.x, sand.y - 0.125, sand.z) == Blocks.SOUL_SAND.getSpeedFactor(), "it does not wade at the edge of soul sand");
        h.assertTrue(world.friction(ice.x + 0.2, ice.y, ice.z) != Blocks.ICE.getFriction(), "it slides on ice it is past");
        h.succeed();
    }

    /** Pushed off the last stretch, it goes on over the target in the air, and that is no arrival. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void aFallIsNoArrival(GameTestHelper h) {
        fill(h, 3, 14, 3, 3, Blocks.STONE);
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(START)));
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(START.east(10))));
        boolean[] pushed = new boolean[1];
        h.onEachTick(() -> {
            if (!pushed[0] && h.relativeVec(body.position()).x > 7) {
                pushed[0] = true;
                body.setPos(body.position().add(0, 0, 1.2));
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertFalse(body.outcome.ok(), "it fell and said: " + body.outcome.message());
            TrodLine.LOGGER.info("[test] {}: {}", h.testInfo.getTestName(), body.outcome.message());
            body.discard();
        });
    }
}
