package io.github.lito130965.trodline.test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import io.github.lito130965.trodline.Input;
import io.github.lito130965.trodline.Physics;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * The movement engine's physics against the game: a body runs a course under a player's keys while the model
 * works out the same run, tick by tick; they must agree to a hundredth of a block.
 */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class PhysicsTests {
    private static final String COURSE = "course_32";
    /** Facing east (+x), the course's length. */
    private static final float EAST = -90F;
    /** Height of the course's floor in the template, with air under it so a missed jump falls. */
    private static final int FLOOR = 4;
    private static final int LANE = 3;
    private static final int SETTLE = 10;
    private static final double AGREE = 0.01;
    private static final int MOST_LOGGED = 200;
    /** Water spreads a block in five ticks. */
    private static final int FLOWING = 60;

    /** A floor along the lane from x0 to x1 (inclusive), at the course's floor height plus dy. */
    private static void floor(GameTestHelper helper, int x0, int x1, int dy) {
        for (int x = x0; x <= x1; x++) {
            for (int z = LANE - 1; z <= LANE + 1; z++) {
                helper.setBlock(new BlockPos(x, FLOOR + dy, z), Blocks.STONE);
            }
        }
    }

    /**
     * Runs a body from the lane's start under the keys of each tick and the model alongside; fails when they
     * part by more than a hundredth of a block, and hands the last state to {@code then}.
     */
    private static void run(GameTestHelper helper, int ticks, IntFunction<Input> keys, java.util.function.BiConsumer<Physics.State, Vec3> then) {
        run(helper, SETTLE, ticks, (k, wet) -> keys.apply(k), then);
    }

    /** The keys of a tick, which may depend on whether the body is in water. */
    private interface Keys {
        Input at(int tick, boolean wet);
    }

    private static void run(GameTestHelper helper, int settle, int ticks, Keys keys, java.util.function.BiConsumer<Physics.State, Vec3> then) {
        ServerLevel level = helper.getLevel();
        Vec3 start = Vec3.atBottomCenterOf(helper.absolutePos(new BlockPos(1, FLOOR + 1, LANE)));
        TestBody body = new TestBody(level, start);
        World world = new World(level);
        List<String> log = new ArrayList<>();
        Physics.State[] model = new Physics.State[1];
        double[] worst = {0};
        int[] tick = {0};
        helper.onEachTick(() -> {
            int t = tick[0]++;
            if (t < settle) {
                return;
            }
            if (t == settle) {
                Vec3 v = body.getDeltaMovement();
                model[0] = new Physics.State(body.getX(), body.getY(), body.getZ(), body.onGround());
                model[0].vx = v.x;
                model[0].vy = v.y;
                model[0].vz = v.z;
            } else if (t - settle <= ticks) {
                double off = model[0].x - body.getX();
                double offY = model[0].y - body.getY();
                double offZ = model[0].z - body.getZ();
                double d = Math.sqrt(off * off + offY * offY + offZ * offZ);
                worst[0] = Math.max(worst[0], d);
                if (log.size() < MOST_LOGGED) {
                    log.add(String.format(java.util.Locale.ROOT, "%d game (%.3f,%.3f,%.3f)%s model (%.3f,%.3f,%.3f)", t - settle,
                            body.getX() - start.x, body.getY() - start.y, body.getZ() - start.z, body.isInWater() ? " wet" : "",
                            model[0].x - start.x, model[0].y - start.y, model[0].z - start.z));
                }
            }
            int k = t - settle;
            if (k >= ticks) {
                body.drive(null);
                return;
            }
            Input in = keys.at(k, body.isInWater());
            body.drive(in);
            Physics.advance(model[0], in, world);
        });
        helper.runAfterDelay(settle + ticks + 2, () -> {
            if (worst[0] > AGREE) {
                TrodLine.LOGGER.info("[nav] course log:\n{}", String.join("\n", log));
            }
            helper.assertTrue(worst[0] <= AGREE, String.format(java.util.Locale.ROOT, "the model parted from the game by %.4f blocks", worst[0]));
            then.accept(model[0], body.position().subtract(start));
            helper.succeed();
        });
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void ladderGripAndAscentMatchTheModel(GameTestHelper helper) {
        floor(helper, 0, 1, 0);
        for (int y = 0; y < 3; y++) {
            BlockPos rung = new BlockPos(4, FLOOR + y, LANE);
            helper.setBlock(rung.east(), Blocks.STONE);
            helper.setBlock(rung, Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST));
        }
        run(helper, 25, k -> Input.sprint(EAST).jumping(), (model, moved) ->
                helper.assertTrue(moved.y > 1.5, "caught and climbed the ladder: " + moved));
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void sneakingStopsAtTheEdge(GameTestHelper helper) {
        floor(helper, 0, 3, 0);
        run(helper, 85, k -> k < 75 ? Input.creep(EAST) : Input.still(EAST), (model, moved) ->
                helper.assertTrue(model.onGround && moved.x > 2.5 && moved.x < 2.8, "held at the edge: " + moved));
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void walkingMatchesTheModel(GameTestHelper helper) {
        floor(helper, 0, 31, 0);
        run(helper, 60, k -> Input.walk(EAST), (model, moved) ->
                helper.assertTrue(moved.x > 9 && moved.x < 14, "walked about 13 blocks in 3 s: " + moved));
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void sprintingMatchesTheModel(GameTestHelper helper) {
        floor(helper, 0, 31, 0);
        run(helper, 60, k -> Input.sprint(EAST), (model, moved) ->
                helper.assertTrue(moved.x > 14, "sprinted farther than walking: " + moved));
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void sprintJumpingMatchesTheModel(GameTestHelper helper) {
        floor(helper, 0, 31, 0);
        run(helper, 60, k -> k >= 10 ? Input.sprint(EAST).jumping() : Input.sprint(EAST), (model, moved) -> {
        });
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void jumpingUpABlockMatchesTheModel(GameTestHelper helper) {
        floor(helper, 0, 31, 0);
        floor(helper, 6, 31, 1);
        run(helper, 40, k -> k >= 3 ? Input.walk(EAST).jumping() : Input.walk(EAST), (model, moved) ->
                helper.assertTrue(moved.y > 0.99, "it stands a block higher: " + moved));
    }

    /** A gap of {@code gap} blocks after a run-up, jumped at the edge: the model and the game agree whether it lands. */
    private static void gap(GameTestHelper helper, int gap) {
        int edge = 12;
        floor(helper, 0, edge, 0);
        floor(helper, edge + gap + 1, 31, 0);
        run(helper, 45, k -> Input.sprint(EAST).jumping(), (model, moved) -> {
            boolean landed = moved.y > -0.5;
            TrodLine.LOGGER.info("[nav] gap {}: landed {} at {}", gap, landed, moved);
        });
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void gapOf1MatchesTheModel(GameTestHelper helper) {
        gap(helper, 1);
    }

    @GameTest(template = COURSE, timeoutTicks = 200)
    public static void gapOf3MatchesTheModel(GameTestHelper helper) {
        gap(helper, 3);
    }

    /** A basin of water one block deep under the lane from x0 to x1, walled at the sides, its bottom a block below the floor. */
    private static void basin(GameTestHelper helper, int x0, int x1) {
        floor(helper, 0, x0 - 1, 0);
        floor(helper, x1 + 1, 31, 0);
        for (int x = x0 - 1; x <= x1 + 1; x++) {
            for (int z = LANE - 2; z <= LANE + 2; z++) {
                helper.setBlock(new BlockPos(x, FLOOR - 1, z), Blocks.STONE);
                if (Math.abs(z - LANE) == 2) {
                    helper.setBlock(new BlockPos(x, FLOOR, z), Blocks.STONE);
                }
            }
        }
    }

    private static void water(GameTestHelper helper, int x0, int x1, int z0, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                helper.setBlock(new BlockPos(x, FLOOR, z), Blocks.WATER);
            }
        }
    }

    /** Forward all the way, with the jump key held while in the water, as the engine swims. */
    private static Input swim(int tick, boolean wet) {
        return wet ? Input.walk(EAST).jumping() : Input.walk(EAST);
    }

    private static void swims(GameTestHelper helper, int ticks, double farther) {
        run(helper, FLOWING, ticks, PhysicsTests::swim, (model, moved) ->
                helper.assertTrue(moved.x > farther && moved.y > -0.01, "swam across and climbed out: " + moved));
    }

    @GameTest(template = COURSE, timeoutTicks = 400)
    public static void swimmingAcrossStillWaterMatchesTheModel(GameTestHelper helper) {
        basin(helper, 4, 14);
        water(helper, 4, 14, LANE - 1, LANE + 1);
        swims(helper, 170, 14);
    }

    @GameTest(template = COURSE, timeoutTicks = 400)
    public static void swimmingWithTheCurrentMatchesTheModel(GameTestHelper helper) {
        basin(helper, 4, 10);
        water(helper, 4, 4, LANE - 1, LANE + 1);
        swims(helper, 110, 10);
    }

    @GameTest(template = COURSE, timeoutTicks = 500)
    public static void swimmingAgainstTheCurrentMatchesTheModel(GameTestHelper helper) {
        basin(helper, 4, 10);
        water(helper, 10, 10, LANE - 1, LANE + 1);
        swims(helper, 260, 10);
    }

    @GameTest(template = COURSE, timeoutTicks = 400)
    public static void swimmingAcrossACurrentMatchesTheModel(GameTestHelper helper) {
        basin(helper, 4, 6);
        water(helper, 4, 6, LANE - 1, LANE - 1);
        run(helper, FLOWING, 70, PhysicsTests::swim, (model, moved) ->
                helper.assertTrue(moved.x > 3 && moved.z > 0.1, "carried aside: " + moved));
    }

    /** Half the body over the bank, half over a stream that runs along it. */
    @GameTest(template = COURSE, timeoutTicks = 400)
    public static void walkingBesideAStreamMatchesTheModel(GameTestHelper helper) {
        basin(helper, 2, 12);
        for (int x = 2; x <= 12; x++) {
            helper.setBlock(new BlockPos(x, FLOOR, LANE), Blocks.STONE_SLAB);
            helper.setBlock(new BlockPos(x, FLOOR, LANE - 1), Blocks.STONE);
        }
        helper.setBlock(new BlockPos(2, FLOOR, LANE + 1), Blocks.WATER);
        run(helper, FLOWING, 90, (k, wet) -> k < 12 ? Input.walk(EAST + 25) : Input.walk(EAST), (model, moved) ->
                helper.assertTrue(moved.x > 5, "walked along: " + moved));
    }

    /** Two deep: it goes under first and floats up while it swims. */
    @GameTest(template = COURSE, timeoutTicks = 400)
    public static void comingUpFromDeepWaterMatchesTheModel(GameTestHelper helper) {
        basin(helper, 4, 10);
        for (int x = 4; x <= 10; x++) {
            for (int z = LANE - 1; z <= LANE + 1; z++) {
                helper.setBlock(new BlockPos(x, FLOOR - 1, z), Blocks.WATER);
                helper.setBlock(new BlockPos(x, FLOOR - 2, z), Blocks.STONE);
            }
        }
        water(helper, 4, 10, LANE - 1, LANE + 1);
        run(helper, FLOWING, 150, (k, wet) -> k < 30 ? Input.walk(EAST) : swim(k, wet), (model, moved) ->
                helper.assertTrue(moved.x > 10 && moved.y > -0.01, "came up and out: " + moved));
    }
}
