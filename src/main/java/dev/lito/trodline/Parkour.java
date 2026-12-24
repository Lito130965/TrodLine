package dev.lito.trodline;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.phys.Vec3;

/** Short sequences of player inputs for obstacles with no place to stand at the block centre. */
final class Parkour {
    private static final int MAX_FENCE = 6;
    private static final int MAX_CLIMB = 16;
    private static final int LADDER_REACH = 3;
    private static final double EDGE_BRAKING_DISTANCE = 0.55;
    private static final int MAX_CREEP_TICKS = 120;
    private static final int MAX_SETTLE_TICKS = 24;
    /** Near enough to the middle of a cell for any move that starts there. */
    private static final double CENTRED = 0.15;
    private static final int MAX_HOP_TICKS = 16;
    private static final int CLIMB_TICKS_PER_BLOCK = 10;
    /** So near the ground beside the ladder's foot it steers out, off the rungs. */
    private static final double LADDER_FOOT = 0.2;
    /** A body in the column has a hundredth of a block to spare beside the ladder, and more on the other sides. */
    private static final double LADDER_SLACK = 0.05;
    /** From the middle of a ladder's column away from its rungs: they are thick enough to stand on. */
    private static final double CLEAR_OF_RUNGS = 0.12;
    private static final int BRAKE_LOOKAHEAD = 3;
    // Outside a quarter-block post but still over the supporting block with room to brake.
    private static final double SIDE = 0.58;
    private static final double CORNER_OFFSET = 0.45;
    /** Beside the wall's corner, from the takeoff cell's middle: as far out as the body still finds ground, clear of the wall. */
    private static final double CORNER_OUT = 0.9;
    private static final double CORNER_CLEAR = 0.15;
    private static final int MAX_CORNER_RUN = 6;
    private static final int MAX_CORNER_FLIGHT = 24;
    // Stand on the 3/16 wide top of a ladder without pushing into the wall.
    private static final double LIP = 0.17;
    private static final double TOLERANCE = 0.04;
    private final World world;
    private final Physics.State body;
    private final List<Input> keys = new ArrayList<>();
    private final List<Vec3> path = new ArrayList<>();
    private int index;

    private Parkour(World world, Physics.State start) {
        this.world = world;
        body = start.copy();
        path.add(position(body));
    }

    private static Vec3 position(Physics.State s) {
        return new Vec3(s.x, s.y, s.z);
    }

    private static boolean fence(World w, BlockPos p) {
        return w.loaded(p) && w.level().getBlockState(p).is(BlockTags.FENCES);
    }

    static void fences(World w, BlockPos at, Direction forward, List<Planner.Step> moves) {
        BlockPos first = at.relative(forward);
        boolean post = fence(w, first);
        if (!post && !fence(w, first.above())) {
            return;
        }
        boolean raised = !post && w.solid(first.getX(), first.getY(), first.getZ());
        for (int i = 2; i <= MAX_FENCE; i++) {
            BlockPos p = at.relative(forward, i);
            if (!w.loaded(p)) {
                break;
            }
            if (raised && w.standable(p.above(2))) {
                add(w, at, p.above(2), Planner.Kind.SIDESTEP, moves);
                break;
            }
            if (w.standable(p)) {
                add(w, at, p, Planner.Kind.SIDESTEP, moves);
                break;
            }
            if (!raised && !fence(w, p) && !fence(w, p.above())) {
                break;
            }
        }
    }

    private static Direction wall(World w, BlockPos p) {
        if (!w.loaded(p)) {
            return null;
        }
        // Any mod's ladder hangs on a wall as the game's own does. Vines and scaffolding have no such side.
        var state = w.level().getBlockState(p);
        return state.is(BlockTags.CLIMBABLE) && state.hasProperty(LadderBlock.FACING) ? state.getValue(LadderBlock.FACING).getOpposite() : null;
    }

    static void ladders(World w, BlockPos at, List<Planner.Step> moves) {
        Direction support = wall(w, at.below());
        if (support != null) {
            BlockPos pillar = at.relative(support);
            for (Direction side : List.of(support.getClockWise(), support.getCounterClockWise())) {
                BlockPos around = pillar.relative(side);
                if (wall(w, around.below()) == side.getOpposite() && wall(w, around) == null) {
                    add(w, at, around, Planner.Kind.CLIMB, moves);
                } else {
                    findTop(w, at, around, side.getOpposite(), moves);
                }
            }
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            findBottom(w, at, at.relative(d), moves);
            for (int gap = 1; gap <= LADDER_REACH; gap++) {
                BlockPos p = at.relative(d, gap);
                if (wall(w, p) == d || wall(w, p.above()) == d) {
                    findTop(w, at, p, d, moves);
                    break;
                }
                if (!w.loaded(p) || w.solid(p.getX(), p.getY(), p.getZ())) {
                    break;
                }
            }
        }
    }

