package io.github.lito130965.trodline.test;

import java.util.function.Consumer;

import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** What the walking tests share: the ground they lay, and a body sent over it. */
final class Course {
    static final String TEMPLATE = "course_32";
    /** The ground's height in the template, with air under it so that a missed jump falls. */
    static final int FLOOR = 4;
    static final float EAST = -90F;
    private static final int SETTLE = 10;

    private Course() {
    }

    /** A strip of ground five wide from x0 to x1 (inclusive). */
    static void floor(GameTestHelper helper, int x0, int x1, int y) {
        for (int x = x0; x <= x1; x++) {
            for (int z = 1; z <= 5; z++) {
                helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
    }

    static TestBody at(GameTestHelper helper, double x, double y, double z) {
        Vec3 corner = Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO));
        return new TestBody(helper.getLevel(), corner.add(x, y, z));
    }

    /** Puts a body on the cell and sends it to the other; succeeds when it stands there unharmed with the keys let go. */
    static TestBody cross(GameTestHelper helper, BlockPos from, BlockPos to) {
        World world = new World(helper.getLevel());
        BlockPos start = helper.absolutePos(from);
        TestBody body = new TestBody(helper.getLevel(), new Vec3(start.getX() + 0.5, world.floor(start), start.getZ() + 0.5));
        arrives(helper, body, to, done -> { });
        return body;
    }

    static void arrives(GameTestHelper helper, TestBody body, BlockPos to, Consumer<Navigator.Outcome> then) {
        helper.runAfterDelay(SETTLE, () -> body.walkTo(helper.absolutePos(to)));
        helper.succeedWhen(() -> {
            helper.assertTrue(body.outcome != null, "still walking, at " + helper.relativeVec(body.position()));
            helper.assertTrue(body.outcome.ok(), body.outcome.message());
            helper.assertTrue(body.blockPosition().equals(helper.absolutePos(to)), "ended at " + helper.relativeVec(body.position()));
            helper.assertTrue(body.getHealth() == body.getMaxHealth(), "arrived hurt");
            helper.assertTrue(body.keys() == null, "the keys are still held");
            then.accept(body.outcome);
            TrodLine.LOGGER.info("[test] {}: {}", helper.testInfo.getTestName(), body.outcome.message());
            body.discard();
        });
    }

    /** Asked for at once, without slices: why there is no way, or null when there is one. */
    static String refusal(GameTestHelper helper, BlockPos from, BlockPos to) {
        Navigator.Start start = Navigator.start(new World(helper.getLevel()), helper.absolutePos(from), helper.absolutePos(to));
        return start.navigator() != null ? null : start.refused().message();
    }
}
