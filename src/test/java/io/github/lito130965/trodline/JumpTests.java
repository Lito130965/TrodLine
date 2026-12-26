package io.github.lito130965.trodline;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** What the search spares itself on jumps must change nothing in what it finds. Beside the engine's own classes, for it looks inside. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class JumpTests {
    private static final String TEMPLATE = "course_32";
    /** Straight along the template's length, a jump may end this far off. */
    private static final int FARTHEST = 6;
    private static final int WIDEST = 3;
    private static final int LOWEST = -2;
    private static final BlockPos START = new BlockPos(3, 6, 3);
    private static final Block[] GROUNDS = {Blocks.STONE, Blocks.ICE, Blocks.SOUL_SAND, Blocks.HONEY_BLOCK};
    /** So many of the jumps must hold, or the test has looked at nothing. */
    private static final int ENOUGH = 200;

    private JumpTests() {
    }

    @GameTest(template = TEMPLATE)
    public static void whatIsRuledOutUntriedIsNoJump(GameTestHelper helper) {
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(START);
        int held = 0;
        for (Block ground : GROUNDS) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    helper.setBlock(START.offset(x, -1, z), ground);
                }
            }
            for (int dx = 2; dx <= FARTHEST; dx++) {
                for (int dz = -WIDEST + 1; dz <= WIDEST; dz++) {
                    for (int dy = LOWEST; dy <= 1; dy++) {
                        BlockPos under = START.offset(dx, dy - 1, dz);
                        helper.setBlock(under, Blocks.STONE);
                        held += tryAll(helper, world, from, from.offset(dx, dy, dz));
                        helper.setBlock(under, Blocks.AIR);
                    }
                }
            }
        }
        helper.assertTrue(held > ENOUGH, "only " + held + " jumps held");
        helper.succeed();
    }

    /** Every run-up and both speeds, flown to the ground with nothing ruled out. */
    private static int tryAll(GameTestHelper helper, World world, BlockPos from, BlockPos goal) {
        double floor = world.floor(goal);
        int held = 0;
        Physics.State run = Physics.State.standing(from.getX() + 0.5, world.floor(from), from.getZ() + 0.5);
        for (int delay = 0; delay <= Jump.MAX_RUN && run.onGround; delay++) {
            for (boolean sprint : new boolean[] {true, false}) {
                boolean allowed = Jump.canReach(world, run, goal, floor, sprint, run.body.jump());
                Physics.State s = run.copy();
                Physics.step(s, Jump.launch(s, goal, sprint, s.body.jump()), world);
                for (int tick = 1; tick < Jump.MAX_FLIGHT && !s.onGround; tick++) {
                    allowed &= Jump.canReach(s, goal, floor);
                    Physics.step(s, Jump.steer(s, goal), world);
                }
                if (Jump.landed(s, goal, floor)) {
                    held++;
                    helper.assertTrue(allowed, "the jump to " + goal.subtract(from) + " after " + delay + " ticks was ruled out and holds");
                }
            }
            Physics.step(run, Input.sprint(Jump.yaw(run, goal)), world);
        }
        Jump jump = Jump.find(world, Physics.State.standing(from.getX() + 0.5, world.floor(from), from.getZ() + 0.5), goal);
        if (jump != null) {
            int least = Jump.leastTicks(world, from, goal);
            helper.assertTrue(least > 0 && least <= jump.ticks(), "to " + goal.subtract(from) + " at least " + least + ", taken " + jump.ticks());
        }
        return held;
    }

    /** A row of posts with side posts on every stretch: the way goes straight, and the side jumps are never tried. */
    @GameTest(template = TEMPLATE)
    public static void onlyJumpsThatMayShortenTheWayAreTried(GameTestHelper helper) {
        final int apart = 3;
        final int posts = 6;
        for (int post = 0; post < posts; post++) {
            for (int side = -1; side <= 1; side++) {
                helper.setBlock(START.offset(post * apart, -1, side * 2), Blocks.STONE);
            }
        }
        World world = new World(helper.getLevel());
        Planner planner = new Planner(world);
        BlockPos from = helper.absolutePos(START);
        BlockPos to = from.east((posts - 1) * apart);
        Planner.Plan plan = planner.plan(from, to);
        helper.assertTrue(plan.complete() && plan.steps().size() == posts - 1, "five jumps along the row: " + plan.steps());
        BlockPos at = from;
        for (Planner.Step step : plan.steps()) {
            Jump jump = Jump.find(world, Physics.State.standing(at.getX() + 0.5, world.floor(at), at.getZ() + 0.5), step.to());
            helper.assertTrue(jump != null && jump.ticks() == step.ticks(), "the way counts what the jump takes: " + step);
            at = step.to();
        }
        int offered = 0;
        for (int post = 0; post < posts; post++) {
            for (int side = -1; side <= 1; side++) {
                offered += planner.moves(from.offset(post * apart, 0, side * 2)).size();
            }
        }
        helper.assertTrue(planner.asked() * 2 < offered, planner.asked() + " jumps tried of " + offered);
        helper.succeed();
    }

    /** Shapes of every kind, a fence reaching over its cell among them: the memory gives a body the same walls as the level. */
    @GameTest(template = TEMPLATE)
    public static void rememberedBlocksStopABodyAsTheLevelDoes(GameTestHelper helper) {
        BlockState[] kinds = {Blocks.STONE.defaultBlockState(), Blocks.OAK_SLAB.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState(),
                Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST), Blocks.LADDER.defaultBlockState(),
                Blocks.FARMLAND.defaultBlockState(), Blocks.WATER_CAULDRON.defaultBlockState(), Blocks.WHITE_CARPET.defaultBlockState()};
        final int size = 6;
        final int boxes = 4000;
        ServerLevel level = helper.getLevel();
        RandomSource random = RandomSource.create(1);
        for (BlockPos pos : BlockPos.betweenClosed(START, START.offset(size - 1, size - 1, size - 1))) {
            if (random.nextInt(3) == 0) {
                // Laid without telling the neighbours, so nothing falls off or joins up.
                level.setBlock(helper.absolutePos(pos), kinds[random.nextInt(kinds.length)], Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
        World world = new World(level);
        World memory = world.remembering();
        BlockPos corner = helper.absolutePos(START);
        int stopped = 0;
        for (int i = 0; i < boxes; i++) {
            double x = corner.getX() + random.nextInt(size * 8) / 8.0;
            double y = corner.getY() + random.nextInt(size * 16) / 16.0;
            double z = corner.getZ() + random.nextInt(size * 8) / 8.0;
            AABB box = Physics.box(x, y, z).expandTowards(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5);
            List<AABB> remembered = boxes(memory.colliders(box));
            helper.assertTrue(boxes(world.colliders(box)).equals(remembered), "other walls about " + box);
            stopped += remembered.size();
            BlockPos cell = BlockPos.containing(x, y, z);
            helper.assertTrue(world.standable(cell) == memory.standable(cell) && world.floor(cell) == memory.floor(cell), "another ground at " + cell);
        }
        helper.assertTrue(stopped > boxes, "the boxes hardly touched a block");
        helper.succeed();
    }

    private static List<AABB> boxes(Iterable<VoxelShape> shapes) {
        List<AABB> boxes = new ArrayList<>();
        shapes.forEach(shape -> boxes.addAll(shape.toAabbs()));
        return boxes;
    }
}
