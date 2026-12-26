package io.github.lito130965.trodline.test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** A straight staircase one block wide over the void, walked up and down from every distance, side and direction. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class StairTests {
    private static final int STEPS = 6;
    private static final int PLATFORM = 7;
    private static final int[] RUNS = {1, 2, 3, 5};
    private static final double[] BESIDE = {0, -0.3, 0.3};
    /** Each staircase stands at a height of its own, far above the templates, for it is longer than they are wide; the last still fits under the top of the world. */
    private static final int LOWEST = 80;
    private static final int APART = 12;
    private static final int SETTLE = 12;
    private static final int LONGEST = 400;

    private enum Build {
        /** Stairs, each held by one upside down, between platforms as wide as they are. */
        STAIRS(0),
        /** The same with room to come from the side. */
        STAIRS_FROM_A_YARD(1),
        /** Stairs turned the wrong way have no low half ahead: they are climbed by jumps. */
        STAIRS_SIDEWAYS(0), STAIRS_BACKWARDS(0),
        /** Half a block at a time. */
        SLABS(0),
        /** Whole blocks: only by jumps. */
        BLOCKS(0);

        private final int sideways;

        Build(int sideways) {
            this.sideways = sideways;
        }
    }

    private record Walk(int run, double beside, boolean up) {
    }

    private final Build build;
    private final Direction way;
    private final int height;

    private StairTests(Build build, Direction way, int height) {
        this.build = build;
        this.way = way;
        this.height = height;
    }

    @GameTestGenerator
    public static Collection<TestFunction> staircases() {
        List<TestFunction> tests = new ArrayList<>();
        for (Build build : Build.values()) {
            for (Direction way : Direction.Plane.HORIZONTAL) {
                StairTests stairs = new StairTests(build, way, LOWEST + tests.size() * APART);
                tests.add(new TestFunction("defaultBatch", "stairtests." + (build + "_" + way).toLowerCase(Locale.ROOT),
                        TrodLine.MOD_ID + ":" + Course.TEMPLATE, Rotation.NONE, RUNS.length * BESIDE.length * 2 * LONGEST, 0, true, stairs::walk));
            }
        }
        return tests;
    }

    /** The cell so far along from the first step, by the height stood on there: 0 is the lower platform's, and below 1 lies it. */
    private BlockPos cell(GameTestHelper helper, int along, int up) {
        return helper.absolutePos(new BlockPos(16, height, 3)).relative(way, along).above(up);
    }

    private void put(ServerLevel level, BlockPos pos, BlockState state) {
        level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
        level.setBlockAndUpdate(pos, state);
    }

    private int top() {
        return build == Build.SLABS ? STEPS / 2 : STEPS;
    }

    private void lay(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        for (int i = 1; i <= PLATFORM; i++) {
            for (int side = -build.sideways; side <= build.sideways; side++) {
                put(level, cell(helper, -i, -1).relative(way.getClockWise(), side), Blocks.STONE.defaultBlockState());
                put(level, cell(helper, STEPS - 1 + i, top() - 1).relative(way.getClockWise(), side), Blocks.STONE.defaultBlockState());
            }
        }
        BlockState stair = Blocks.SPRUCE_STAIRS.defaultBlockState();
        for (int i = 0; i < STEPS; i++) {
            switch (build) {
                case STAIRS, STAIRS_FROM_A_YARD -> {
                    put(level, cell(helper, i, i), stair.setValue(StairBlock.FACING, way));
                    put(level, cell(helper, i, i - 1), stair.setValue(StairBlock.FACING, way.getOpposite()).setValue(StairBlock.HALF, Half.TOP));
                }
                case STAIRS_SIDEWAYS -> put(level, cell(helper, i, i), stair.setValue(StairBlock.FACING, way.getClockWise()));
                case STAIRS_BACKWARDS -> put(level, cell(helper, i, i), stair.setValue(StairBlock.FACING, way.getOpposite()));
                case SLABS -> put(level, cell(helper, i, i / 2), Blocks.SPRUCE_SLAB.defaultBlockState()
                        .setValue(SlabBlock.TYPE, i % 2 == 0 ? SlabType.BOTTOM : SlabType.DOUBLE));
                case BLOCKS -> put(level, cell(helper, i, i), Blocks.STONE.defaultBlockState());
            }
        }
    }

    private void walk(GameTestHelper helper) {
        lay(helper);
        List<Walk> walks = new ArrayList<>();
        for (boolean up : new boolean[]{true, false}) {
            for (int run : RUNS) {
                for (double beside : BESIDE) {
                    walks.add(new Walk(run, beside, up));
                }
            }
        }
        int[] index = {0};
        int[] tick = {0};
        TestBody[] body = {null};
        List<String> times = new ArrayList<>();
        helper.onEachTick(() -> {
            if (index[0] >= walks.size()) {
                TrodLine.LOGGER.info("[test] {}: {}", helper.testInfo.getTestName(), times);
                helper.succeed();
                return;
            }
            Walk walk = walks.get(index[0]);
            BlockPos low = cell(helper, -walk.run, 0);
            BlockPos high = cell(helper, STEPS - 1 + walk.run, top());
            BlockPos to = walk.up ? cell(helper, STEPS, top()) : cell(helper, -2, 0);
            if (body[0] == null) {
                Vec3 middle = Vec3.atBottomCenterOf(walk.up ? low : high).relative(way.getClockWise(), walk.beside);
                body[0] = new TestBody(helper.getLevel(), middle);
                tick[0] = 0;
            }
            if (++tick[0] == SETTLE) {
                body[0].walkTo(to);
            }
            helper.assertTrue(tick[0] < LONGEST, walk + " still walks");
            helper.assertTrue(body[0].getY() > low.getY() - 1, walk + " fell");
            if (body[0].outcome != null) {
                BlockPos stands = World.bodyCell(new World(helper.getLevel()), body[0].getX(), body[0].getY(), body[0].getZ());
                helper.assertTrue(body[0].outcome.ok() && stands.equals(to) && body[0].getHealth() == body[0].getMaxHealth(),
                        walk + ": " + body[0].outcome.message());
                helper.assertFalse(body[0].outcome.message().contains("new way"), walk + ": " + body[0].outcome.message());
                times.add((walk.up ? "up " : "down ") + walk.run + (walk.beside == 0 ? "" : walk.beside > 0 ? "+" : "-") + " " + (tick[0] - SETTLE));
                body[0].discard();
                body[0] = null;
                index[0]++;
            }
        });
    }
}
