package io.github.lito130965.trodline.test;

import java.util.function.Consumer;

import io.github.lito130965.trodline.MovementProfile;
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

/** Bodies that are not a player: another size and pace, a lower posture, walls and ceilings, a target that moves. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurfaceTests {
    private static final MovementProfile TALL = MovementProfile.PLAYER.sized(0.8F, 4, 0.85F).running(0.27);
    private static final MovementProfile CLIMBER = TALL.clinging(true, true);
    private static final BlockPos START = new BlockPos(3, Course.FLOOR + 1, 3);
    private static final int SETTLE = 10;
    /** Empty, 28 by 28 and 18 high. */
    private static final String YARD = "yard_28";
    /** The model and the game may part by a tick at the joints. */
    private static final double MODEL_ERROR = 3;

    private static TestBody body(GameTestHelper h, MovementProfile profile, BlockPos at) {
        return new TestBody(h.getLevel(), Vec3.atBottomCenterOf(h.absolutePos(at)), profile);
    }

    /** Sends the body off, shows it to the watcher on every tick, and succeeds when it is there as soon as foreseen. */
    private static void goes(GameTestHelper h, MovementProfile profile, BlockPos to, Consumer<TestBody> watch, Consumer<TestBody> then) {
        TestBody body = body(h, profile, START);
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(to)));
        h.onEachTick(() -> {
            if (body.way() != null && body.outcome == null) {
                watch.accept(body);
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            h.assertTrue(World.cellOf(body.getX(), body.getY(), body.getZ()).equals(h.absolutePos(to)), "ended at " + h.relativeVec(body.position()));
            TrodLine.LOGGER.info("[test] {}: {}", h.testInfo.getTestName(), body.outcome.message());
            then.accept(body);
            body.discard();
        });
    }

    private static void floor(GameTestHelper h, int x0, int x1, int z0, int z1) {
        fill(h, x0, x1, Course.FLOOR, Course.FLOOR, z0, z1);
    }

    private static void fill(GameTestHelper h, int x0, int x1, int y0, int y1, int z0, int z1) {
        for (BlockPos p : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            h.setBlock(p.immutable(), Blocks.STONE);
        }
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void tallBodyRunsDiagonally(GameTestHelper h) {
        floor(h, 1, 14, 1, 14);
        boolean[] slanting = new boolean[1];
        goes(h, TALL, START.offset(9, 0, 9), body -> slanting[0] |= body.way().segments().stream().anyMatch(s -> s.kind() == Planner.Kind.DIAGONAL),
                body -> h.assertTrue(slanting[0] && body.way().foreseenTicks() < 9 * Math.sqrt(2) / 0.27 + 12, "no diagonal: " + body.way().segments()));
    }

    /** One pace for the profile, whatever it is: over ten blocks from the first full stride on. */
    private static void keepsPace(GameTestHelper h, double speed) {
        floor(h, 1, 27, 2, 4);
        double[] far = new double[1];
        double[] last = {Double.NaN};
        goes(h, MovementProfile.PLAYER.running(speed), START.east(22), body -> {
            double x = h.relativeVec(body.position()).x;
            if (x > 10 && x < 22) {
                far[0] = Math.max(far[0], Math.abs(x - last[0] - speed));
            }
            last[0] = x;
        }, body -> h.assertTrue(far[0] < 0.002, "off its pace by " + far[0]));
    }

    @GameTest(template = YARD, timeoutTicks = 300)
    public static void slowBodyKeepsItsPace(GameTestHelper h) {
        keepsPace(h, 0.13);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void fastBodyKeepsItsPace(GameTestHelper h) {
        keepsPace(h, 0.34);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void bendsUnderALowRoof(GameTestHelper h) {
        floor(h, 2, 14, 3, 3);
        fill(h, 6, 9, Course.FLOOR + 2, Course.FLOOR + 5, 3, 3);
        double[] low = {9};
        double[] told = {9};
        goes(h, TALL, START.east(10), body -> {
            low[0] = Math.min(low[0], body.getBbHeight());
            for (int i = 0; i < body.way().segments().size(); i++) {
                told[0] = Math.min(told[0], body.way().clearance(i));
            }
        }, body -> {
            h.assertTrue(Math.abs(low[0] - 1) < 0.01 && Math.abs(told[0] - 1) < 0.01, "height under the roof " + low[0] + ", told " + told[0]);
            h.assertTrue(body.getBbHeight() == 4, "did not stand up again: " + body.getBbHeight());
        });
    }

    /** A body with no lower posture has to be told there is no way. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void stiffBodyStaysOut(GameTestHelper h) {
        floor(h, 2, 14, 3, 3);
        fill(h, 6, 9, Course.FLOOR + 3, Course.FLOOR + 5, 3, 3);
        World stiff = new World(h.getLevel(), MovementProfile.PLAYER.sized(0.8F, 4));
        h.assertTrue(Navigator.start(stiff, h.absolutePos(START), h.absolutePos(START.east(10))).refused() != null, "four blocks under a roof of two");
        h.assertTrue(Course.refusal(h, START, START.east(10)) == null, "a player goes there");
        h.succeed();
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void goesByWallAndCeiling(GameTestHelper h) {
        h.setBlock(START.below(), Blocks.STONE);
        fill(h, 4, 4, 5, 11, 3, 3);
        fill(h, 3, 3, 12, 12, 3, 12);
        boolean[] wall = new boolean[1];
        BlockPos end = new BlockPos(3, 11, 12);
        goes(h, CLIMBER, end, body -> wall[0] |= body.keys() != null && body.keys().clings() && body.keys().grip().support() == Direction.EAST, body -> {
            h.assertTrue(wall[0], "no wall on its way");
            h.assertTrue(body.keys() != null && body.keys().clings() && body.keys().grip().support() == Direction.UP, "let go of the ceiling");
        });
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void climbsOverTheLipOfALadder(GameTestHelper h) {
        floor(h, 3, 3, 3, 5);
        for (int y = 5; y < 11; y++) {
            h.setBlock(new BlockPos(3, y, 6), Blocks.STONE);
            h.setBlock(new BlockPos(3, y, 5), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.NORTH));
        }
        goes(h, CLIMBER, new BlockPos(3, 11, 6), body -> { }, body -> h.assertTrue(body.keys() == null, "still on the ladder"));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void climbsIntoAHighSlot(GameTestHelper h) {
        floor(h, 3, 3, 3, 3);
        fill(h, 3, 3, 5, 9, 4, 9);
        fill(h, 3, 3, 11, 11, 4, 7);
        goes(h, CLIMBER, new BlockPos(3, 10, 9), body -> { }, body -> { });
    }

    /** A tower of 7 by 7: a ladder in the corner goes through the upper floor and on to the roof, with walls on two sides of it. */
    private static final BlockPos TOWER = new BlockPos(4, Course.FLOOR, 4);

    private static BlockPos tower(GameTestHelper h) {
        int x = TOWER.getX(), y = TOWER.getY(), z = TOWER.getZ();
        fill(h, x, x + 6, y, y + 12, z, z + 6);
        for (int[] storey : new int[][]{{1, 5}, {7, 10}, {12, 12}}) {
            for (BlockPos p : BlockPos.betweenClosed(x + 1, y + storey[0], z + 1, x + 5, y + storey[1], z + 5)) {
                h.setBlock(p.immutable(), Blocks.AIR);
            }
        }
        for (int i = 1; i <= 11; i++) {
            h.setBlock(new BlockPos(x + 5, y + i, z + 1), Blocks.LADDER.defaultBlockState().setValue(LadderBlock.FACING, Direction.WEST));
        }
        return TOWER.above();
    }

    private static void inTheTower(GameTestHelper h, BlockPos from, BlockPos to) {
        BlockPos ground = tower(h);
        TestBody body = body(h, CLIMBER, ground.offset(from));
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(ground.offset(to))));
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still on its way at " + h.relativeVec(body.position()));
            h.assertTrue(body.outcome.ok(), body.outcome.message());
            h.assertTrue(body.keys() == null && body.onGround(), "holds on to something");
            h.assertTrue(body.blockPosition().equals(h.absolutePos(ground.offset(to))), "ended at " + h.relativeVec(body.position()));
            body.discard();
        });
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void getsOffALadderOntoTheFloorBesideIt(GameTestHelper h) {
        inTheTower(h, new BlockPos(2, 0, 4), new BlockPos(5, 6, 2));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void getsOffALadderOntoTheFloorBehindIt(GameTestHelper h) {
        inTheTower(h, new BlockPos(2, 0, 4), new BlockPos(4, 6, 1));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void getsOffALadderOntoTheRoof(GameTestHelper h) {
        inTheTower(h, new BlockPos(2, 0, 4), new BlockPos(5, 11, 2));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void getsOntoALadderFromTheSideAndDown(GameTestHelper h) {
        inTheTower(h, new BlockPos(5, 6, 2), new BlockPos(2, 0, 4));
    }

    /** Walls cost it time, and the model knows how much. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void foreseesTheTimeOnAWall(GameTestHelper h) {
        h.setBlock(START.below(), Blocks.STONE);
        fill(h, 4, 4, 5, 13, 3, 12);
        int[] ticks = new int[1];
        goes(h, CLIMBER, new BlockPos(3, 11, 11), body -> ticks[0]++, body -> h.assertTrue(
                Math.abs(ticks[0] - body.way().foreseenTicks()) <= MODEL_ERROR, ticks[0] + " ticks, foreseen " + body.way().foreseenTicks()));
    }

    /** A piece of the wall goes while the body is on it: it goes round the hole. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void goesRoundAHoleInTheWall(GameTestHelper h) {
        h.setBlock(START.below(), Blocks.STONE);
        fill(h, 4, 4, 5, 13, 1, 8);
        boolean[] cut = new boolean[1];
        goes(h, CLIMBER, new BlockPos(3, 12, 3), body -> {
            if (!cut[0] && h.relativeVec(body.position()).y > 6) {
                cut[0] = true;
                for (int z = 2; z <= 4; z++) {
                    h.setBlock(new BlockPos(4, 9, z), Blocks.AIR);
                }
            }
        }, body -> h.assertTrue(cut[0] && !body.way().dropped().isEmpty(), "the hole changed nothing"));
    }

    /** Sent elsewhere on the run again and again, it never stands. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void turnsToANewTargetOnTheRun(GameTestHelper h) {
        floor(h, 1, 24, 1, 24);
        BlockPos[] places = {START.offset(16, 0, 0), START.offset(16, 0, 16), START.offset(0, 0, 16), START.offset(10, 0, 8)};
        int[] stood = new int[2];
        int[] next = {1};
        Vec3[] last = {Vec3.ZERO};
        TestBody body = body(h, TALL, START);
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(places[0])));
        h.onEachTick(() -> {
            if (body.way() == null || body.outcome != null) {
                return;
            }
            stood[0] = body.position().distanceTo(last[0]) < 0.05 ? stood[0] + 1 : 0;
            last[0] = body.position();
            if (next[0] > 1) {
                stood[1] = Math.max(stood[1], stood[0]);
            }
            if (next[0] < places.length && body.position().distanceTo(Vec3.atBottomCenterOf(body.way().target())) < 6
                    && body.way().aim(body, h.absolutePos(places[next[0]]))) {
                next[0]++;
            }
        });
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still running");
            h.assertTrue(body.outcome.ok() && body.blockPosition().equals(h.absolutePos(places[3])), body.outcome.message());
            h.assertTrue(stood[1] <= 1, "stood for " + stood[1] + " ticks");
            body.discard();
        });
    }

    /** No way to the new place: it says so and goes on to the old one. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void keepsTheOldTargetWhenTheNewOneIsOutOfReach(GameTestHelper h) {
        floor(h, 1, 20, 2, 4);
        h.setBlock(new BlockPos(10, Course.FLOOR, 24), Blocks.STONE);
        boolean[] asked = new boolean[1];
        goes(h, TALL, START.east(15), body -> asked[0] |= !asked[0] && body.way().aim(body, h.absolutePos(new BlockPos(10, Course.FLOOR + 1, 24))),
                body -> h.assertTrue(asked[0] && body.way().refusal() != null, "nothing refused"));
    }

    /** Off the line after a diagonal, the shoulder meets a post beside the next straight run. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void slipsPastAPostBesideTheLine(GameTestHelper h) {
        floor(h, 1, 16, 1, 12);
        for (int x = 7; x <= 14; x += 1) {
            fill(h, x, x, 5, 8, 6, 6);
            fill(h, x, x, 5, 8, 8, 8);
        }
        int[] stood = new int[2];
        Vec3[] last = {Vec3.ZERO};
        goes(h, TALL, new BlockPos(15, Course.FLOOR + 1, 7), body -> {
            stood[0] = body.position().distanceTo(last[0]) < 0.02 ? stood[0] + 1 : 0;
            stood[1] = Math.max(stood[1], stood[0]);
            last[0] = body.position();
        }, body -> h.assertTrue(stood[1] <= 5, "hung on a corner for " + stood[1] + " ticks"));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void jumpsOnTheRunOnlyWhenAsked(GameTestHelper h) {
        floor(h, 1, 27, 2, 4);
        int[] air = new int[1];
        goes(h, MovementProfile.PLAYER.sprintJumping(true), START.east(22), body -> air[0] += body.onGround() ? 0 : 1, body -> {
            h.assertTrue(air[0] > 20, "ran all the way");
            Navigator.Start plain = Navigator.start(new World(h.getLevel()), h.absolutePos(START), h.absolutePos(START.east(22)));
            h.assertTrue(body.way().foreseenTicks() < plain.navigator().foreseenTicks() - 5, "no sooner by jumps");
        });
    }

    /** With the flag off the memory of roads is neither read nor added to. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void roadsAreOffByTheFlag(GameTestHelper h) {
        floor(h, 1, 14, 2, 4);
        Roads kept = new Roads();
        Roads unused = new Roads();
        TestBody walker = body(h, MovementProfile.PLAYER, START);
        TestBody other = body(h, MovementProfile.PLAYER.usingRoads(false), START.south());
        h.runAfterDelay(SETTLE, () -> {
            walker.walkTo(h.absolutePos(START.east(9)), kept, true);
            other.walkTo(h.absolutePos(START.offset(9, 0, 1)), unused, true);
        });
        h.succeedWhen(() -> {
            h.assertTrue(walker.outcome != null && other.outcome != null, "still walking");
            h.assertTrue(walker.outcome.ok() && other.outcome.ok(), "did not get there");
            h.assertTrue(kept.all().size() == 1 && unused.all().isEmpty(), "roads kept: " + kept.all().size() + " and " + unused.all().size());
            walker.discard();
            other.discard();
        });
    }

    /** A move one sort of body failed at is still open to another. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void failuresBelongToOneSortOfBody(GameTestHelper h) {
        floor(h, 1, 10, 3, 3);
        BlockPos from = h.absolutePos(START);
        BlockPos to = h.absolutePos(START.east(6));
        Planner.Failed.add(h.getLevel(), TALL, h.absolutePos(START.east(2)), h.absolutePos(START.east(3)));
        Navigator.Start tall = Navigator.start(new World(h.getLevel(), TALL), from, to);
        h.assertTrue(tall.navigator() == null || tall.navigator().segments().size() > 1, "goes over the failed move");
        h.assertTrue(Navigator.start(new World(h.getLevel()), from, to).navigator().segments().size() == 1, "a player is kept from it, too");
        h.succeed();
    }

    /** The target is in the air, or on a place too small for this body: the ledge beside it is where to go. */
    @GameTest(template = YARD)
    public static void findsAFootholdBesideTheTarget(GameTestHelper h) {
        h.setBlock(new BlockPos(10, 6, 11), Blocks.STONE);
        BlockPos place = new World(h.getLevel(), CLIMBER).foothold(h.absolutePos(new BlockPos(10, 7, 10)));
        h.assertTrue(h.absolutePos(new BlockPos(10, 7, 11)).equals(place), "no foothold on the ledge: " + place);
        h.assertTrue(new World(h.getLevel(), CLIMBER).foothold(h.absolutePos(new BlockPos(20, 14, 20))) == null, "a foothold in the air");
        h.succeed();
    }

    /** A wall with one door in it, two high, over a floor on both sides. The gap may be passed on foot only. */
    private static void doorInAWall(GameTestHelper h, Direction facing, net.minecraft.world.level.block.state.properties.DoorHingeSide hinge, boolean open) {
        floor(h, 1, 14, 1, 7);
        fill(h, 7, 7, Course.FLOOR + 1, Course.FLOOR + 6, 1, 7);
        var door = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.FACING, facing)
                .setValue(net.minecraft.world.level.block.DoorBlock.HINGE, hinge).setValue(net.minecraft.world.level.block.DoorBlock.OPEN, open);
        h.setBlock(new BlockPos(7, Course.FLOOR + 1, 3), door);
        h.setBlock(new BlockPos(7, Course.FLOOR + 2, 3), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
    }

    /** The panel leaves a wide body a hundredth of a block: it lines up on the run and is through without a halt. */
    private static void throughTheDoor(GameTestHelper h, Direction facing, net.minecraft.world.level.block.state.properties.DoorHingeSide hinge, boolean open) {
        doorInAWall(h, facing, hinge, open);
        goes(h, TALL, START.east(9), body -> { }, body -> h.assertTrue(body.outcome.message().contains("arrived")
                && body.way().foreseenTicks() < 9 / 0.27 + 14, "held up at the door: " + body.way().foreseenTicks()));
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void wideBodyOpensADoor(GameTestHelper h) {
        throughTheDoor(h, Direction.EAST, net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT, false);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void wideBodyOpensADoorHungTheOtherWay(GameTestHelper h) {
        throughTheDoor(h, Direction.WEST, net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT, false);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void wideBodyPassesAnOpenDoor(GameTestHelper h) {
        throughTheDoor(h, Direction.EAST, net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT, true);
    }

    /** One that could go over the wall as well. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void climberTakesTheDoor(GameTestHelper h) {
        doorInAWall(h, Direction.EAST, net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT, false);
        boolean[] held = new boolean[1];
        goes(h, CLIMBER, START.east(9), body -> held[0] |= body.keys() != null && body.keys().clings(),
                body -> h.assertFalse(held[0], "went over the wall"));
    }

    /** From beside the door and off to the side behind it: a turn right before and right after the panel. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void wideBodyTurnsAtTheDoor(GameTestHelper h) {
        doorInAWall(h, Direction.EAST, net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT, false);
        fill(h, 5, 5, Course.FLOOR + 1, Course.FLOOR + 6, 1, 5);
        fill(h, 9, 9, Course.FLOOR + 1, Course.FLOOR + 6, 1, 5);
        goes(h, TALL, new BlockPos(8, Course.FLOOR + 1, 6), body -> { }, body -> { });
    }

    /** The one it goes after may stop in the doorway. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void wideBodyComesIntoTheDoorway(GameTestHelper h) {
        doorInAWall(h, Direction.EAST, net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT, true);
        goes(h, TALL, new BlockPos(7, Course.FLOOR + 1, 3), body -> { }, body -> { });
    }

    private static final double SECOND = 2.25;
    private static final double THIRD = 3.25;
    /** A player's jump and two stronger ones. */
    private static final MovementProfile LEAPER = MovementProfile.PLAYER.dropping(8)
            .jumping(java.util.List.of(MovementProfile.PLAYER.jumpHeight(), SECOND, THIRD), 6);

    /** Goes there and must have got so high over the ground it took off from, to a tenth of a block. */
    private static void leaps(GameTestHelper h, MovementProfile profile, BlockPos to, double height) {
        double[] highest = {0};
        int[] ticks = {0};
        goes(h, profile, to, body -> {
            ticks[0]++;
            highest[0] = Math.max(highest[0], h.relativeVec(body.position()).y - Course.FLOOR - 1);
        }, body -> {
            h.assertTrue(Math.abs(ticks[0] - body.way().foreseenTicks()) <= MODEL_ERROR, "took " + ticks[0] + ", foreseen " + body.way().foreseenTicks());
            h.assertTrue(Math.abs(highest[0] - height) < 0.1, "got " + highest[0] + " high, not " + height);
        });
    }

    private static void ledge(GameTestHelper h, int rise) {
        floor(h, 1, 7, 2, 4);
        fill(h, 8, 13, Course.FLOOR, Course.FLOOR + rise, 2, 4);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void weakestJumpForOneBlock(GameTestHelper h) {
        ledge(h, 1);
        leaps(h, LEAPER, START.offset(8, 1, 0), MovementProfile.PLAYER.jumpHeight());
    }

    /** Holding on to walls is no reason to crawl up a step. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void climberJumpsALowLedge(GameTestHelper h) {
        ledge(h, 1);
        leaps(h, LEAPER.sized(0.8F, 4, 0.85F).clinging(true, true), START.offset(8, 1, 0), MovementProfile.PLAYER.jumpHeight());
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void strongerJumpForTwoBlocks(GameTestHelper h) {
        ledge(h, 2);
        leaps(h, LEAPER, START.offset(8, 2, 0), SECOND);
    }

    @GameTest(template = YARD, timeoutTicks = 200)
    public static void strongestJumpForThreeBlocks(GameTestHelper h) {
        ledge(h, 3);
        leaps(h, LEAPER, START.offset(8, 3, 0), THIRD);
    }

    /** Six blocks across are out of a player's reach on one level. */
    @GameTest(template = YARD, timeoutTicks = 200)
    public static void strongerJumpForAWideGap(GameTestHelper h) {
        floor(h, 1, 7, 3, 3);
        floor(h, 14, 18, 3, 3);
        double[] highest = {0};
        goes(h, LEAPER, START.east(13), body -> highest[0] = Math.max(highest[0], h.relativeVec(body.position()).y - Course.FLOOR - 1),
                body -> h.assertTrue(highest[0] > MovementProfile.PLAYER.jumpHeight() + 0.5, "crossed by a jump " + highest[0] + " high"));
    }

    private static void staysBelow(GameTestHelper h, MovementProfile profile, int rise) {
        ledge(h, rise);
        TestBody body = body(h, profile, START);
        h.runAfterDelay(SETTLE, () -> body.walkTo(h.absolutePos(START.offset(8, rise, 0))));
        h.succeedWhen(() -> {
            h.assertTrue(body.outcome != null, "still looking");
            h.assertFalse(body.outcome.ok(), "got up " + rise + " blocks");
            body.discard();
        });
    }

    @GameTest(template = YARD, timeoutTicks = 300)
    public static void noJumpForFourBlocks(GameTestHelper h) {
        staysBelow(h, LEAPER, 4);
    }

    @GameTest(template = YARD, timeoutTicks = 300)
    public static void playerStillJumpsOneBlockOnly(GameTestHelper h) {
        staysBelow(h, MovementProfile.PLAYER, 2);
    }

    /** A roof over the run takes the height off the jump, and there is no other way up. */
    @GameTest(template = YARD, timeoutTicks = 300)
    public static void noStrongJumpUnderARoof(GameTestHelper h) {
        fill(h, 1, 9, Course.FLOOR + 3, Course.FLOOR + 3, 2, 4);
        staysBelow(h, LEAPER, 2);
    }
}