    private static void findTop(World w, BlockPos at, BlockPos p, Direction face, List<Planner.Step> moves) {
        if (wall(w, p) != face && wall(w, p.above()) != face) {
            return;
        }
        BlockPos top = p.above();
        while (wall(w, top) == face && top.getY() - at.getY() <= MAX_CLIMB) {
            top = top.above();
        }
        if (top.getY() - at.getY() <= MAX_CLIMB) {
            add(w, at, top, Planner.Kind.CLIMB, moves);
        }
    }

    /** Down the ladder in the next column, to the ground beside its foot. */
    private static void findBottom(World w, BlockPos at, BlockPos column, List<Planner.Step> moves) {
        BlockPos rung = column.below();
        Direction face = wall(w, rung);
        if (face == null || !w.open(column.getX(), column.getY(), column.getZ()) || !w.open(column.getX(), column.getY() + 1, column.getZ())) {
            return;
        }
        while (wall(w, rung.below()) == face && at.getY() - rung.getY() < MAX_CLIMB) {
            rung = rung.below();
        }
        for (Direction side : List.of(face.getOpposite(), face.getClockWise(), face.getCounterClockWise())) {
            BlockPos beside = rung.relative(side);
            for (int fall = 0; fall < Planner.MOST_FALL; fall++) {
                BlockPos foot = beside.below(fall);
                if (w.loaded(foot) && w.standable(foot) && at.getY() - foot.getY() > Planner.MOST_FALL) {
                    add(w, at, foot, Planner.Kind.CLIMB, moves);
                    return;
                }
            }
        }
    }

    private static Vec3 aim(World w, BlockPos p) {
        Direction face = wall(w, p.below());
        Vec3 center = Vec3.atBottomCenterOf(p);
        return face == null ? center : center.relative(face, LIP);
    }

    private static void add(World w, BlockPos at, BlockPos to, Planner.Kind kind, List<Planner.Step> moves) {
        Vec3 origin = aim(w, at);
        Physics.State s = Physics.State.standing(origin.x, w.floor(at), origin.z);
        Parkour route = plan(w, s, at, to, kind);
        if (route != null) {
            moves.add(new Planner.Step(to, kind, route.keys.size() + 1));
        }
    }

    static void corner(World w, BlockPos at, BlockPos to, List<Planner.Step> moves) {
        add(w, at, to, Planner.Kind.CORNER, moves);
    }

    static Parkour plan(World w, Physics.State s, BlockPos at, BlockPos to, Planner.Kind kind) {
        if (!s.onGround || !w.loaded(to)) {
            return null;
        }
        if (kind == Planner.Kind.CORNER) {
            return quickestCorner(w, s, at, to);
        }
        if (kind == Planner.Kind.CLIMB && to.getY() < at.getY()) {
            for (Direction d : Direction.Plane.HORIZONTAL) {
                Parkour route = new Parkour(w, s);
                if (wall(w, at.relative(d).below()) != null && route.descend(at.relative(d), to)) {
                    return route;
                }
            }
            return null;
        }
        if (kind == Planner.Kind.CLIMB) {
            Direction face = wall(w, to.below());
            if (face == null) {
                return null;
            }
            Direction from = wall(w, at.below());
            boolean corner = from != null && from.getAxis() != face.getAxis();
            for (boolean sprint : new boolean[]{false, true}) {
                Parkour route = new Parkour(w, s);
                if (route.climb(to, face, corner, sprint)) {
                    return route;
                }
            }
        } else {
            Direction forward = Direction.getNearest(to.getX() - at.getX(), 0, to.getZ() - at.getZ());
            for (Direction side : List.of(forward.getClockWise(), forward.getCounterClockWise())) {
                Parkour route = new Parkour(w, s);
                if (route.bypass(at, to, forward, side)) {
                    return route;
                }
            }
        }
        return null;
    }

    /** The shortest run that gets round, at the pace that comes to stand sooner on the far side. */
    private static Parkour quickestCorner(World w, Physics.State s, BlockPos at, BlockPos to) {
        double rise = w.floor(to) - s.y;
        if (rise > Jump.MAX_RISE || -rise > Planner.MOST_FALL - 1) {
            return null;
        }
        Vec3 from = Vec3.atBottomCenterOf(at);
        Vec3 along = new Vec3(to.getX() - at.getX(), 0, 0);
        Vec3 across = new Vec3(0, 0, to.getZ() - at.getZ());
        // The open side is the one with room for the body; the wall stands on the other.
        BlockPos side = at.offset(to.getX() - at.getX(), 0, 0);
        boolean open = w.open(side.getX(), side.getY(), side.getZ()) && w.open(side.getX(), side.getY() + 1, side.getZ());
        Vec3 out = open ? along : across;
        Vec3 in = open ? across : along;
        Vec3 clear = from.add(out.scale(CORNER_OUT)).add(in.scale(CORNER_CLEAR));
        Parkour best = null;
        // The shortest run first: every tick of a longer one is a tick more.
        for (int run = 0; run <= MAX_CORNER_RUN && best == null; run++) {
            for (boolean sprint : new boolean[]{false, true}) {
                Parkour route = new Parkour(w, s);
                if (route.round(clear, from, out, to, run, sprint) && (best == null || route.keys.size() < best.keys.size())) {
                    best = route;
                }
            }
        }
        return best;
    }

