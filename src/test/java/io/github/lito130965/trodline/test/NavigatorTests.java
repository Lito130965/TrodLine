package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.Planner;
import io.github.lito130965.trodline.Roads;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The engine end to end: courses of gaps, steps, walls and water, planned and walked by the keys. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class NavigatorTests {
    @GameTest(template = Course.TEMPLATE, timeoutTicks = 160)
    public static void keepsMomentumAcrossConsecutiveJumps(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 1, 3);
        for (int x = 0; x <= 12; x += 3) {
            helper.setBlock(start.east(x).below(), Blocks.STONE);
        }
        BlockPos from = helper.absolutePos(start);
        BlockPos to = from.east(12);
        TestBody body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(from));
        Navigator nav = Navigator.start(new World(helper.getLevel()), from, to).navigator();
        helper.assertTrue(nav != null, "expected a four-jump route");
        int[] tick = {0};
        int[] contacts = {0};
        helper.onEachTick(() -> {
            if (tick[0]++ < 10) {
                return;
            }
            Navigator.Outcome result = nav.tick(body);
            if (body.onGround() && body.getX() > from.getX() + 2 && body.getX() < to.getX() - 1) {
                contacts[0]++;
                helper.assertTrue(body.keys() != null && !body.keys().sneak(), "no forced braking on a clear run");
            }
            if (result != null) {
                helper.assertTrue(result.ok() && body.blockPosition().equals(to), "land on the last block");
                helper.assertTrue(contacts[0] >= 3 && contacts[0] <= 6, "ticks on the three intermediate blocks: " + contacts[0]);
                helper.assertTrue(body.keys() == null && body.getDeltaMovement().horizontalDistance() < 0.05,
                        "brake at the destination");
                helper.succeed();
            }
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void landsOnAFencePostAndJumpsOffAgain(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 1, 3);
        BlockPos post = start.east(3);
        BlockPos end = post.east(3);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(post.below(), Blocks.OAK_FENCE);
        helper.setBlock(end.below(), Blocks.STONE);
        World world = new World(helper.getLevel());
        BlockPos top = helper.absolutePos(post);
        helper.assertTrue(!world.standable(top) && world.floor(top) == top.getY() + 0.5, "narrow post above normal floor");
        helper.assertTrue(World.bodyCell(world, top.getX() + 0.5, world.floor(top), top.getZ() + 0.5).equals(top),
                "resume at the actual post");
        helper.assertTrue(Navigator.start(world, helper.absolutePos(start), top, null, false).navigator() == null,
                "ordinary pickups cannot use a post");
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 120)
    public static void cancelsAFenceJumpWhenLandingDisappears(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 1, 3);
        BlockPos end = start.east(4).above(2);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(start.east(), Blocks.STONE);
        helper.setBlock(start.east().above(), Blocks.OAK_FENCE);
        helper.setBlock(start.east().above(2), Blocks.OAK_FENCE);
        helper.setBlock(end.below(), Blocks.STONE);
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(start);
        BlockPos goal = helper.absolutePos(end);
        helper.assertTrue(Navigator.start(world, from, goal, null, false).navigator() == null, "pickup forbids gap jumps");
        Navigator nav = Navigator.start(world, from, goal).navigator();
        helper.assertTrue(nav != null, "expected a two-jump route");
        TestBody body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(from));
        Navigator.Outcome[] result = new Navigator.Outcome[1];
        int[] tick = {0};
        helper.onEachTick(() -> {
            if (tick[0]++ < 10 || result[0] != null) {
                return;
            }
            if (tick[0] == 15) {
                helper.assertTrue(body.keys() != null && body.keys().sneak(), "already moving to the edge");
                helper.setBlock(end.below(), Blocks.AIR);
            }
            result[0] = nav.tick(body);
            helper.assertTrue(body.onGround() && (body.keys() == null || !body.keys().jump()), "must not launch");
        });
        helper.runAfterDelay(45, () -> {
            helper.assertTrue(result[0] != null && !result[0].ok() && body.onGround() && body.keys() == null,
                    "stopped on the takeoff block");
            helper.succeed();
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 240)
    public static void sidestepsAPostAndJumpsAroundARaisedFence(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 1, 3);
        BlockPos end = start.east(6).above(2);
        for (int i = 0; i <= 2; i++) {
            helper.setBlock(start.east(i).below(), Blocks.STONE);
        }
        helper.setBlock(start.east(), Blocks.OAK_FENCE);
        helper.setBlock(start.east(3), Blocks.STONE);
        helper.setBlock(start.east(3).above(), Blocks.OAK_FENCE);
        helper.setBlock(start.east(3).above(2), Blocks.OAK_FENCE);
        helper.setBlock(end.below(), Blocks.STONE);
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 240)
    public static void turnsOntoAHigherLadderAcrossAGap(GameTestHelper helper) {
        BlockPos start = new BlockPos(1, 3, 3);
        BlockPos post = start.east(4);
        BlockPos end = post.east(4).above(4);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(end.below(), Blocks.STONE);
        for (int y = -1; y < 4; y++) {
            helper.setBlock(post.above(y), Blocks.STONE);
            Direction side = y < 2 ? Direction.WEST : Direction.SOUTH;
            helper.setBlock(post.above(y).relative(side), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, side));
        }
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void largeSearchYieldsAndResumes(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        BlockPos perch = new BlockPos(30, Course.FLOOR + 4, 3);
        helper.setBlock(perch, Blocks.STONE);
        Navigator.Request request = new Navigator.Request(new World(helper.getLevel()),
                helper.absolutePos(new BlockPos(1, Course.FLOOR + 1, 3)), helper.absolutePos(perch.above()), null, true, false);
        helper.assertTrue(request.tick() == null, "must yield before exploring the entire floor");
        helper.succeedWhen(() -> {
            Navigator.Start done = request.tick();
            helper.assertTrue(done != null, "still searching");
            helper.assertTrue(done.refused() != null && done.refused().message().contains("nearest"), "reports nearest place");
        });
    }

    @GameTest(template = Course.TEMPLATE)
    public static void comparesTwoJoinedRoadsWithASlowerShortcut(GameTestHelper helper) {
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(new BlockPos(2, Course.FLOOR + 1, 3));
        BlockPos to = from.east(20);
        for (int x = 0; x <= 25; x++) {
            helper.setBlock(new BlockPos(x, Course.FLOOR, 3), x >= 8 && x <= 16 ? Blocks.SOUL_SAND : Blocks.STONE);
        }
        Navigator.Start direct = Navigator.start(world, from, to);
        helper.assertTrue(direct.navigator() != null, "the slow lane is passable");
        for (int x = 0; x <= 25; x++) {
            helper.setBlock(new BlockPos(x, Course.FLOOR, 4), Blocks.STONE);
        }
        Navigator.Start fresh = Navigator.start(world, from, to);
        helper.assertTrue(fresh.navigator() != null && fresh.navigator().foreseenTicks() < direct.navigator().foreseenTicks(),
                "recognizes the faster surface even on the first trip");
        Roads roads = new Roads();
        BlockPos junction = from.east(10).south();
        remember(world, roads, from, junction);
        remember(world, roads, junction, to);
        Navigator.Start linked = Navigator.start(world, from, to, roads);
        helper.assertTrue(linked.navigator() != null && linked.navigator().foreseenTicks() <= fresh.navigator().foreseenTicks(),
                "joining known roads must not slow the trip");
        TrodLine.LOGGER.info("[nav] soul sand {} ticks, fresh detour {}, with roads {}", direct.navigator().foreseenTicks(),
                fresh.navigator().foreseenTicks(), linked.navigator().foreseenTicks());
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE)
    public static void workTripNeedsAWayBack(GameTestHelper helper) {
        Course.floor(helper, 0, 5, Course.FLOOR + 2);
        Course.floor(helper, 6, 15, Course.FLOOR);
        World world = new World(helper.getLevel());
        BlockPos high = helper.absolutePos(new BlockPos(2, Course.FLOOR + 3, 3));
        BlockPos low = helper.absolutePos(new BlockPos(10, Course.FLOOR + 1, 3));
        helper.assertTrue(Navigator.start(world, high, low).navigator() != null, "a deliberate descent is possible");
        Navigator.Start work = Navigator.workTrip(world, high, low, null, true);
        helper.assertTrue(work.refused() != null && work.refused().message().contains("return"), "no exit for the worker");
        helper.setBlock(new BlockPos(6, Course.FLOOR + 1, 1), Blocks.STONE);
        Navigator.Start linked = Navigator.workTrip(world, high, low, null, true);
        helper.assertTrue(linked.navigator() != null, "a different way back around the ledge: " + linked.refused());
        helper.succeed();
    }

    private static void remember(World world, Roads roads, BlockPos from, BlockPos to) {
        Planner.Plan plan = new Planner(world).plan(from, to);
        if (!plan.complete()) {
            throw new AssertionError("missing road to " + to);
        }
        roads.remember(world.level(), from, plan.steps());
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void crossesAJunctionOnTwoRoads(GameTestHelper helper) {
        Course.floor(helper, 0, 22, Course.FLOOR);
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(new BlockPos(2, Course.FLOOR + 1, 3));
        BlockPos junction = from.east(7);
        BlockPos to = junction.east(8);
        Roads roads = Roads.of(helper.getLevel(), "trodline_test_roads");
        remember(world, roads, from, junction);
        remember(world, roads, junction, to);
        remember(world, roads, junction, junction.south(2).east(5));
        TestBody body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(from));
        helper.runAfterDelay(10, () -> {
            body.walkTo(to, roads, true);
            helper.succeedWhen(() -> {
                helper.assertTrue(body.outcome != null, "walking through the junction");
                helper.assertTrue(body.outcome.ok() && body.outcome.message().contains("15 of its moves by a known road"), body.outcome.message());
            });
        });
    }

    @GameTest(template = Course.TEMPLATE)
    public static void rememberedRoadCannotBypassFailedMove(GameTestHelper helper) {
        Course.floor(helper, 0, 20, Course.FLOOR);
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(new BlockPos(2, Course.FLOOR + 1, 3));
        BlockPos to = from.east(12);
        Roads roads = new Roads();
        remember(world, roads, from, to);
        Planner.Failed.add(helper.getLevel(), from.east(5), from.east(6));
        Navigator.Start start = Navigator.start(world, from, to, roads);
        helper.assertTrue(start.navigator() != null && start.navigator().segments().size() > 1, "must detour around the failed edge");
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 150)
    public static void brakesWhenThePathDisappears(GameTestHelper helper) {
        Course.floor(helper, 0, 14, Course.FLOOR);
        BlockPos from = helper.absolutePos(new BlockPos(1, Course.FLOOR + 1, 3));
        BlockPos to = from.east(12);
        TestBody body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(from));
        Navigator[] nav = new Navigator[1];
        Navigator.Outcome[] result = new Navigator.Outcome[1];
        helper.runAfterDelay(10, () -> nav[0] = Navigator.start(new World(helper.getLevel()), from, to).navigator());
        helper.runAfterDelay(20, () -> {
            for (int x = 6; x <= 11; x++) {
                for (int z = 1; z <= 5; z++) {
                    helper.setBlock(new BlockPos(x, Course.FLOOR, z), Blocks.AIR);
                }
            }
        });
        helper.onEachTick(() -> {
            if (nav[0] != null && result[0] == null) {
                result[0] = nav[0].tick(body);
            }
        });
        helper.runAfterDelay(50, () -> {
            helper.assertTrue(result[0] != null && !result[0].ok(), "route must stop");
            helper.assertTrue(body.onGround() && body.getY() == from.getY() && body.getX() < from.getX() + 5
                    && body.keys() == null, "stopped before the missing floor");
            helper.succeed();
        });
    }

    @GameTest(template = Course.TEMPLATE)
    public static void rejectsAnArcThroughLava(GameTestHelper helper) {
        BlockPos from = new BlockPos(1, Course.FLOOR + 1, 3);
        BlockPos to = from.east(3);
        helper.setBlock(from.below(), Blocks.STONE);
        helper.setBlock(to.below(), Blocks.STONE);
        helper.setBlock(from.east(2).above(2), Blocks.LAVA);
        Navigator.Start plan = Navigator.start(new World(helper.getLevel()), helper.absolutePos(from), helper.absolutePos(to));
        helper.assertTrue(plan.navigator() == null, "the upper body would cross lava");
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE)
    public static void rejectsAJumpUnderALowCeiling(GameTestHelper helper) {
        BlockPos from = new BlockPos(1, Course.FLOOR + 1, 3);
        BlockPos to = from.east(4);
        helper.setBlock(from.below(), Blocks.STONE);
        helper.setBlock(to.below(), Blocks.STONE);
        Course.floor(helper, 0, 6, Course.FLOOR + 3);
        Navigator.Start plan = Navigator.start(new World(helper.getLevel()), helper.absolutePos(from), helper.absolutePos(to));
        helper.assertTrue(plan.navigator() == null, "no room for the arc");
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void jumpsDiagonallyOntoOneBlock(GameTestHelper helper) {
        helper.setBlock(new BlockPos(1, Course.FLOOR, 1), Blocks.STONE);
        helper.setBlock(new BlockPos(3, Course.FLOOR, 3), Blocks.STONE);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 1), new BlockPos(3, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 300)
    public static void parkourAcrossStaggeredPillars(GameTestHelper helper) {
        BlockPos start = new BlockPos(1, Course.FLOOR + 1, 1);
        BlockPos end = start.offset(12, 0, 0);
        for (BlockPos feet : new BlockPos[]{start, start.offset(3, 0, 2), start.offset(6, 1, 3),
                start.offset(9, 0, 1), end}) {
            helper.setBlock(feet.below(), Blocks.STONE);
        }
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void jumpsOntoARaisedCorner(GameTestHelper helper) {
        BlockPos start = new BlockPos(3, Course.FLOOR + 1, 3);
        BlockPos end = start.offset(-1, 1, -1);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(end.below(), Blocks.STONE);
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void parkourTurnsAcrossOffsetLedges(GameTestHelper helper) {
        BlockPos start = new BlockPos(9, Course.FLOOR + 1, 1);
        BlockPos turn = start.offset(-1, 0, 3);
        BlockPos end = turn.offset(-4, 0, -1);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(turn.below(), Blocks.STONE);
        helper.setBlock(end.below(), Blocks.STONE);
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE)
    public static void staggeredJumpRespectsHazardsAndGapPolicy(GameTestHelper helper) {
        BlockPos start = new BlockPos(1, Course.FLOOR + 1, 1);
        BlockPos end = start.offset(3, 0, 2);
        helper.setBlock(start.below(), Blocks.STONE);
        helper.setBlock(end.below(), Blocks.STONE);
        World world = new World(helper.getLevel());
        BlockPos from = helper.absolutePos(start);
        BlockPos to = helper.absolutePos(end);
        helper.assertTrue(Navigator.start(world, from, to).navigator() != null, "clear offset jump");
        helper.assertTrue(Navigator.start(world, from, to, null, false).navigator() == null, "no gaps on pickup");
        helper.setBlock(start.offset(2, 2, 1), Blocks.LAVA);
        helper.assertTrue(Navigator.start(world, from, to).navigator() == null, "lava in the offset arc");
        helper.succeed();
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void jumpsDownToANarrowLedge(GameTestHelper helper) {
        Course.floor(helper, 0, 5, Course.FLOOR + 2);
        helper.setBlock(new BlockPos(9, Course.FLOOR, 3), Blocks.STONE);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 3, 3), new BlockPos(9, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void jumpsAcrossAndUp(GameTestHelper helper) {
        Course.floor(helper, 0, 5, Course.FLOOR);
        Course.floor(helper, 8, 12, Course.FLOOR + 1);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 3), new BlockPos(10, Course.FLOOR + 2, 3));
    }

    @GameTest(template = Course.TEMPLATE)
    public static void refusesALandingRemovedAfterPlanning(GameTestHelper helper) {
        BlockPos from = new BlockPos(1, Course.FLOOR + 1, 3);
        BlockPos to = from.east(3);
        helper.setBlock(from.below(), Blocks.STONE);
        helper.setBlock(to.below(), Blocks.STONE);
        BlockPos start = helper.absolutePos(from);
        TestBody body = new TestBody(helper.getLevel(), Vec3.atBottomCenterOf(start));
        helper.runAfterDelay(10, () -> {
            Navigator.Start plan = Navigator.start(new World(helper.getLevel()), start, helper.absolutePos(to));
            helper.assertTrue(plan.navigator() != null, "expected a valid jump");
            helper.setBlock(to.below(), Blocks.AIR);
            Navigator.Outcome outcome = plan.navigator().tick(body);
            helper.assertTrue(outcome != null && !outcome.ok() && body.keys() == null, "must stop before jumping");
            helper.succeed();
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 600)
    public static void runsStraight(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 3), new BlockPos(25, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 600)
    public static void jumpsGapsAndClimbs(GameTestHelper helper) {
        Course.floor(helper, 0, 7, Course.FLOOR);
        // A gap of two, then ground again, a step up and a wall to go round.
        Course.floor(helper, 10, 15, Course.FLOOR);
        Course.floor(helper, 16, 31, Course.FLOOR + 1);
        for (int z = 1; z <= 4; z++) {
            helper.setBlock(new BlockPos(22, Course.FLOOR + 2, z), Blocks.STONE);
            helper.setBlock(new BlockPos(22, Course.FLOOR + 3, z), Blocks.STONE);
        }
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 3), new BlockPos(28, Course.FLOOR + 2, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 600)
    public static void jumpsAGapOfThree(GameTestHelper helper) {
        Course.floor(helper, 0, 9, Course.FLOOR);
        Course.floor(helper, 13, 31, Course.FLOOR);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 3), new BlockPos(20, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void adjustsRunUpOnASingleBlock(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 1, 3);
        BlockPos end = start.east(5);
        helper.setBlock(start.below(), Blocks.DIAMOND_BLOCK);
        helper.setBlock(end.below(), Blocks.DIAMOND_BLOCK);
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void jumpsToADistantLowerOffsetBlock(GameTestHelper helper) {
        BlockPos start = new BlockPos(2, Course.FLOOR + 3, 4);
        BlockPos end = start.offset(5, -2, -2);
        helper.setBlock(start.below(), Blocks.GLASS);
        helper.setBlock(end.below(), Blocks.GLASS);
        Course.cross(helper, start, end);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 600)
    public static void dropsDownLedges(GameTestHelper helper) {
        Course.floor(helper, 0, 9, Course.FLOOR + 3);
        Course.floor(helper, 10, 31, Course.FLOOR);
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 4, 3), new BlockPos(20, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 600)
    public static void walksOnFarmlandAndSlabsAndNotOverFences(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        for (int z = 1; z <= 5; z++) {
            for (int x = 8; x <= 10; x++) {
                helper.setBlock(new BlockPos(x, Course.FLOOR, z), Blocks.FARMLAND);
            }
            for (int x = 12; x <= 14; x++) {
                helper.setBlock(new BlockPos(x, Course.FLOOR + 1, z), Blocks.SMOOTH_STONE_SLAB);
            }
            if (z != 5) {
                helper.setBlock(new BlockPos(18, Course.FLOOR + 1, z), Blocks.OAK_FENCE);
            }
        }
        Course.cross(helper, new BlockPos(1, Course.FLOOR + 1, 3), new BlockPos(25, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 200)
    public static void doesNotPlanOverAFence(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        for (int z = 0; z <= 6; z++) {
            helper.setBlock(new BlockPos(10, Course.FLOOR + 1, z), Blocks.OAK_FENCE);
        }
        helper.runAfterDelay(5, () -> {
            World world = new World(helper.getLevel());
            Navigator.Start start = Navigator.start(world, helper.absolutePos(new BlockPos(5, Course.FLOOR + 1, 3)), helper.absolutePos(new BlockPos(15, Course.FLOOR + 1, 3)));
            helper.assertTrue(start.navigator() == null, "a fence is 1.5 high and a jump lifts 1.25: no way over it");
            // A full block is jumped onto.
            helper.setBlock(new BlockPos(10, Course.FLOOR + 1, 3), Blocks.STONE);
            helper.setBlock(new BlockPos(11, Course.FLOOR + 1, 3), Blocks.STONE);
            helper.setBlock(new BlockPos(11, Course.FLOOR + 1, 2), Blocks.OAK_FENCE);
            Navigator.Start again = Navigator.start(world, helper.absolutePos(new BlockPos(5, Course.FLOOR + 1, 3)), helper.absolutePos(new BlockPos(15, Course.FLOOR + 1, 3)));
            helper.assertTrue(again.navigator() != null, "over the block put in the fence: " + again.refused());
            helper.succeed();
        });
    }

    /** Ground with a pool five wide and two deep across the lane. */
    private static void pool(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        for (int x = 8; x <= 12; x++) {
            for (int z = 0; z <= 6; z++) {
                helper.setBlock(new BlockPos(x, Course.FLOOR - 2, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, Course.FLOOR - 1, z), Blocks.WATER);
                helper.setBlock(new BlockPos(x, Course.FLOOR, z), Blocks.WATER);
            }
        }
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 900)
    public static void swimsAcrossAPool(GameTestHelper helper) {
        pool(helper);
        Course.cross(helper, new BlockPos(2, Course.FLOOR + 1, 3), new BlockPos(20, Course.FLOOR + 1, 3));
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 900)
    public static void climbsOutOfAPool(GameTestHelper helper) {
        pool(helper);
        Course.cross(helper, new BlockPos(10, Course.FLOOR, 3), new BlockPos(20, Course.FLOOR + 1, 3));
    }

    /**
     * Leaves at head height over the near edge of the pool, as on the island: the body cannot walk in there, so the
     * way goes in where there is room (the lane's last row) and the body gets across.
     */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = 900)
    public static void goesIntoWaterOnlyWhereTheHeadPasses(GameTestHelper helper) {
        pool(helper);
        for (int z = 0; z <= 4; z++) {
            helper.setBlock(new BlockPos(8, Course.FLOOR + 2, z), Blocks.OAK_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true));
        }
        helper.runAfterDelay(1, () -> {
            World world = new World(helper.getLevel());
            Planner.Plan plan = new Planner(world).plan(helper.absolutePos(new BlockPos(2, Course.FLOOR + 1, 3)),
                    helper.absolutePos(new BlockPos(20, Course.FLOOR + 1, 3)));
            BlockPos entry = plan.steps().stream().filter(s -> s.kind() == Planner.Kind.SWIM).findFirst().orElseThrow().to();
            helper.assertFalse(helper.getLevel().getBlockState(entry.above(2)).is(Blocks.OAK_LEAVES),
                    "goes into the water where the head passes, not under the leaves at " + entry.toShortString());
        });
        Course.cross(helper, new BlockPos(2, Course.FLOOR + 1, 3), new BlockPos(20, Course.FLOOR + 1, 3));
    }

    /** A move the body failed to make is left out of the ways looked for after it, for a while. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = 100)
    public static void aFailedMoveIsLeftOutOfNewWays(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        helper.runAfterDelay(1, () -> {
            World world = new World(helper.getLevel());
            BlockPos from = helper.absolutePos(new BlockPos(2, Course.FLOOR + 1, 3));
            BlockPos to = helper.absolutePos(new BlockPos(12, Course.FLOOR + 1, 3));
            java.util.List<Planner.Step> first = new Planner(world).plan(from, to).steps();
            BlockPos a = first.get(3).to();
            BlockPos b = first.get(4).to();
            Planner.Failed.add(helper.getLevel(), a, b);
            java.util.List<Planner.Step> again = new Planner(world).plan(from, to).steps();
            BlockPos at = from;
            for (Planner.Step step : again) {
                helper.assertFalse(at.equals(a) && step.to().equals(b), "the failed move " + a.toShortString() + " -> " + b.toShortString() + " is not in the new way");
                at = step.to();
            }
            helper.assertTrue(at.equals(to), "and the new way still gets there");
            helper.succeed();
        });
    }

    /** An open trapdoor's panel stands at the cell's side: nothing to stand on over its middle, as the body drops past it. */
    @GameTest(template = Course.TEMPLATE, timeoutTicks = 100)
    public static void anOpenTrapdoorHoldsNobodyUp(GameTestHelper helper) {
        Course.floor(helper, 0, 31, Course.FLOOR);
        BlockPos open = new BlockPos(10, Course.FLOOR + 1, 3);
        BlockPos shut = new BlockPos(12, Course.FLOOR + 1, 3);
        helper.setBlock(open, Blocks.SPRUCE_TRAPDOOR.defaultBlockState().setValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN, true));
        helper.setBlock(shut, Blocks.SPRUCE_TRAPDOOR.defaultBlockState().setValue(net.minecraft.world.level.block.TrapDoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.Half.TOP));
        helper.runAfterDelay(1, () -> {
            World world = new World(helper.getLevel());
            helper.assertFalse(world.standable(helper.absolutePos(open.above())), "not over an open trapdoor");
            helper.assertTrue(world.standable(helper.absolutePos(shut.above())), "over a shut top trapdoor");
            helper.succeed();
        });
    }

    /** How far the time taken may be from the one foreseen: a tenth, or the few ticks a body bobs at the bank. */
    private static final double TIME_SLACK = 0.1;
    private static final int BOBBING = 5;

    /** A channel of ten blocks between two banks, its water from a row of sources: all along it, or at one end. */
    private static void swimsOnTime(GameTestHelper helper, int firstSource, int lastSource) {
        final int near = 4;
        final int far = 13;
        final int flowing = 60;
        Course.floor(helper, 1, near - 1, Course.FLOOR);
        Course.floor(helper, far + 1, 18, Course.FLOOR);
        for (int x = near - 1; x <= far + 1; x++) {
            for (int z = 1; z <= 5; z++) {
                helper.setBlock(new BlockPos(x, Course.FLOOR - 1, z), Blocks.STONE);
            }
            // Walls, not banks: there is no way but through the water.
            for (int y = Course.FLOOR; y <= Course.FLOOR + 2; y++) {
                helper.setBlock(new BlockPos(x, y, 1), Blocks.STONE);
                helper.setBlock(new BlockPos(x, y, 5), Blocks.STONE);
            }
        }
        for (int x = firstSource; x <= lastSource; x++) {
            for (int z = 2; z <= 4; z++) {
                helper.setBlock(new BlockPos(x, Course.FLOOR, z), Blocks.WATER);
            }
        }
        BlockPos end = new BlockPos(16, Course.FLOOR + 1, 3);
        TestBody body = Course.at(helper, 2.5, Course.FLOOR + 1, 3.5);
        double[] foreseen = {0};
        int[] walked = {0};
        int[] wet = {0};
        helper.runAfterDelay(flowing, () -> {
            Navigator.Start start = Navigator.start(new World(helper.getLevel()), body.blockPosition(), helper.absolutePos(end));
            helper.assertTrue(start.navigator() != null, "no way: " + start.refused());
            foreseen[0] = start.navigator().foreseenTicks();
            body.follow(start.navigator());
        });
        helper.onEachTick(() -> {
            walked[0] += body.keys() != null ? 1 : 0;
            wet[0] += body.isInWater() ? 1 : 0;
        });
        helper.succeedWhen(() -> {
            helper.assertTrue(body.outcome != null, "still swimming at " + helper.relativeVec(body.position()));
            helper.assertTrue(body.outcome.ok() && body.blockPosition().equals(helper.absolutePos(end)), body.outcome.message());
            TrodLine.LOGGER.info("[test] {}: {} ticks of {} foreseen, {} in the water", helper.testInfo.getTestName(), walked[0],
                    foreseen[0], wet[0]);
            helper.assertTrue(wet[0] > far - near, "never swam");
            helper.assertTrue(Math.abs(walked[0] - foreseen[0]) <= Math.max(BOBBING, foreseen[0] * TIME_SLACK),
                    "took " + walked[0] + " ticks of " + foreseen[0]);
        });
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 500)
    public static void swimsStillWaterInTheTimeForeseen(GameTestHelper helper) {
        swimsOnTime(helper, 4, 13);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 500)
    public static void swimsWithTheCurrentInTheTimeForeseen(GameTestHelper helper) {
        swimsOnTime(helper, 6, 6);
    }

    @GameTest(template = Course.TEMPLATE, timeoutTicks = 700)
    public static void swimsAgainstTheCurrentInTheTimeForeseen(GameTestHelper helper) {
        swimsOnTime(helper, 11, 11);
    }
}
