package io.github.lito130965.trodline.test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import io.github.lito130965.trodline.Navigator;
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

/** The road changes under way, by blocks taken from it and put on it, and the body goes on without standing about. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class ChangingRoadTests {
    /** No longer than this may the body stand in one place when the change was far enough ahead. */
    private static final int LONGEST_STAND = 6;
    /** Moved less than this in a tick, it stands. */
    private static final double STILL = 0.03;
    /** Leading a body may take this much of a tick on the average. */
    private static final double DEAREST_MS = 1;
    private static final int SETTLE = 12;
    private static final int LONGEST = 600;

    /** Posts one block wide over the void, two rows of them, each a jump from the next. */
    private static final int POSTS = 10;
    private static final int APART = 3;
    private static final int FIRST_ROW = 2;
    private static final int SECOND_ROW = 4;
    private static final int GROUND = Course.FLOOR + 1;

    private ChangingRoadTests() {
    }

    /** One walk watched from the order to its end. */
    private static final class Run {
        final GameTestHelper helper;
        final TestBody body;
        final String name;
        final BlockPos to;
        int waited;
        int tick;
        int stood;
        int longestStand;
        Vec3 was;

        Run(GameTestHelper helper, BlockPos from, BlockPos to) {
            this(helper, from, to, helper.testInfo.getTestName());
        }

        Run(GameTestHelper helper, BlockPos from, BlockPos to, String name) {
            this.helper = helper;
            this.name = name;
            body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(helper.absolutePos(from)));
            this.to = to;
        }

        /** The body has its way and is walking it. */
        boolean walks() {
            return body.way() != null && body.outcome == null;
        }

        void watch() {
            if (++waited == SETTLE) {
                body.walkTo(helper.absolutePos(to));
            }
            helper.assertTrue(body.getY() > helper.absolutePos(new BlockPos(0, Course.FLOOR, 0)).getY(), name + ": fell at " + helper.relativeVec(body.position()));
            helper.assertTrue(tick < LONGEST, name + ": still walks, at " + helper.relativeVec(body.position()));
            if (!walks()) {
                return;
            }
            tick++;
            Vec3 now = body.position();
            stood = was != null && Math.hypot(now.x - was.x, now.z - was.z) < STILL && body.onGround() ? stood + 1 : 0;
            // Setting off and coming to rest at the end are no stand on the way.
            if (tick > SETTLE) {
                longestStand = Math.max(longestStand, stood);
            }
            was = now;
        }

        boolean on(BlockPos cell) {
            return body.onGround() && World.bodyCell(new World(helper.getLevel()), body.getX(), body.getY(), body.getZ()).equals(cell);
        }

        void report() {
            TrodLine.LOGGER.info(String.format(Locale.ROOT, "[road] %s: stood %d, %d ticks, %.2f ms a tick, dearest %.1f ms: %s", name, longestStand, tick,
                    body.spent / 1e6 / body.led, body.slowest / 1e6, body.outcome == null ? "walks" : body.outcome.message()));
        }

        void arrived(BlockPos to) {
            report();
            helper.assertTrue(body.outcome.ok() && on(helper.absolutePos(to)), name + ": " + body.outcome.message());
            helper.assertTrue(body.getHealth() == body.getMaxHealth(), name + ": arrived hurt");
            helper.assertTrue(longestStand <= LONGEST_STAND, name + ": stood " + longestStand + " ticks");
            helper.assertTrue(body.spent / 1e6 / body.led <= DEAREST_MS, name + ": a tick costs " + body.spent / 1e6 / body.led + " ms");
        }
    }

    private static BlockPos post(int number, int row) {
        return new BlockPos(1 + number * APART, GROUND, row);
    }

    private static void posts(GameTestHelper helper) {
        for (int i = 0; i < POSTS; i++) {
            helper.setBlock(post(i, FIRST_ROW).below(), Blocks.STONE);
            helper.setBlock(post(i, SECOND_ROW).below(), Blocks.STONE);
        }
    }

    /** The footholds still before the body on the way it follows now. */
    private static List<BlockPos> ahead(TestBody body) {
        List<BlockPos> cells = new ArrayList<>();
        for (Navigator.Segment segment : body.way().segments()) {
            BlockPos to = BlockPos.containing(segment.to());
            if (to.getX() > body.getX() + 1) {
                cells.add(to);
            }
        }
        return cells;
    }

    private static void set(GameTestHelper helper, BlockPos absolute, Block block) {
        helper.getLevel().setBlockAndUpdate(absolute, block.defaultBlockState());
    }

    /** Takes away the foothold so many moves ahead, as often as told, each time the body has come to another one. */
    private static void takeAhead(GameTestHelper helper, int moves, int times) {
        posts(helper);
        Run run = new Run(helper, post(0, FIRST_ROW), post(POSTS - 1, FIRST_ROW));
        List<Integer> taken = new ArrayList<>();
        helper.onEachTick(() -> {
            run.watch();
            if (run.walks() && taken.size() < times && run.body.onGround()) {
                List<BlockPos> ahead = ahead(run.body);
                // Never two of one pair, so there is always a way on.
                if (ahead.size() > moves && !taken.contains(ahead.get(moves - 1).getX())) {
                    taken.add(ahead.get(moves - 1).getX());
                    set(helper, ahead.get(moves - 1).below(), Blocks.AIR);
                }
            }
            if (run.body.outcome != null) {
                run.arrived(post(POSTS - 1, FIRST_ROW));
                helper.assertTrue(taken.size() == times, "only " + taken.size() + " footholds were taken");
                String found = "found a new way " + times + (times == 1 ? " time" : " times");
                helper.assertTrue(run.body.outcome.message().contains(found), "every change is gone round: " + run.body.outcome.message());
                helper.succeed();
            }
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void aPostTakenSixMovesAheadIsGoneRoundOnTheRun(GameTestHelper helper) {
        takeAhead(helper, 6, 1);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void fivePostsTakenOneAfterAnotherAreGoneRoundOnTheRun(GameTestHelper helper) {
        takeAhead(helper, 3, 5);
    }

    /** Walls grow across a strip five wide, each with one gap, now at this side and now at that. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void wallsGrowingAheadAreRunRound(GameTestHelper helper) {
        final int before = 8;
        final int last = 29;
        final int[] walls = {10, 15, 20, 25};
        Course.floor(helper, 0, 30, Course.FLOOR);
        Run run = new Run(helper, new BlockPos(1, GROUND, 3), new BlockPos(last, GROUND, 3));
        int[] grown = {0};
        helper.onEachTick(() -> {
            run.watch();
            double x = helper.relativeVec(run.body.position()).x;
            if (grown[0] < walls.length && x > walls[grown[0]] - before) {
                int gap = grown[0] % 2 == 0 ? 1 : 5;
                for (int z = 1; z <= 5; z++) {
                    for (int up = 0; up < 3 && z != gap; up++) {
                        helper.setBlock(new BlockPos(walls[grown[0]], GROUND + up, z), Blocks.STONE);
                    }
                }
                grown[0]++;
            }
            if (run.body.outcome != null) {
                run.arrived(new BlockPos(last, GROUND, 3));
                helper.succeed();
            }
        });
    }

    /** A bridge one block wide loses a block far ahead, and another bridge joins it before the hole. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void aHoleFarAheadInABridgeIsWalkedRound(GameTestHelper helper) {
        for (int x = 0; x <= 30; x++) {
            helper.setBlock(new BlockPos(x, Course.FLOOR, 2), Blocks.STONE);
        }
        for (int x = 14; x <= 24; x++) {
            helper.setBlock(new BlockPos(x, Course.FLOOR, 4), Blocks.STONE);
        }
        helper.setBlock(new BlockPos(14, Course.FLOOR, 3), Blocks.STONE);
        helper.setBlock(new BlockPos(24, Course.FLOOR, 3), Blocks.STONE);
        Run run = new Run(helper, new BlockPos(1, GROUND, 2), new BlockPos(29, GROUND, 2));
        helper.onEachTick(() -> {
            run.watch();
            if (helper.relativeVec(run.body.position()).x > 5) {
                for (int x = 16; x <= 22; x++) {
                    helper.setBlock(new BlockPos(x, Course.FLOOR, 2), Blocks.AIR);
                }
            }
            if (run.body.outcome != null) {
                run.arrived(new BlockPos(29, GROUND, 2));
                helper.succeed();
            }
        });
    }

    /** The next post goes at every tick there is of the ground before it: the body never leaps after it. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void aPostTakenAtTheLastMomentIsNotJumpedFor(GameTestHelper helper) {
        final int stand = 3;
        BlockPos before = post(stand, FIRST_ROW);
        Run[] run = {null};
        int[] late = {0};
        int[] grounded = {0};
        helper.onEachTick(() -> {
            if (run[0] == null) {
                for (int i = 0; i < POSTS; i++) {
                    helper.setBlock(post(i, FIRST_ROW).below(), Blocks.STONE);
                }
                run[0] = new Run(helper, post(0, FIRST_ROW), post(POSTS - 1, FIRST_ROW), "a post taken " + late[0] + " ticks after the landing before it");
                grounded[0] = 0;
            }
            run[0].watch();
            if (run[0].walks() && run[0].on(helper.absolutePos(before)) && grounded[0]++ == late[0]) {
                helper.setBlock(post(stand + 1, FIRST_ROW).below(), Blocks.AIR);
            }
            if (run[0].body.outcome == null) {
                return;
            }
            run[0].report();
            if (grounded[0] <= late[0]) {
                // It had left that post before: every tick on it has been tried.
                helper.assertTrue(run[0].body.outcome.ok() && late[0] > 0, run[0].name + ": " + run[0].body.outcome.message());
                helper.succeed();
                return;
            }
            helper.assertTrue(!run[0].body.outcome.ok() && run[0].on(helper.absolutePos(before)),
                    run[0].name + ": " + run[0].body.outcome.message() + ", stands at " + helper.relativeVec(run[0].body.position()));
            run[0].body.discard();
            run[0] = null;
            late[0]++;
        });
    }

    /** The same on a run along a bridge: the ground goes a block, two and more before the feet. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = LONGEST)
    public static void aBridgeCutBeforeTheFeetIsNotRunOffFrom(GameTestHelper helper) {
        final int farthest = 5;
        final int cutAt = 12;
        final int width = 8;
        Run[] run = {null};
        int[] before = {1};
        helper.onEachTick(() -> {
            if (run[0] == null) {
                for (int x = 0; x <= 30; x++) {
                    helper.setBlock(new BlockPos(x, Course.FLOOR, 3), Blocks.STONE);
                }
                run[0] = new Run(helper, new BlockPos(1, GROUND, 3), new BlockPos(29, GROUND, 3), "a bridge cut " + before[0] + " before the feet");
            }
            run[0].watch();
            if (helper.relativeVec(run[0].body.position()).x > cutAt) {
                for (int gone = cutAt + before[0]; gone < cutAt + before[0] + width; gone++) {
                    helper.setBlock(new BlockPos(gone, Course.FLOOR, 3), Blocks.AIR);
                }
            }
            if (run[0].body.outcome == null) {
                return;
            }
            run[0].report();
            helper.assertFalse(run[0].body.outcome.ok(), run[0].name + ": there is no way on");
            run[0].body.discard();
            run[0] = null;
            if (++before[0] > farthest) {
                helper.succeed();
            }
        });
    }
}