    private boolean round(Vec3 clear, Vec3 from, Vec3 out, BlockPos to, int run, boolean sprint) {
        double floor = world.floor(to);
        for (int tick = 0; tick < run; tick++) {
            if (!press(Input.walk(toward(clear, 0))) || !body.onGround) {
                return false;
            }
        }
        if (!press((sprint ? Input.sprint(toward(clear, 0)) : Input.walk(toward(clear, 0))).jumping()) || body.onGround) {
            return false;
        }
        double highest = body.y;
        for (int tick = 0; tick < MAX_CORNER_FLIGHT && !body.onGround; tick++) {
            boolean past = position(body).subtract(from).dot(out) >= 0.5 + Physics.HALF_WIDTH;
            if (!press(past ? Jump.steer(body, to) : Input.walk(toward(clear, 1)))) {
                return false;
            }
            highest = Math.max(highest, body.y);
            if (body.y < floor && body.vy < 0) {
                return false;
            }
        }
        if (!Jump.landed(body, to, floor) || highest - floor > Planner.MOST_FALL) {
            return false;
        }
        for (int tick = 0; tick < MAX_SETTLE_TICKS && !Jump.stopped(body, to); tick++) {
            if (!press(Jump.brake(body, to)) || !Jump.landed(body, to, floor)) {
                return false;
            }
        }
        return Jump.stopped(body, to);
    }

    Input next(Physics.State actual) {
        if (position(actual).distanceTo(path.get(index)) > TOLERANCE) {
            TrodLine.LOGGER.info("[nav] after {} of {} keys it is at {}, foreseen {}", index, keys.size(), actual, path.get(index));
            return Navigator.Drive.MISSED;
        }
        if (index == keys.size()) {
            return actual.onGround ? Navigator.Drive.DONE : Navigator.Drive.MISSED;
        }
        // Check the remaining landing before leaving support. While edging along a post,
        // keep enough of the path in sight to brake if a block is removed.
        Input input = keys.get(index);
        int end = actual.onGround && input.jump() ? keys.size() : Math.min(index + BRAKE_LOOKAHEAD, keys.size());
        Physics.State check = actual.copy();
        for (int i = index; i < end; i++) {
            Physics.step(check, keys.get(i), world);
            if (position(check).distanceTo(path.get(i + 1)) > TOLERANCE || !world.safeInFlight(check)) {
                return Navigator.Drive.MISSED;
            }
        }
        index++;
        return input;
    }

    private boolean press(Input in) {
        Physics.step(body, in, world);
        keys.add(in);
        path.add(position(body));
        return world.safeInFlight(body);
    }

    private float toward(Vec3 target, double lead) {
        return Planner.yaw(target.x - body.x - lead * body.vx, target.z - body.z - lead * body.vz);
    }

    private boolean climb(BlockPos to, Direction face, boolean corner, boolean sprint) {
        Vec3 target = aim(world, to);
        // Move along the top rung first. A diagonal launch from its middle hits the pillar.
        if (corner && !creep(position(body).relative(face.getOpposite(), CORNER_OFFSET))) {
            return false;
        }
        float yaw = corner ? Planner.yaw(face.getOpposite()) : toward(target, 0);
        if (!press((sprint ? Input.sprint(yaw) : Input.walk(yaw)).jumping())) {
            return false;
        }
        for (int tick = 0; tick < MAX_CLIMB * CLIMB_TICKS_PER_BLOCK; tick++) {
            if (body.onGround) {
                return Math.abs(body.y - target.y) < TOLERANCE && settle(target);
            }
            if (body.y < target.y - MAX_CLIMB || body.vy < -0.5) {
                return false;
            }
            boolean onLadder = world.ladder(body.x, body.y, body.z);
            Input in = Input.sprint(toward(target, corner ? 4 : 1));
            if (corner && tick < 2) {
                in = Input.sprint(yaw);
            }
            if (onLadder) {
                in = Input.walk(toward(target.relative(face, 0.2), 4)).jumping();
            }
            if (!press(body.y < target.y - 0.2 ? in.jumping() : in)) {
                return false;
            }
        }
        return false;
    }

