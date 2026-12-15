package dev.aiassist.nav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;

/**
 * Finds the quickest way for a body from one standing cell to another, as a player would go: walking (straight or
 * diagonally), stepping up a block with a jump, walking off a ledge of up to three blocks, and jumping gaps of up to
 * three blocks with a run. Every move is costed in game ticks, and every jump is tried in the physics model on the
 * real blocks first, so the plan holds only moves the body can make.
 */
public final class Planner {
    /** The kinds of move between two standing cells. */
    public enum Kind {
        WALK, DIAGONAL, ASCEND, DESCEND, JUMP,
        /** Swimming from water cell to water cell, or into water from the bank. */
        SWIM,
        /** Climbing out of water onto the bank. */
        EXIT
    }

    /** One move: to this standing cell, by this kind, in about this many ticks. */
    public record Step(BlockPos to, Kind kind, double ticks) {
    }

    public record Plan(List<Step> steps, boolean complete, int searched) {
    }

    /** Ticks to sprint one block at full speed (0.2806 blocks a tick). */
    static final double SPRINT_BLOCK = 1 / 0.2806;
    private static final double DIAGONAL_BLOCK = SPRINT_BLOCK * Math.sqrt(2);
    /** A step up costs the jump's airtime about. */
    private static final double ASCEND_TICKS = 8;
    /** Highest drop it walks off. */
    public static final int MOST_FALL = 3;
    /** Widest gap it jumps. */
    public static final int MOST_GAP = 3;
    /** Searching stops after this many cells, keeping the way to the nearest one reached. */
    private static final int MOST_SEARCHED = 30_000;
    /** The heuristic's ticks per block: a little under a running jump's, so it never overestimates. */
    private static final double HEURISTIC = 2.8;
    private static final int JUMP_TICKS = 40;

    private final World world;
    private final Map<Long, Double> jumps = new HashMap<>();

    public Planner(World world) {
        this.world = world;
    }

    private record Node(BlockPos pos, double cost, double estimate) {
    }

    /**
     * Moves the body tried and failed lately, kept a while per world and left out of every way looked for meanwhile,
     * so a new way does not run into the same failure again (the place may change: a block broken, water drained).
     */
    public static final class Failed {
        /** How long a failed move stays out: five minutes of game time. */
        static final long KEEP = 6000;
        private static final Map<net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>, Map<Long, Long>> FAILED = new java.util.concurrent.ConcurrentHashMap<>();

        private Failed() {
        }

        private static long key(BlockPos from, BlockPos to) {
            return from.asLong() * 31 + to.asLong();
        }

        public static void add(net.minecraft.world.level.Level level, BlockPos from, BlockPos to) {
            FAILED.computeIfAbsent(level.dimension(), k -> new java.util.concurrent.ConcurrentHashMap<>()).put(key(from, to), level.getGameTime() + KEEP);
        }

        public static boolean has(net.minecraft.world.level.Level level, BlockPos from, BlockPos to) {
            Map<Long, Long> failed = FAILED.get(level.dimension());
            if (failed == null || failed.isEmpty()) {
                return false;
            }
            Long until = failed.get(key(from, to));
            if (until == null) {
                return false;
            }
            if (until < level.getGameTime()) {
                failed.remove(key(from, to));
                return false;
            }
            return true;
        }
    }

