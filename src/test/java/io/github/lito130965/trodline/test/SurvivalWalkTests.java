package io.github.lito130965.trodline.test;

import static io.github.lito130965.trodline.test.Course.FLOOR;

import java.util.Collection;
import java.util.stream.IntStream;

import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.Planner;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Places where a body got stuck in the survival run of 2026-12-23, each rebuilt from the journal of rescues. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurvivalWalkTests {
    private static final int WALK_TICKS = 400;

    /** A wall across the whole floor at x, three high, with the doorway at z = 3 left to the test. */
    private static void wall(GameTestHelper helper, int x) {
        for (int z = 0; z <= 6; z++) {
            for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
                helper.setBlock(new BlockPos(x, y, z), Blocks.STONE);
            }
        }
    }

    /** Whatever stood shut in the doorway must be shut again behind the body. */
    private static void walks(GameTestHelper helper, TestBody body, BlockPos to) {
        Course.arrives(helper, body, to, done -> {
            var barrier = helper.getBlockState(new BlockPos(6, FLOOR + 1, 3));
            if (barrier.getBlock() instanceof DoorBlock || barrier.getBlock() instanceof FenceGateBlock) {
                helper.assertFalse(barrier.getValue(DoorBlock.OPEN), "left open");
            }
        });
    }

    /** Ex Deorum's oak barrel has a bottom a sixteenth thick, as a composter has one of two: a layer, but between walls. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void anOpenBarrelIsNoPlaceToStand(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        BlockPos barrel = new BlockPos(6, FLOOR + 1, 3);
        helper.setBlock(barrel, Blocks.COMPOSTER);
        helper.assertFalse(new World(helper.getLevel()).standable(helper.absolutePos(barrel)), "the engine would stand in the barrel");
        helper.succeed();
    }

    /** (4115, 72, 15) to (4119, 72, 17), five times "could not safely simulate the way". */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void walksRoundAnOpenBarrel(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        helper.setBlock(new BlockPos(6, FLOOR + 1, 3), Blocks.COMPOSTER);
        walks(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), new BlockPos(10, FLOOR + 1, 3));
    }

    /** The greenhouse's door (4115, 72, 10), closed: 18 rescues in and out of it. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void goesThroughAClosedDoor(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        var door = Blocks.SPRUCE_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        helper.setBlock(new BlockPos(6, FLOOR + 1, 3), door);
        helper.setBlock(new BlockPos(6, FLOOR + 2, 3), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        walks(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), new BlockPos(10, FLOOR + 1, 3));
    }

    /** The garden's gates (4109, 72, 6) and (4108, 72, 9). */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void goesThroughAClosedGate(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        helper.setBlock(new BlockPos(6, FLOOR + 1, 3), Blocks.OAK_FENCE_GATE.defaultBlockState().setValue(FenceGateBlock.FACING, Direction.WEST));
        helper.setBlock(new BlockPos(6, FLOOR + 2, 3), Blocks.AIR);
        walks(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), new BlockPos(10, FLOOR + 1, 3));
    }

    /** The house's doorway (4116, 72, 25): open trapdoors one over another, each a thin panel at the side of its cell. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void goesThroughADoorwayOfOpenTrapdoors(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        var panel = Blocks.DARK_OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.NORTH).setValue(TrapDoorBlock.OPEN, true);
        for (int y = FLOOR + 1; y <= FLOOR + 3; y++) {
            helper.setBlock(new BlockPos(6, y, 3), panel);
        }
        walks(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), new BlockPos(10, FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void cannotOpenAnIronDoor(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        var door = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.WEST);
        helper.setBlock(new BlockPos(6, FLOOR + 1, 3), door);
        helper.setBlock(new BlockPos(6, FLOOR + 2, 3), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        var start = Navigator.start(new World(helper.getLevel()),
                helper.absolutePos(new BlockPos(2, FLOOR + 1, 3)), helper.absolutePos(new BlockPos(10, FLOOR + 1, 3)));
        helper.assertTrue(start.refused() != null, "planned through an iron door");
        helper.succeed();
    }

    /** The body fits in the middle but the panel crosses the short route. Only the forecast sees the obstruction. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void detoursAroundARejectedStraightRun(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        var panel = Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.WEST)
                .setValue(TrapDoorBlock.OPEN, true);
        helper.setBlock(new BlockPos(6, FLOOR + 1, 3), panel);
        var start = helper.absolutePos(new BlockPos(2, FLOOR + 1, 3));
        var end = helper.absolutePos(new BlockPos(10, FLOOR + 1, 3));
        var direct = new Planner(new World(helper.getLevel())).plan(start, end);
        helper.assertTrue(direct.complete() && direct.steps().stream().allMatch(step -> step.to().getZ() == start.getZ()), "expected straight first choice");
        var way = Navigator.start(new World(helper.getLevel()), start, end);
        helper.assertTrue(way.navigator() != null && way.navigator().segments().size() > 1, "expected a detour");
        helper.assertFalse(Planner.Failed.has(helper.getLevel(), start.east(4), start.east(5)), "a prediction poisoned other walks");
        walks(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), new BlockPos(10, FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 50)
    public static void rejectsAnEnclosedRoomWithinTwoSeconds(GameTestHelper helper) {
        // Wider than the template: high above it, or the next tests would find this floor and this room among their own blocks.
        final int high = 60;
        for (int x = 0; x < 32; x++) {
            for (int z = 0; z < 32; z++) {
                helper.setBlock(new BlockPos(x, high, z), Blocks.STONE);
            }
        }
        BlockPos room = new BlockPos(20, high + 1, 16);
        for (BlockPos p : BlockPos.betweenClosed(room.offset(-2, 0, -2), room.offset(2, 2, 2))) {
            if (Math.abs(p.getX() - 20) == 2 || Math.abs(p.getZ() - 16) == 2 || p.getY() == high + 3) {
                helper.setBlock(p.immutable(), Blocks.STONE);
            }
        }
        var world = new World(helper.getLevel());
        var request = new Navigator.Request(world, helper.absolutePos(new BlockPos(3, high + 1, 16)),
                helper.absolutePos(room), null, true, false);
        helper.succeedWhen(() -> {
            var start = request.tick();
            helper.assertTrue(helper.getTick() < 40 && start != null && start.refused() != null, "still looking or entered a sealed room");
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 320)
    public static void refusesACurrentRunningOffTheIsland(GameTestHelper helper) {
        for (int x = 1; x <= 14; x++) {
            for (int z = 1; z <= 5; z++) {
                boolean channel = x >= 4 && x <= 11;
                helper.setBlock(new BlockPos(x, FLOOR - 1, z), Blocks.STONE);
                if (!channel) {
                    helper.setBlock(new BlockPos(x, FLOOR, z), Blocks.STONE);
                }
            }
            for (int y = FLOOR; y <= FLOOR + 3; y++) {
                helper.setBlock(new BlockPos(x, y, 0), Blocks.STONE);
            }
            if (x >= 4 && x <= 11) {
                helper.setBlock(new BlockPos(x, FLOOR, 1), Blocks.WATER);
            }
        }
        var body = Course.at(helper, 2.5, FLOOR + 1, 3.5);
        helper.runAfterDelay(65, () -> {
            BlockPos stream = helper.absolutePos(new BlockPos(6, FLOOR, 4));
            World world = new World(helper.getLevel());
            helper.assertTrue(world.water(stream), "missing stream");
            helper.assertFalse(world.swimmable(stream), "expected unsafe flowing water " + helper.getLevel().getFluidState(stream));
            body.walkTo(helper.absolutePos(new BlockPos(13, FLOOR + 1, 3)));
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(body.outcome != null, "still planning a crossing");
            helper.assertFalse(body.outcome.ok(), "crossed a waterfall");
            helper.assertTrue(body.onGround() && !body.isInWater(), "washed over the edge");
        });
    }

    private static final int REPEATS = 10;

    /** Already in the stream, wherever it caught it: out on the bank before the edge, every time. */
    @GameTestGenerator
    public static Collection<TestFunction> getsOutOfACurrentBeforeTheEdge() {
        return IntStream.range(0, REPEATS).mapToObj(i -> new TestFunction("defaultBatch", "survivalwalktests.getsoutofacurrentbeforetheedge" + i,
                TrodLine.MOD_ID + ":" + Course.TEMPLATE, Rotation.NONE, WALK_TICKS, 0, true,
                helper -> getsOutOfACurrent(helper, 5.5 + 0.5 * i))).toList();
    }

    private static void getsOutOfACurrent(GameTestHelper helper, double x) {
        final int source = 4;
        final int edge = 12;
        final int flowing = 60;
        for (int i = source - 1; i <= edge; i++) {
            for (int z = 2; z <= 4; z++) {
                helper.setBlock(new BlockPos(i, FLOOR, z), z == 3 && i >= source ? Blocks.AIR : Blocks.STONE);
                helper.setBlock(new BlockPos(i, FLOOR - 1, z), Blocks.STONE);
            }
        }
        helper.setBlock(new BlockPos(source, FLOOR, 3), Blocks.WATER);
        BlockPos bank = helper.absolutePos(new BlockPos(source, FLOOR + 1, 2));
        TestBody[] caught = {null};
        helper.runAfterDelay(flowing, () -> {
            caught[0] = Course.at(helper, x, FLOOR, 3.5);
            caught[0].walkTo(bank);
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(caught[0] != null && caught[0].outcome != null, "still in the stream");
            helper.assertTrue(caught[0].outcome.ok() && caught[0].blockPosition().equals(bank),
                    caught[0].outcome.message() + ", at " + helper.relativeVec(caught[0].position()));
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 150)
    public static void waitsForAPreviousHopBeforeTakingOff(GameTestHelper helper) {
        BlockPos start = new BlockPos(3, FLOOR + 1, 3);
        BlockPos end = start.east(3);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(end.below(), Blocks.STONE);
        var body = Course.at(helper, 3.5, FLOOR + 1.42, 3.7);
        body.setOnGround(false);
        body.setDeltaMovement(0, 0.333, 0);
        var nav = Navigator.start(new World(helper.getLevel()), helper.absolutePos(start), helper.absolutePos(end)).navigator();
        helper.assertTrue(nav != null, "missing jump");
        helper.assertTrue(nav.tick(body) == null && !body.keys().jump(), "mistook an earlier hop for a failed launch");
        helper.onEachTick(() -> {
            var result = nav.tick(body);
            if (result != null) {
                helper.assertTrue(result.ok() && body.blockPosition().equals(helper.absolutePos(end)), result.message());
                helper.succeed();
            }
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void opensAndRestoresAHeadHeightTrapdoor(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        wall(helper, 6);
        BlockPos feet = new BlockPos(6, FLOOR + 1, 3);
        helper.setBlock(feet, Blocks.AIR);
        helper.setBlock(feet.above(), Blocks.OAK_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.FACING, Direction.NORTH));
        var body = Course.at(helper, 2.5, FLOOR + 1, 3.5);
        var target = helper.absolutePos(new BlockPos(10, FLOOR + 1, 3));
        boolean[] opened = {false};
        helper.runAfterDelay(10, () -> body.walkTo(target));
        helper.succeedWhen(() -> {
            boolean open = helper.getBlockState(feet.above()).getValue(TrapDoorBlock.OPEN);
            opened[0] |= open;
            helper.assertTrue(body.outcome != null, "still walking");
            helper.assertTrue(opened[0] && !open && body.outcome.ok() && body.blockPosition().equals(target), body.outcome.message());
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 40)
    public static void carpetAndSnowAreStillWalkable(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        BlockPos carpet = new BlockPos(5, FLOOR + 1, 3);
        BlockPos snow = carpet.east();
        helper.setBlock(carpet, Blocks.WHITE_CARPET);
        helper.setBlock(snow, Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 2));
        World world = new World(helper.getLevel());
        helper.assertTrue(world.standable(helper.absolutePos(carpet)) && world.standable(helper.absolutePos(snow)), "thin floor rejected");
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 100)
    public static void skipsAnUnreachableFirstCandidateInOneSearch(GameTestHelper helper) {
        Course.floor(helper, 1, 14, FLOOR);
        var start = helper.absolutePos(new BlockPos(2, FLOOR + 1, 3));
        var isolated = new BlockPos(24, FLOOR + 1, 3);
        helper.setBlock(isolated.below(), Blocks.STONE);
        var end = start.east(5);
        var request = new Navigator.Request(new World(helper.getLevel()), start,
                java.util.List.of(helper.absolutePos(isolated), end), null, false, true);
        helper.succeedWhen(() -> {
            var result = request.tick();
            helper.assertTrue(result != null && result.navigator() != null && result.navigator().target().equals(end), "no reachable candidate");
        });
    }

    /** The middle of the body is over nothing on both sides, and only a foot is on the block. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void jumpsOffFromTheCornerOfABlock(GameTestHelper helper) {
        BlockPos start = new BlockPos(4, FLOOR, 2);
        helper.setBlock(start, Blocks.STONE);
        Course.floor(helper, 7, 10, FLOOR);
        TestBody body = Course.at(helper, 5.12, FLOOR + 1, 3.12);
        Course.arrives(helper, body, new BlockPos(9, FLOOR + 1, 2), done -> { });
    }

    /** Stairs run into a greenhouse wall: only their low step sticks out from under it. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void stepsOffAStairUnderAWall(GameTestHelper helper) {
        leavesTheStair(helper, FLOOR);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void stepsUpFromAStairUnderAWall(GameTestHelper helper) {
        leavesTheStair(helper, FLOOR + 1);
    }

    private static void leavesTheStair(GameTestHelper helper, int ground) {
        for (int x = 2; x <= 10; x++) {
            helper.setBlock(new BlockPos(x, FLOOR + 1, 2), Blocks.COBBLESTONE_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.NORTH));
            helper.setBlock(new BlockPos(x, FLOOR + 2, 2), Blocks.GLASS_PANE.defaultBlockState()
                    .setValue(IronBarsBlock.EAST, true).setValue(IronBarsBlock.WEST, true));
            for (int y = FLOOR; y <= ground; y++) {
                helper.setBlock(new BlockPos(x, y, 3), Blocks.STONE);
            }
        }
        TestBody body = Course.at(helper, 4.3, FLOOR + 1.5, 2.87);
        Course.arrives(helper, body, new BlockPos(9, ground + 1, 3), done -> { });
    }

    /** An open trapdoor overhead leaves the jump a hundredth of a block, and a body never stands so exactly: it walks round. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void doesNotPlanAJumpThatHoldsOnlyFromTheVeryMiddle(GameTestHelper helper) {
        BlockPos end = new BlockPos(8, FLOOR + 1, 3);
        for (int x = 4; x <= 8; x++) {
            helper.setBlock(new BlockPos(x, FLOOR, 1), Blocks.STONE);
        }
        for (int z = 2; z <= 3; z++) {
            helper.setBlock(new BlockPos(4, FLOOR, z), Blocks.STONE);
            helper.setBlock(new BlockPos(8, FLOOR, z), Blocks.STONE);
        }
        for (int x = 5; x <= 7; x++) {
            helper.setBlock(new BlockPos(x, FLOOR + 3, 3), Blocks.OAK_TRAPDOOR.defaultBlockState()
                    .setValue(TrapDoorBlock.FACING, Direction.NORTH).setValue(TrapDoorBlock.OPEN, true));
        }
        TestBody body = Course.at(helper, 4.5, FLOOR + 1, 3.54);
        Course.arrives(helper, body, end, done ->
                helper.assertFalse(done.message().contains("new way"), "tried the jump first: " + done.message()));
    }
}
