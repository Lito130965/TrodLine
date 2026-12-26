package io.github.lito130965.trodline.test;

import java.util.Comparator;

import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.Navigator.Reason;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Every end of a walk names its reason, as docs/API.md promises to whoever uses the engine. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ReasonTests {
    /** Empty, 28 by 28 and 18 high. */
    private static final String YARD = "yard_28";
    private static final int FLOOR = Course.FLOOR + 1;
    /** Chunks each way: a square of 208 blocks. */
    private static final int PLAIN = 6;
    private static final BlockPos FROM = new BlockPos(3, FLOOR, 3);

    private static void fill(GameTestHelper h, BlockPos a, BlockPos b, Block block) {
        BlockPos.betweenClosed(a, b).forEach(p -> h.setBlock(p.immutable(), block));
    }

    private static void ground(GameTestHelper h, int x0, int x1) {
        fill(h, new BlockPos(x0, Course.FLOOR, 1), new BlockPos(x1, Course.FLOOR, 5), Blocks.STONE);
    }

    private static void refuses(GameTestHelper h, BlockPos to, boolean andBack, Reason reason) {
        World world = new World(h.getLevel());
        Navigator.Start start = andBack ? Navigator.workTrip(world, h.absolutePos(FROM), h.absolutePos(to), null, true)
                : Navigator.start(world, h.absolutePos(FROM), h.absolutePos(to));
        h.assertTrue(start.navigator() == null && start.refused().reason() == reason && !start.refused().ok(),
                "not " + reason + " but " + (start.navigator() != null ? "a way" : start.refused()));
        h.succeed();
    }

    @GameTest(template = YARD)
    public static void notAPlace(GameTestHelper h) {
        ground(h, 1, 12);
        refuses(h, new BlockPos(10, FLOOR + 5, 3), false, Reason.NOT_A_PLACE);
    }

    @GameTest(template = YARD)
    public static void notLoaded(GameTestHelper h) {
        ground(h, 1, 12);
        BlockPos far = new BlockPos(100_000, 0, 100_000);
        Navigator.Start start = Navigator.start(new World(h.getLevel()), h.absolutePos(FROM), h.absolutePos(far));
        h.assertTrue(start.refused() != null && start.refused().reason() == Reason.NOT_LOADED, "not refused: " + start.refused());
        h.assertFalse(h.getLevel().isLoaded(h.absolutePos(far)), "the question loaded the chunk");
        h.succeed();
    }

    @GameTest(template = YARD)
    public static void enclosed(GameTestHelper h) {
        ground(h, 1, 12);
        BlockPos room = new BlockPos(9, FLOOR, 3);
        fill(h, room.offset(-1, 0, -1), room.offset(1, 2, 1), Blocks.STONE);
        fill(h, room, room.above(), Blocks.AIR);
        refuses(h, room, false, Reason.ENCLOSED);
    }

    @GameTest(template = YARD)
    public static void noWay(GameTestHelper h) {
        ground(h, 1, 6);
        ground(h, 20, 24);
        refuses(h, new BlockPos(22, FLOOR, 3), false, Reason.NO_WAY);
    }

    @GameTest(template = YARD)
    public static void noReturn(GameTestHelper h) {
        ground(h, 1, 6);
        fill(h, new BlockPos(7, Course.FLOOR - 2, 1), new BlockPos(14, Course.FLOOR - 2, 5), Blocks.STONE);
        refuses(h, new BlockPos(11, FLOOR - 2, 3), true, Reason.NO_RETURN);
    }

    /** The floor goes from under everything but the block it is on. */
    @GameTest(template = YARD, timeoutTicks = 300)
    public static void cutOffMidway(GameTestHelper h) {
        ground(h, 1, 24);
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(FROM)));
        h.runAfterDelay(10, () -> body.walkTo(h.absolutePos(new BlockPos(22, FLOOR, 3))));
        h.runAfterDelay(25, () -> fill(h, new BlockPos(9, Course.FLOOR, 1), new BlockPos(19, Course.FLOOR, 5), Blocks.AIR));
        h.succeedWhen(() -> h.assertTrue(body.outcome != null && body.outcome.reason() == Reason.NO_WAY, "ended by " + body.outcome));
    }

    /** The plan goes through the gap in the wall, the body does not: open trapdoors stand across it. */
    @GameTest(template = YARD)
    public static void unsafe(GameTestHelper h) {
        ground(h, 1, 12);
        fill(h, new BlockPos(6, FLOOR, 1), new BlockPos(6, FLOOR + 3, 5), Blocks.STONE);
        var across = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.WEST).setValue(TrapDoorBlock.OPEN, true);
        h.setBlock(new BlockPos(6, FLOOR, 3), across);
        h.setBlock(new BlockPos(6, FLOOR + 1, 3), across);
        refuses(h, new BlockPos(10, FLOOR, 3), false, Reason.UNSAFE);
    }

    /** From the plain round the yard, which has more places than a search looks at, into the yard, which the game fences off. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void searchLimit(GameTestHelper h) {
        ground(h, 1, 24);
        BlockPos to = h.absolutePos(new BlockPos(12, FLOOR, 3));
        // Only loaded chunks are searched.
        ChunkPos.rangeClosed(new ChunkPos(to), PLAIN).forEach(c -> h.getLevel().getChunk(c.x, c.z));
        // Beside it may be the yard of another test, with a roof: the plain is the lowest there is.
        BlockPos from = BlockPos.betweenClosedStream(to.offset(-PLAIN * 16, 0, -PLAIN * 16), to.offset(PLAIN * 16, 0, PLAIN * 16))
                .map(p -> h.getLevel().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, p)).min(Comparator.comparingInt(BlockPos::getY)).orElseThrow();
        Navigator.Start start = Navigator.start(new World(h.getLevel()), from, to);
        h.assertTrue(start.refused() != null && start.refused().reason() == Reason.SEARCH_LIMIT, "from " + from.toShortString() + " ended by " + start.refused());
        h.succeed();
    }

    /** Something holds it in one place: no move of any way comes off. */
    @GameTest(template = YARD, timeoutTicks = 600)
    public static void stuck(GameTestHelper h) {
        ground(h, 1, 24);
        TestBody body = sent(h);
        Vec3[] held = {null};
        h.runAfterDelay(25, () -> held[0] = body.position());
        h.onEachTick(() -> {
            if (held[0] != null) {
                body.setPos(held[0]);
            }
        });
        ends(h, body, Reason.STUCK);
    }

    /** Whatever it does, the cart has it again. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void seat(GameTestHelper h) {
        ground(h, 1, 24);
        TestBody body = sent(h);
        Entity cart = cart(h);
        h.onEachTick(() -> {
            if (body.keys() != null && !body.isPassenger()) {
                cart.moveTo(body.position());
                body.startRiding(cart, true);
            }
        });
        ends(h, body, Reason.SEAT);
    }

    /** The cart goes, and there is no ground where it stood. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void noFooting(GameTestHelper h) {
        ground(h, 1, 24);
        TestBody body = sent(h);
        Entity cart = cart(h);
        h.runAfterDelay(25, () -> {
            cart.setNoGravity(true);
            body.setNoGravity(true);
            cart.moveTo(body.position().add(0, 6, 0));
            body.startRiding(cart, true);
        });
        h.runAfterDelay(27, cart::discard);
        ends(h, body, Reason.NO_FOOTING);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void outOfTheWorld(GameTestHelper h) {
        ground(h, 1, 24);
        TestBody body = sent(h);
        h.runAfterDelay(25, () -> body.moveTo(body.getX(), h.getLevel().getMinBuildHeight() - 1, body.getZ()));
        ends(h, body, Reason.OUT_OF_WORLD);
    }

    private static TestBody sent(GameTestHelper h) {
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(FROM)));
        h.runAfterDelay(10, () -> body.walkTo(h.absolutePos(new BlockPos(22, FLOOR, 3))));
        return body;
    }

    private static Entity cart(GameTestHelper h) {
        Entity cart = EntityType.MINECART.create(h.getLevel());
        cart.moveTo(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(24, FLOOR, 1))));
        h.getLevel().addFreshEntity(cart);
        return cart;
    }

    private static void ends(GameTestHelper h, TestBody body, Reason reason) {
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null && body.outcome.reason() == reason, "ended by " + body.outcome);
            h.assertTrue(body.keys() == null, "the keys are still held");
        });
    }

    /** The way ahead can be drawn: it leads to the target and gets shorter. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void showsTheWayAhead(GameTestHelper h) {
        ground(h, 1, 24);
        BlockPos to = new BlockPos(22, FLOOR, 3);
        TestBody body = sent(h);
        int[] first = {0};
        h.runAfterDelay(20, () -> {
            var course = body.way().course();
            first[0] = course.size();
            h.assertTrue(BlockPos.containing(course.getLast()).equals(h.absolutePos(to)), "the way shown ends at " + h.relativeVec(course.getLast()));
        });
        h.runAfterDelay(40, () -> {
            h.assertTrue(body.way().course().size() < first[0], "no shorter than " + first[0]);
            h.succeed();
        });
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void arrived(GameTestHelper h) {
        ground(h, 1, 12);
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(FROM)));
        h.runAfterDelay(10, () -> body.walkTo(h.absolutePos(new BlockPos(9, FLOOR, 3))));
        h.succeedWhen(() -> h.assertTrue(body.outcome != null && body.outcome.reason() == Reason.ARRIVED && body.outcome.ok(), "ended by " + body.outcome));
    }
}