    public Plan plan(BlockPos from, BlockPos to) {
        Map<BlockPos, Double> best = new HashMap<>();
        Map<BlockPos, Step> came = new HashMap<>();
        Map<BlockPos, BlockPos> parent = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.estimate, b.estimate));
        best.put(from, 0.0);
        open.add(new Node(from, 0, h(from, to)));
        BlockPos nearest = from;
        double nearestH = h(from, to);
        int searched = 0;
        while (!open.isEmpty() && searched < MOST_SEARCHED) {
            Node node = open.poll();
            if (node.cost > best.getOrDefault(node.pos, Double.MAX_VALUE)) {
                continue;
            }
            searched++;
            if (node.pos.equals(to)) {
                return new Plan(back(to, came, parent), true, searched);
            }
            double nh = h(node.pos, to);
            if (nh < nearestH) {
                nearestH = nh;
                nearest = node.pos;
            }
            for (Step step : moves(node.pos)) {
                if (Failed.has(world.level(), node.pos, step.to())) {
                    continue;
                }
                double cost = node.cost + step.ticks();
                if (cost < best.getOrDefault(step.to(), Double.MAX_VALUE)) {
                    best.put(step.to(), cost);
                    came.put(step.to(), step);
                    parent.put(step.to(), node.pos);
                    open.add(new Node(step.to(), cost, cost + h(step.to(), to)));
                }
            }
        }
        return new Plan(back(nearest, came, parent), false, searched);
    }

    private static double h(BlockPos a, BlockPos b) {
        return Math.sqrt(a.distSqr(b)) * HEURISTIC;
    }

    private static List<Step> back(BlockPos end, Map<BlockPos, Step> came, Map<BlockPos, BlockPos> parent) {
        List<Step> steps = new ArrayList<>();
        for (BlockPos at = end; came.containsKey(at); at = parent.get(at)) {
            steps.add(came.get(at));
        }
        Collections.reverse(steps);
        return steps;
    }

    /**
     * Ticks to swim one block, as measured: 9 on still water in tests, 12 on average on the island's ponds (4 to 34 as the
     * body bobs and the water flows). The model has no water.
     */
    static final double SWIM_BLOCK = 12;
    /**
     * Ticks to swim one block with a block right over the water's surface (leaves, a bridge): the head bumps it and
     * the body cannot float up, as measured (21 to 61, 45 on average on the island).
     */
    static final double SWIM_LOW = 45;
    /** Ticks to come to the middle of the water cell once in it, as measured: none, the drive counts it done on the way down. */
    static final double SWIM_SETTLE = 0;
    /** Ticks to climb out onto the bank, as measured (8 to 34, 20 on average). */
    static final double EXIT_TICKS = 20;

    /** The moves from a water cell: on through the water, or out onto a bank no higher than a jump from it. */
    private List<Step> swims(BlockPos at) {
        List<Step> moves = new ArrayList<>();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(d);
            if (!world.loaded(next)) {
                continue;
            }
            for (int dy = 1; dy >= -1; dy--) {
                BlockPos cell = next.above(dy);
                if (world.swimmable(cell) && (dy <= 0 || world.swimmable(at.above()))) {
                    moves.add(new Step(cell, Kind.SWIM, world.open(cell.getX(), cell.getY() + 2, cell.getZ()) ? SWIM_BLOCK : SWIM_LOW));
                    break;
                }
                if (world.standable(cell) && world.floor(cell) - at.getY() <= 1.2 && world.open(at.getX(), at.getY() + 2, at.getZ())) {
                    moves.add(new Step(cell, Kind.EXIT, EXIT_TICKS));
                    break;
                }
            }
        }
        return moves;
    }

    /** The moves a body standing at this cell can make, judged by the heights it stands on, not just the cells. */
    List<Step> moves(BlockPos at) {
        if (world.swimmable(at)) {
            return swims(at);
        }
        List<Step> moves = new ArrayList<>();
        double here = world.floor(at);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(d);
            if (!world.loaded(next)) {
                continue;
            }
            BlockPos land = landing(at, next);
            if (land != null) {
                double rise = world.floor(land) - here;
                if (rise <= Physics.STEP && rise >= -Physics.STEP) {
                    moves.add(new Step(land, Kind.WALK, SPRINT_BLOCK));
                } else if (rise > Physics.STEP) {
                    double ticks = world.open(at.getX(), at.getY() + 2, at.getZ()) ? leap(at, land, false) : 0;
                    if (ticks > 0) {
                        moves.add(new Step(land, Kind.ASCEND, ticks));
                    }
                } else if (rise >= -(MOST_FALL + 0.5)) {
                    moves.add(new Step(land, Kind.DESCEND, SPRINT_BLOCK + fallTicks((int) Math.ceil(-rise))));
                }
            } else if (water(next) != null) {
                double ticks = enter(at, water(next));
                if (ticks > 0) {
                    moves.add(new Step(water(next), Kind.SWIM, ticks + SWIM_SETTLE));
                }
            } else if (open(next, 0, 2)) {
                jumpsOver(at, d, moves);
            }
        }
        // Diagonals on about level ground, when both corners are clear for the whole body.
        Direction[] around = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        for (int i = 0; i < 4; i++) {
            Direction a = around[i];
            Direction b = around[(i + 1) % 4];
            BlockPos next = at.relative(a).relative(b);
            if (world.loaded(next) && world.standable(next) && Math.abs(world.floor(next) - here) <= Physics.STEP
                    && open(at.relative(a), 0, 1) && open(at.relative(b), 0, 1)) {
                moves.add(new Step(next, Kind.DIAGONAL, DIAGONAL_BLOCK));
            }
        }
        return moves;
    }

    /**
     * Where a body going from one cell into the next column ends up standing: the highest standing cell in that column
     * from a block up to the farthest drop, with open air between (no ceiling in the way of the body).
     */
    private BlockPos landing(BlockPos at, BlockPos next) {
        BlockPos up = next.above();
        if (world.standable(up) && world.open(next.getX(), next.getY() + 2, next.getZ())) {
            return up;
        }
        for (int down = 0; down <= MOST_FALL + 1; down++) {
            BlockPos cell = next.below(down);
            if (world.standable(cell)) {
                return cell;
            }
            if (!world.open(cell.getX(), cell.getY(), cell.getZ()) || down == 0 && !world.open(next.getX(), next.getY() + 1, next.getZ())) {
                return null;
            }
        }
        return null;
    }

    private boolean open(BlockPos pos, int from, int to) {
        for (int dy = from; dy <= to; dy++) {
            if (!world.open(pos.getX(), pos.getY() + dy, pos.getZ())) {
                return false;
            }
        }
        return true;
    }

    /**
     * The water cell a body walking off into this column comes to swim in, if the column holds water within a drop:
     * the body goes in at its standing height, so the column needs room for its head there too.
     */
    private BlockPos water(BlockPos next) {
        if (!world.open(next.getX(), next.getY() + 1, next.getZ())) {
            return null;
        }
        for (int down = 0; down <= MOST_FALL; down++) {
            BlockPos cell = next.below(down);
            if (world.swimmable(cell)) {
                return cell;
            }
            if (!world.open(cell.getX(), cell.getY(), cell.getZ())) {
                return null;
            }
        }
        return null;
    }

    /** Most ticks a walk into water may take in the model. */
    private static final int ENTER_TICKS = 30;

    /**
     * Tries the walk off the bank into the water in the model on the real blocks, as the jumps are tried: the ticks
     * until the body is over the water cell and down in it, or 0 when something stops it (a block at the head's
     * height, a lip it cannot walk over).
     */
    double enter(BlockPos at, BlockPos water) {
        long key = at.asLong() * 31 + water.asLong() * 7 + 2;
        Double known = jumps.get(key);
        if (known != null) {
            return known;
        }
        float yaw = yaw(water.getX() - at.getX(), water.getZ() - at.getZ());
        Physics.State s = Physics.State.standing(at.getX() + 0.5, world.floor(at), at.getZ() + 0.5);
        double ticks = 0;
        for (int t = 0; t < ENTER_TICKS; t++) {
            Physics.step(s, Input.walk(yaw), world);
            if (Mth.floor(s.x) == water.getX() && Mth.floor(s.z) == water.getZ() && s.y < water.getY() + WATER_TOP) {
                ticks = t + 1;
                break;
            }
        }
        jumps.put(key, ticks);
        return ticks;
    }

    /** A water source's top, about: a body below it is in the water. */
    private static final double WATER_TOP = 0.9;

    /** Ticks to fall this many blocks: the same gravity as the model. */
    static double fallTicks(int blocks) {
        double y = 0;
        double v = 0;
        int t = 0;
        while (y > -blocks && t < 100) {
            v = (v - Physics.GRAVITY) * Physics.DRAG_Y;
            y += v;
            t++;
        }
        return t;
    }

    /** Jumps across a gap of 1 to 3 cells in this direction, onto any ground the jump reaches (tried in the model). */
    private void jumpsOver(BlockPos at, Direction d, List<Step> moves) {
        for (int gap = 1; gap <= MOST_GAP; gap++) {
            BlockPos over = at.relative(d, gap);
            // The air the jump goes through: the gap's cells from the feet to above the head at the top of the arc.
            if (!open(over, 0, 2)) {
                return;
            }
            for (int dy : new int[]{0, -1, 1, -2}) {
                BlockPos land = at.relative(d, gap + 1).above(dy);
                if (!world.loaded(land) || !world.standable(land)) {
                    continue;
                }
                double ticks = leap(at, land, true);
                if (ticks > 0) {
                    moves.add(new Step(land, Kind.JUMP, ticks));
                    return;
                }
            }
        }
    }

    /**
     * Tries a jump in the model on the real blocks: up onto a higher cell from a standstill (walking), or across a gap
     * with a run (sprinting from the cell behind when there is one), jumping on the last tick on the ground. The ticks
     * it takes, or 0 when the body does not come to stand in the cell.
     */
    double leap(BlockPos at, BlockPos land, boolean run) {
        long key = at.asLong() * 31 + land.asLong() * 7 + (run ? 1 : 0);
        Double known = jumps.get(key);
        if (known != null) {
            return known;
        }
        double dx = land.getX() - at.getX();
        double dz = land.getZ() - at.getZ();
        float yaw = yaw(dx, dz);
        BlockPos start = at;
        if (run) {
            Direction back = Direction.getNearest(-dx, 0, -dz);
            if (world.standable(at.relative(back)) && Math.abs(world.floor(at.relative(back)) - world.floor(at)) <= Physics.STEP) {
                start = at.relative(back);
            }
        }
        Physics.State s = Physics.State.standing(start.getX() + 0.5, world.floor(start), start.getZ() + 0.5);
        double ticks = 0;
        boolean left = false;
        for (int t = 0; t < JUMP_TICKS; t++) {
            Input keys = run ? Input.sprint(yaw) : Input.walk(yaw);
            if (s.onGround && (!run || leavesGround(s, keys, world))) {
                keys = keys.jumping();
            }
            Physics.step(s, keys, world);
            if (!s.onGround) {
                left = true;
            } else if (left) {
                // The first landing tells: in the cell, or short of it (back where it was, or lower).
                boolean there = World.cellOf(s.x, s.y, s.z).getY() == land.getY() && overlaps(s, land);
                ticks = there ? t + 1 : 0;
                break;
            }
            if (run && s.horizontalCollision) {
                break;
            }
        }
        jumps.put(key, ticks);
        return ticks;
    }

    /** Whether one more tick under these keys would take the body off the ground: the last moment to jump. */
    static boolean leavesGround(Physics.State s, Input keys, Physics.Terrain terrain) {
        Physics.State next = s.copy();
        Physics.step(next, keys, terrain);
        return !next.onGround;
    }

    private static boolean overlaps(Physics.State s, BlockPos cell) {
        return s.x + Physics.HALF_WIDTH > cell.getX() && s.x - Physics.HALF_WIDTH < cell.getX() + 1
                && s.z + Physics.HALF_WIDTH > cell.getZ() && s.z - Physics.HALF_WIDTH < cell.getZ() + 1;
    }

    /** The game's facing toward a direction (0 = south). */
    public static float yaw(Direction d) {
        return switch (d) {
            case SOUTH -> 0F;
            case WEST -> 90F;
            case NORTH -> 180F;
            default -> -90F;
        };
    }

    /** The game's facing from one point toward another. */
    public static float yaw(double dx, double dz) {
        return (float) (Mth.atan2(-dx, dz) * (180.0 / Math.PI));
    }
}
