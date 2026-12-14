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
        WALK, DIAGONAL, ASCEND, DESCEND, JUMP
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

    /** The moves a body standing at this cell can make. */
    List<Step> moves(BlockPos at) {
        List<Step> moves = new ArrayList<>();
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(d);
            if (!world.loaded(next)) {
                continue;
            }
            if (world.standable(next)) {
                moves.add(new Step(next, Kind.WALK, SPRINT_BLOCK));
            } else if (world.standable(next.above()) && world.open(at.getX(), at.getY() + 2, at.getZ())) {
                moves.add(new Step(next.above(), Kind.ASCEND, ASCEND_TICKS));
            } else if (open(next, 0, 2)) {
                // Off the edge: down to the first ground within reach, or a gap to jump.
                boolean dropped = false;
                for (int down = 1; down <= MOST_FALL; down++) {
                    BlockPos land = next.below(down);
                    if (world.standable(land)) {
                        moves.add(new Step(land, Kind.DESCEND, SPRINT_BLOCK + fallTicks(down)));
                        dropped = true;
                        break;
                    }
                    if (!world.open(land.getX(), land.getY(), land.getZ())) {
                        break;
                    }
                }
                if (!dropped) {
                    jumpsOver(at, d, moves);
                }
            }
        }
        // Diagonals, when both corners are clear for the whole body.
        Direction[] around = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        for (int i = 0; i < 4; i++) {
            Direction a = around[i];
            Direction b = around[(i + 1) % 4];
            BlockPos next = at.relative(a).relative(b);
            if (world.loaded(next) && world.standable(next) && open(at.relative(a), 0, 1) && open(at.relative(b), 0, 1)) {
                moves.add(new Step(next, Kind.DIAGONAL, DIAGONAL_BLOCK));
            }
        }
        return moves;
    }

    private boolean open(BlockPos pos, int from, int to) {
        for (int dy = from; dy <= to; dy++) {
            if (!world.open(pos.getX(), pos.getY() + dy, pos.getZ())) {
                return false;
            }
        }
        return true;
    }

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

    /** Jumps across a gap of 1 to 3 cells in this direction, onto ground level, a block lower or a block higher. */
    private void jumpsOver(BlockPos at, Direction d, List<Step> moves) {
        for (int gap = 1; gap <= MOST_GAP; gap++) {
            BlockPos over = at.relative(d, gap);
            // The air the jump goes through: the gap's cells from the feet to above the head at the top of the arc.
            if (!open(over, 0, 2)) {
                return;
            }
            for (int dy : new int[]{0, -1, 1}) {
                BlockPos land = at.relative(d, gap + 1).above(dy);
                if (!world.loaded(land) || !world.standable(land) || dy == 1 && !open(over, 0, 3)) {
                    continue;
                }
                double ticks = jump(at, d, gap + 1, dy);
                if (ticks > 0) {
                    moves.add(new Step(land, Kind.JUMP, ticks));
                    return;
                }
            }
        }
    }

    /**
     * Tries the jump in the model on the real blocks: sprinting from the cell behind when there is one to run from,
     * jumping on the last tick on the ground. The ticks it takes, or 0 when it does not land on the cell.
     */
    double jump(BlockPos at, Direction d, int distance, int dy) {
        long key = at.asLong() * 31 + d.ordinal() * 7L + distance * 3L + dy;
        Double known = jumps.get(key);
        if (known != null) {
            return known;
        }
        BlockPos back = at.relative(d.getOpposite());
        boolean runUp = world.standable(back);
        BlockPos start = runUp ? back : at;
        Physics.State s = Physics.State.standing(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
        float yaw = yaw(d);
        BlockPos land = at.relative(d, distance).above(dy);
        double ticks = 0;
        boolean left = false;
        for (int t = 0; t < JUMP_TICKS; t++) {
            Input keys = Input.sprint(yaw);
            if (s.onGround && leavesGround(s, keys, world)) {
                keys = keys.jumping();
            }
            Physics.step(s, keys, world);
            if (!s.onGround) {
                left = true;
            } else if (left) {
                boolean onIt = Math.abs(s.y - land.getY()) < 1.0E-3 && Mth.floor(s.x) == land.getX() && Mth.floor(s.z) == land.getZ()
                        || Math.abs(s.y - land.getY()) < 1.0E-3 && overlaps(s, land);
                ticks = onIt ? t + 1 : 0;
                break;
            }
            if (s.horizontalCollision) {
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