    /** Off the edge into the ladder's column and down it with the keys let go: the ladder itself holds the pace. */
    private boolean descend(BlockPos column, BlockPos to) {
        double floor = world.floor(to);
        double falling = 0;
        Vec3 out = Vec3.atBottomCenterOf(to);
        Vec3 shaft = Vec3.atBottomCenterOf(column).relative(wall(world, column.below()).getOpposite(), CLEAR_OF_RUNGS);
        for (int tick = 0; tick < MAX_CLIMB * CLIMB_TICKS_PER_BLOCK; tick++) {
            boolean below = body.y - floor < LADDER_FOOT;
            Vec3 middle = below ? out : shaft;
            double left = Math.hypot(middle.x - body.x - BRAKE_LOOKAHEAD * body.vx, middle.z - body.z - BRAKE_LOOKAHEAD * body.vz);
            double before = body.y;
            // Pushing against a wall on a ladder would climb it again.
            if (!press(left < LADDER_SLACK ? Input.still(0) : Input.walk(toward(middle, BRAKE_LOOKAHEAD)))) {
                return false;
            }
            falling = body.onGround || world.ladder(body.x, body.y, body.z) ? 0 : falling + Math.max(0, before - body.y);
            if (falling > Planner.MOST_FALL) {
                return false;
            }
            if (body.onGround && below) {
                return Math.abs(body.y - floor) < TOLERANCE && settle(new Vec3(out.x, floor, out.z));
            }
        }
        return false;
    }

    /** A body that stands off the middle of its cell, as far as on the next one's edge: to the middle, or null if it cannot. */
    static Parkour centre(World world, Physics.State at, Vec3 middle) {
        Parkour route = new Parkour(world, at);
        for (int tick = 0; tick < MAX_SETTLE_TICKS; tick++) {
            if (route.body.onGround && Math.hypot(middle.x - route.body.x, middle.z - route.body.z) < CENTRED) {
                return Math.abs(route.body.y - middle.y) < TOLERANCE && route.press(Input.still(0)) && route.body.onGround ? route : null;
            }
            if (!route.press(Input.walk(route.toward(middle, BRAKE_LOOKAHEAD))) || Math.abs(route.body.y - middle.y) > Physics.STEP) {
                return null;
            }
        }
        return null;
    }

    private boolean settle(Vec3 target) {
        for (int tick = 0; tick < MAX_SETTLE_TICKS; tick++) {
            if (position(body).distanceTo(target) < 0.09) {
                return press(Input.still(0)) && body.onGround && press(Input.still(0)) && body.onGround;
            }
            if (!press(Input.walk(toward(target, 1))) || !body.onGround) {
                return false;
            }
        }
        return false;
    }

    private boolean bypass(BlockPos at, BlockPos to, Direction forward, Direction side) {
        Vec3 start = Vec3.atBottomCenterOf(at).relative(side, SIDE);
        Vec3 end = Vec3.atBottomCenterOf(to);
        if (!creep(start)) {
            return false;
        }
        if (to.getY() > at.getY()) {
            if (!hop(start.relative(forward, 1).add(0, 1, 0), false, forward)) {
                return false;
            }
            if (!press(Input.sprint(Planner.yaw(forward))) || !body.onGround) {
                return false;
            }
            return hop(end, true, forward) && settle(end);
        }
        return alongEdge(end.relative(side, SIDE)) && creep(end) && settle(end);
    }

    private boolean alongEdge(Vec3 target) {
        // Once aligned, walk parallel to the fence. Keep Shift for the approach and turns.
        for (int i = 0; i < MAX_CREEP_TICKS; i++) {
            if (position(body).distanceTo(target) <= EDGE_BRAKING_DISTANCE) {
                return creep(target);
            }
            if (!press(Input.walk(toward(target, 2))) || !body.onGround || body.horizontalCollision) {
                return false;
            }
        }
        return false;
    }

    private boolean creep(Vec3 target) {
        for (int tick = 0; tick < MAX_CREEP_TICKS; tick++) {
            if (position(body).distanceTo(target) < TOLERANCE) {
                return true;
            }
            Vec3 before = position(body);
            if (!press(Input.creep(toward(target, 1))) || !body.onGround || position(body).equals(before)) {
                return false;
            }
        }
        return false;
    }

    private boolean hop(Vec3 target, boolean sprint, Direction forward) {
        float yaw = Planner.yaw(forward);
        if (!press((sprint ? Input.sprint(yaw) : Input.walk(yaw)).jumping())) {
            return false;
        }
        for (int tick = 0; tick < MAX_HOP_TICKS; tick++) {
            if (body.onGround) {
                return Math.abs(body.y - target.y) < TOLERANCE && position(body).distanceTo(target) < 0.65;
            }
            if (!press(Input.sprint(toward(target, 3)))) {
                return false;
            }
        }
        return false;
    }
}
