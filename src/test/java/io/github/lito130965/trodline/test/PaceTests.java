package io.github.lito130965.trodline.test;

import java.util.function.Consumer;

import io.github.lito130965.trodline.MovementProfile;
import io.github.lito130965.trodline.MovementProfile.Pace;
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

/** A speed that depends on how high the body is now, on what it holds on to, and on what its owner says on the run. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PaceTests {
    private static final double RUN = 0.27;
    private static final MovementProfile TALL = MovementProfile.PLAYER.sized(0.8F, 4, 0.85F).running(RUN);
    private static final MovementProfile PACED = TALL.pacing(Pace.from(1, 0.3), Pace.from(2, 0.6), Pace.from(4, 1));
    private static final BlockPos START = new BlockPos(3, Course.FLOOR + 1, 3);
    private static final int SETTLE = 10;
    /** Empty, 28 by 28 and 18 high. */
    private static final String YARD = "yard_28";
    /** The model and the game may part by a tick at the joints. */
    private static final double MODEL_ERROR = 3;
    /** The way is foreseen to its end as if the body stood still where a new part was joined on, and it does not. */
    private static final double JOINED_ERROR = 12;
    private static final double EXACTLY = 0.003;

    private static void fill(GameTestHelper h, int x0, int x1, int y0, int y1, int z0, int z1) {
        for (BlockPos p : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            h.setBlock(p.immutable(), Blocks.STONE);
        }
    }

    private static void floor(GameTestHelper h, int x0, int x1, int z0, int z1) {
        fill(h, x0, x1, Course.FLOOR, Course.FLOOR, z0, z1);
    }

    private static TestBody goes(GameTestHelper h, MovementProfile profile, BlockPos to, Consumer<TestBody> watch, Runnable then) {
        return goes(h, profile, to, MODEL_ERROR, watch, then);
    }

    /** Walks there, shown to the watcher on every tick of the way, and has to come when it is foreseen to. */
    private static TestBody goes(GameTestHelper h, MovementProfile profile, BlockPos to, double error, Consumer<TestBody> watch, Runnable then) {
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(START)), profile);
        int[] taken = new int[1];
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(to)));
        h.onEachTick(() -> {
            if (body.way() != null && body.outcome == null) {
                taken[0]++;
                watch.accept(body);
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            h.assertTrue(Math.abs(taken[0] - body.way().foreseenTicks()) <= error, "took " + taken[0] + " ticks, foreseen " + body.way().foreseenTicks());
            then.run();
            TrodLine.LOGGER.info("[test] {}: {}", h.testInfo.getTestName(), body.outcome.message());
            body.discard();
        });
        return body;
    }

    /** The step of one tick between two places of the way, as far off the wanted one as it ever was. */
    private static final class Stride {
        private final GameTestHelper h;
        private final double from;
        private final double to;
        private final double wanted;
        private double off;
        private int seen;
        private double last = Double.NaN;

        Stride(GameTestHelper h, double from, double to, double wanted) {
            this.h = h;
            this.from = from;
            this.to = to;
            this.wanted = wanted;
        }

        void look(double at) {
            if (last > from && at < to) {
                seen++;
                off = Math.max(off, Math.abs(at - last - wanted));
            }
            last = at;
        }

        void check(String where) {
            h.assertTrue(seen > 3 && off < EXACTLY, where + ": off its pace by " + off + " in " + seen + " ticks");
        }
    }

    @GameTest(template = YARD, timeoutTicks = 400)
    public static void itsHeightTellsItsPace(GameTestHelper h) {
        floor(h, 2, 26, 3, 3);
        // One block of room, then three, then the open.
        fill(h, 5, 10, Course.FLOOR + 2, Course.FLOOR + 5, 3, 3);
        fill(h, 11, 16, Course.FLOOR + 4, Course.FLOOR + 5, 3, 3);
        Stride low = new Stride(h, 6.5, 10, RUN * 0.3);
        Stride middle = new Stride(h, 13, 16, RUN * 0.6);
        Stride high = new Stride(h, 20, 24, RUN);
        goes(h, PACED, START.east(22), body -> {
            double x = h.relativeVec(body.position()).x;
            low.look(x);
            middle.look(x);
            high.look(x);
        }, () -> {
            low.check("one block high");
            middle.check("three blocks high");
            high.check("upright");
        });
    }

    /** The body of the guide, to the letter: exactly one block high at its lowest, in a passage of exactly one block. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void theBodyOfTheGuideCrawls(GameTestHelper h) {
        floor(h, 2, 26, 3, 3);
        fill(h, 6, 12, Course.FLOOR + 2, Course.FLOOR + 5, 3, 3);
        MovementProfile guide = MovementProfile.PLAYER.sized(0.8F, 4F, 1F).running(0.3)
                .pacing(Pace.from(1, 0.3), Pace.from(2, 0.6), Pace.from(4, 1)).climbing(0.5);
        Stride low = new Stride(h, 7.5, 12, 0.09);
        Stride high = new Stride(h, 17, 23, 0.3);
        goes(h, guide, START.east(22), body -> {
            low.look(h.relativeVec(body.position()).x);
            high.look(h.relativeVec(body.position()).x);
        }, () -> {
            low.check("one block high");
            high.check("upright");
        });
    }

    @GameTest(template = YARD, timeoutTicks = 300)
    public static void climbsAtAPaceOfItsOwn(GameTestHelper h) {
        h.setBlock(START.below(), Blocks.STONE);
        fill(h, 4, 4, Course.FLOOR + 1, 14, 3, 3);
        h.setBlock(new BlockPos(4, 14, 3), Blocks.STONE);
        Stride up = new Stride(h, Course.FLOOR + 3, 12, RUN * 0.4);
        goes(h, PACED.clinging(true, false).climbing(0.4), new BlockPos(3, 13, 3), body -> up.look(h.relativeVec(body.position()).y), () -> up.check("on the wall"));
    }

    /** The low passage is the shorter way, and the longer one is quicker for a body that crawls slowly. */
    @GameTest(template = YARD)
    public static void slowCrawlerGoesRound(GameTestHelper h) {
        floor(h, 1, 16, 1, 9);
        fill(h, 6, 11, Course.FLOOR + 2, Course.FLOOR + 5, 1, 5);
        BlockPos to = START.east(11);
        h.assertTrue(stoops(h, TALL, to), "a quick crawler went round");
        h.assertFalse(stoops(h, TALL.pacing(Pace.from(1, 0.2), Pace.from(4, 1)), to), "a slow crawler crawled");
        h.succeed();
    }

    /** By the way it means to go: under the roof there is one block of room. */
    private static boolean stoops(GameTestHelper h, MovementProfile profile, BlockPos to) {
        Navigator way = Navigator.start(new World(h.getLevel(), profile), h.absolutePos(START), h.absolutePos(to)).navigator();
        h.assertTrue(way != null, "no way");
        for (Vec3 feet : way.course()) {
            Vec3 at = h.relativeVec(feet);
            if (at.x > 6 && at.x < 12 && at.z < 6) {
                return true;
            }
        }
        return false;
    }

    /** From a creep to a chase and back, without a stop. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void changesItsSpeedOnTheRun(GameTestHelper h) {
        floor(h, 2, 26, 3, 3);
        Stride creep = new Stride(h, 5, 9, 0.1);
        Stride chase = new Stride(h, 14, 18, 0.35);
        double[] slowest = {1};
        double[] last = {Double.NaN};
        TestBody walker = goes(h, MovementProfile.PLAYER.running(0.1), START.east(22), body -> {
            double x = h.relativeVec(body.position()).x;
            if (x > 10 && x < 19 && body.way().speed() != 0.35) {
                body.run(0.35);
            } else if (x >= 19 && body.way().speed() != 0.2) {
                body.run(0.2);
            }
            creep.look(x);
            chase.look(x);
            if (x > 5 && x < 23) {
                slowest[0] = Math.min(slowest[0], x - last[0]);
            }
            last[0] = x;
        }, () -> {
            creep.check("creeping");
            chase.check("chasing");
            h.assertTrue(slowest[0] > 0.09, "it stopped on the way: " + slowest[0]);
        });
        h.assertTrue(walker != null, "nobody");
    }

    /** Asked for at any moment, over gaps too: never taken on in the air, so it never falls short. */
    @GameTest(template = YARD, timeoutTicks = 600)
    public static void changesItsSpeedAmongJumps(GameTestHelper h) {
        for (int x = 2; x < 26; x += 5) {
            floor(h, x, x + 2, 3, 3);
        }
        int[] tick = new int[1];
        double[] low = {99};
        goes(h, MovementProfile.PLAYER, new BlockPos(24, Course.FLOOR + 1, 3), body -> {
            if (tick[0]++ % 7 == 0) {
                body.run(tick[0] % 2 == 0 ? 0.2 : 0.2806);
            }
            low[0] = Math.min(low[0], h.relativeVec(body.position()).y);
        }, () -> h.assertTrue(low[0] > Course.FLOOR + 0.99, "it fell to " + low[0]));
    }

    /** What the way was made for cannot be done at the new speed: it goes by the bridge, and does not try the leap. */
    @GameTest(template = YARD, timeoutTicks = 600)
    public static void slowedDownItGoesRoundAWideGap(GameTestHelper h) {
        floor(h, 2, 12, 3, 3);
        floor(h, 17, 26, 3, 3);
        fill(h, 8, 8, Course.FLOOR, Course.FLOOR, 3, 14);
        fill(h, 8, 20, Course.FLOOR, Course.FLOOR, 14, 14);
        fill(h, 20, 20, Course.FLOOR, Course.FLOOR, 3, 14);
        double[] low = {99};
        double[] far = {0};
        goes(h, MovementProfile.PLAYER, new BlockPos(24, Course.FLOOR + 1, 3), JOINED_ERROR, body -> {
            Vec3 at = h.relativeVec(body.position());
            if (at.x > 5 && body.way().speed() != 0.08) {
                body.run(0.08);
            }
            low[0] = Math.min(low[0], at.y);
            far[0] = Math.max(far[0], at.z);
        }, () -> {
            h.assertTrue(low[0] > Course.FLOOR + 0.99, "it fell to " + low[0]);
            h.assertTrue(far[0] > 13, "it did not go by the bridge: " + far[0]);
        });
    }

    /** The target moves all the time, so there is always a search on, and the speed is changed all the same. */
    @GameTest(template = YARD, timeoutTicks = 400)
    public static void changesItsSpeedInAChase(GameTestHelper h) {
        floor(h, 1, 26, 1, 8);
        TestBody body = new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(START)), MovementProfile.PLAYER.running(0.12));
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(START.east(8))));
        int[] tick = new int[1];
        int[] waited = {-1};
        h.onEachTick(() -> {
            if (body.way() == null || body.outcome != null) {
                return;
            }
            int t = tick[0]++;
            body.way().aim(body, h.absolutePos(START.offset(Math.min(22, 8 + t / 5), 0, t < 70 ? t / 5 % 4 : 0)));
            if (t == 20) {
                body.run(0.3);
            } else if (t > 20 && waited[0] < 0 && body.way().speed() == 0.3) {
                waited[0] = t - 20;
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            TrodLine.LOGGER.info("[test] {}: {}; the speed was taken on after {} ticks", h.testInfo.getTestName(), body.outcome.message(), waited[0]);
            h.assertTrue(waited[0] >= 0 && waited[0] <= 3, "the speed was taken on after " + waited[0]);
            body.discard();
        });
    }

    @GameTest(template = YARD)
    public static void refusesAPaceThatIsNone(GameTestHelper h) {
        for (Runnable wrong : new Runnable[]{() -> Pace.from(1, 0), () -> Pace.from(1, 1.1), () -> Pace.from(-1, 0.5), () -> Pace.from(1, Double.NaN),
                () -> TALL.climbing(0), () -> TALL.climbing(2)}) {
            try {
                wrong.run();
            } catch (IllegalArgumentException refused) {
                continue;
            }
            h.fail("a pace that is none was taken");
        }
        h.succeed();
    }
}
