package dev.lito.trodline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Takes a body from where it stands to a cell by the planner's way, with a player's keys: the way cut into
 * simple segments (a straight run, a step up, a drop, a jump), each begun by checking the body is where it was meant
 * to be, put right when it is a little off, and given up on with a reason when it is far off or takes too long and new
 * ways get it nowhere. When blocks change ahead, the rest of the way is looked for while the body goes on over what is
 * left whole. The reason goes back to whoever asked for the way, who decides what to do.
 */
public final class Navigator {
    /** One piece of the way done with the same keys: a straight run, or a single step up, drop or jump. */
    public record Segment(Planner.Kind kind, Vec3 from, Vec3 to, double ticks, int first, int last) {
    }

    public record Outcome(boolean ok, String message) {
    }

    /** How far from a segment's start the body may be and still begin it. */
    private static final double START_SLACK = 0.8;
    /** From the middle of a cell to a body that still has a foot on it, over its corner. */
    private static final double MOST_CENTRING = 1.2;
    /** A difference in height smaller than any step. */
    private static final double LEVEL = 0.05;
    /** How far up or down from a swim's start the body may be: it bobs on the surface. */
    private static final double WET_SLACK = 1.3;
    /** Ticks a body still in the air at a segment's start is given to come down. */
    private static final int MOST_SETTLING = 20;
    /** Close enough to a segment's end to go on to the next. */
    private static final double PASS = 0.35;
    /** A segment may take this many times its foreseen ticks, plus a little, before it counts as failed. */
    private static final double SLOW = 2.0;
    private static final int GRACE = 30;
    /** New ways looked for at a stand without having come to a foothold it had not been on before. */
    private static final int MOST_REPLANS = 2;
    /** Boats and carts it gets out of on one way before it owns up that they keep taking it in. */
    private static final int MOST_SEATS = 5;

    private final Passages passages = new Passages();
    private final World world;
    private final BlockPos target;
    private final Roads roads;
    private final boolean allowGaps;
    private final BlockPos origin;
    private final boolean needsReturn;
    /** The moves of the way now followed, and for each the road piece it came from (null when worked out afresh). */
    private List<Planner.Step> steps;
    private List<Roads.Piece> pieceOf;
    /** The moves gone as foreseen, kept as a road when the way ends well. */
    private final List<Planner.Step> walked = new ArrayList<>();
    private int fromRoad;
    private List<Segment> segments;
    private int index;
    private int ticks;
    private Drive drive = new Drive();
    private int settling;
    /** The cell the way now followed starts from. */
    private BlockPos routeStart;
    /** Each segment's foreseen ticks by the model, and how each one went (kind, ticks taken / foreseen), for calibrating. */
    private double[] foreseenEach;
    private final List<String> went = new ArrayList<>();
    private int replans;
    /** Changes of the way made on the run. */
    private int turns;
    /** Replans since the body last came to a foothold it had not been on. */
    private int vain;
    private final java.util.Set<BlockPos> trodden = new java.util.HashSet<>();
    private Request pending;
    private int total;
    private double foreseen;

    private Navigator(World world, BlockPos origin, BlockPos target, Roads roads, Route route, boolean allowGaps, boolean needsReturn) {
        this.needsReturn = needsReturn;
        this.world = world;
        this.origin = origin;
        this.target = target;
        this.roads = roads;
        this.allowGaps = allowGaps;
        follow(origin, route);
    }

    private record Route(List<Planner.Step> steps, List<Roads.Piece> pieces, List<Segment> segments,
            double[] times, List<Passed> passed, int ticks, double cost) {
    }

    private Route route;
    /** The blocks along each segment, to see when they change. */
    private List<Passed> passed;

    private void follow(BlockPos from, Route route) {
        this.route = route;
        routeStart = from;
        settling = 0;
        centring = null;
        centred = false;
        rehearsed = false;
        steps = route.steps();
        pieceOf = route.pieces();
        segments = route.segments();
        index = 0;
        ticks = 0;
        fromRoad = (int) pieceOf.stream().filter(java.util.Objects::nonNull).count();
        passed = new ArrayList<>(route.passed());
        foreseenEach = route.times();
        foreseen = total + route.ticks();
        ahead = null;
        lost = false;
        checked = 0;
    }

    /** The same search can be finished immediately for a probe or resumed each tick for a walk. */
    public static final class Request {
        private static final int NODES_PER_TICK = 128;
        private static final long NANOS_PER_TICK = 4_000_000;
        /** A wait of this many ticks is not seen. After it a search takes more of each tick, to end the wait sooner. */
        private static final int UNSEEN_TICKS = 4;
        private static final int HASTE = 2;
        private final World world;
        private final BlockPos from;
        private BlockPos target;
        private final List<BlockPos> destinations;
        private List<BlockPos> goals;
        private final BlockPos returnTo;
        private final Roads roads;
        private final boolean allowGaps;
        private final Planner planner;
        private Planner.Search search;
        private Route best;
        private Route outbound;
        private boolean roadsOnly;
        private String failure;
        private boolean checkedRooms;
        private int ticks;

        public Request(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps, boolean needsReturn) {
            this(world, from, target, roads, allowGaps, needsReturn ? from : null);
        }

        private Request(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps, BlockPos returnTo) {
            this(world, from, List.of(target), roads, allowGaps, returnTo);
        }

        public Request(World world, BlockPos from, List<BlockPos> destinations, Roads roads, boolean allowGaps, boolean needsReturn) {
            this(world, from, destinations, roads, allowGaps, needsReturn ? from : null);
        }

        private Request(World world, BlockPos from, List<BlockPos> destinations, Roads roads, boolean allowGaps, BlockPos returnTo) {
            this.world = world;
            this.from = from;
            this.destinations = new ArrayList<>(destinations);
            this.target = destinations.getFirst();
            this.returnTo = returnTo;
            this.roads = roads;
            this.allowGaps = allowGaps;
            planner = new Planner(world, allowGaps, roads);
            begin(from, this.destinations);
        }

        private void begin(BlockPos start, List<BlockPos> goals) {
            this.goals = goals;
            search = planner.new Search(start, goals, false);
            roadsOnly = false;
            best = null;
            failure = null;
        }

        public static final boolean PROFILE = Boolean.getBoolean("trodline.profile");

        /** So much of a tick for a body that runs meanwhile: it has the time, and others on the server run too. */
        private static final long NANOS_ON_THE_RUN = 2_000_000;

        private Start tickOnTheRun() {
            return advance(new Planner.Budget(NODES_PER_TICK, NANOS_ON_THE_RUN));
        }

        /** Null while planning. The caller holds position until a route or a refusal is ready. */
        public Start tick() {
            int share = ticks++ < UNSEEN_TICKS ? 1 : HASTE;
            Planner.Budget budget = new Planner.Budget(NODES_PER_TICK * share, NANOS_PER_TICK * share);
            if (!PROFILE) {
                return advance(budget);
            }
            var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
            long before = cpu.getCurrentThreadCpuTime();
            long started = System.nanoTime();
            Start result = advance(budget);
            long elapsed = System.nanoTime() - started;
            TrodLine.LOGGER.info("[slice] tick={} wall={} cpu={} node={} done={} return={}",
                    world.level().getGameTime(), elapsed, cpu.getCurrentThreadCpuTime() - before,
                    budget.longestNode, result != null, outbound != null);
            return result;
        }

        private Start advance(Planner.Budget budget) {
            if (!world.standable(target) && !(allowGaps && world.fenceTop(target))) {
                return new Start(null, new Outcome(false, target.toShortString() + " is not a place to stand (it needs ground under it and room for a body)"));
            }
            if (!checkedRooms) {
                checkedRooms = true;
                if (destinations.size() == 1 && world.enclosed(target, from)) {
                    destinations.clear();
                }
                if (destinations.isEmpty()) {
                    return new Start(null, new Outcome(false, "no way found to " + target.toShortString() + " (enclosed)"));
                }
                target = destinations.getFirst();
            }
            while (true) {
                Planner.Plan plan = search.advance(budget);
                if (plan == null) {
                    return null;
                }
                BlockPos start = outbound == null ? from : target;
                BlockPos end = outbound == null ? target : returnTo;
                if (plan.complete()) {
                    List<Planner.Step> steps = plan.steps();
                    List<Segment> segments = segments(start, steps);
                    double[] times = new double[segments.size()];
                    List<Passed> passed = new ArrayList<>();
                    Forecast forecast = forecast(Passages.forecast(world, steps), segments, times, passed);
                    if (forecast.failed() >= 0) {
                        int i = forecast.failed();
                        BlockPos at = i == 0 ? start : steps.get(i - 1).to();
                        Planner.Step step = steps.get(i);
                        failure = step.kind() + " from " + at.toShortString() + " to " + step.to().toShortString();
                        TrodLine.LOGGER.info("[nav] rejected {} in simulation", failure);
                        if (planner.reject(at, step) && best == null) {
                            search = planner.new Search(start, goals, roadsOnly);
                            continue;
                        }
                    } else {
                        Route candidate = route(start, steps, planner, segments, times, passed, forecast.ticks());
                        if (best == null || candidate.cost() <= best.cost()) {
                            best = candidate;
                        }
                    }
                    // Compare a continuous chain of known roads with the unrestricted route.
                    if (!roadsOnly && roads != null && roads.graph(world.level()).leaves(start)
                            && (best == null || best.pieces().contains(null))) {
                        roadsOnly = true;
                        search = planner.new Search(start, goals, true);
                        continue;
                    }
                }
                if (best == null) {
                    String nearest = plan.steps().isEmpty() ? "" : "; the nearest it can get is " + plan.steps().getLast().to().toShortString();
                    String reason = failure != null ? "could not safely simulate the way to " + end.toShortString() + " at " + failure
                            : "no way found to " + end.toShortString() + nearest + search.obstacle();
                    if (outbound != null && destinations.size() > 1) {
                        // A nearer ledge without an exit must not hide a reachable spot beside the item.
                        destinations.remove(target);
                        target = destinations.getFirst();
                        outbound = null;
                        begin(from, destinations);
                        continue;
                    }
                    if (outbound != null) {
                        reason = "no safe return from " + target.toShortString() + ": " + reason;
                    }
                    return new Start(null, new Outcome(false, reason));
                }
                if (outbound == null) {
                    target = best.steps().isEmpty() ? from : best.steps().getLast().to();
                }
                if (outbound == null && returnTo != null && !target.equals(returnTo)) {
                    outbound = best;
                    begin(target, List.of(returnTo));
                    continue;
                }
                return new Start(new Navigator(world, from, target, roads, outbound == null ? best : outbound, allowGaps, returnTo != null), null);
            }
        }
    }

    private static Route route(BlockPos from, List<Planner.Step> steps, Planner planner, List<Segment> segments,
            double[] times, List<Passed> passed, int ticks) {
        List<Roads.Piece> pieces = new ArrayList<>(steps.size());
        double cost = ticks;
        BlockPos at = from;
        for (Planner.Step step : steps) {
            Roads.Piece piece = planner.known(at, step);
            if (piece != null) {
                cost += step.ticks() * piece.penalty();
            }
            pieces.add(piece);
            at = step.to();
        }
        return new Route(steps, pieces, segments, times, passed, ticks, cost);
    }

    public record Start(Navigator navigator, Outcome refused) {
    }

    /** A way from the cell the body stands in to the target cell (along known roads when quicker), or a reason there is none. */
    public static Start start(World world, BlockPos from, BlockPos target, Roads roads) {
        return start(world, from, target, roads, true);
    }

    /** Incidental pickups must stay on connected ground, even when a remembered road crosses a gap. */
    public static Start start(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps) {
        return start(world, from, target, roads, allowGaps, false);
    }

    /** A work trip needs an independently executable route back, including any required detour. */
    public static Start workTrip(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps) {
        return start(world, from, target, roads, allowGaps, true);
    }

    private static Start start(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps, boolean needsReturn) {
        return new Request(world, from, target, roads, allowGaps, needsReturn).advance(Planner.Budget.unlimited());
    }

    public static Start start(World world, BlockPos from, BlockPos target) {
        return start(world, from, target, null);
    }

    /** A body already inside a hollow block can jump out even though the cell is never a destination. */
    public static Navigator jumpOut(World world, Body body, BlockPos goal) {
        BlockPos from = body.entity().blockPosition();
        if (!body.entity().onGround() || world.top(from.getX(), from.getY(), from.getZ()) <= 0) {
            return null;
        }
        Jump jump = Jump.find(world, state(body), goal);
        if (jump == null || !jump.first().jump()) {
            return null;
        }
        List<Planner.Step> steps = List.of(new Planner.Step(goal, Planner.Kind.JUMP, jump.ticks()));
        Route route = new Route(steps, java.util.Collections.singletonList(null), segments(from, steps),
                new double[]{jump.ticks()}, List.of(new Passed()), jump.ticks(), jump.ticks());
        return new Navigator(world, from, goal, null, route, false, false);
    }

    public BlockPos target() {
        return target;
    }

    public List<Segment> segments() {
        return segments;
    }

    public double foreseenTicks() {
        return foreseen;
    }

    /** Joins straight runs in one direction into one segment; every other move is a segment of its own. */
    static List<Segment> segments(BlockPos from, List<Planner.Step> steps) {
        List<Segment> out = new ArrayList<>();
        BlockPos at = from;
        for (int i = 0; i < steps.size(); i++) {
            Planner.Step step = steps.get(i);
            Vec3 a = Vec3.atBottomCenterOf(at);
            Vec3 b = Vec3.atBottomCenterOf(step.to());
            Segment last = out.isEmpty() ? null : out.get(out.size() - 1);
            boolean straight = step.kind() == Planner.Kind.WALK || step.kind() == Planner.Kind.DIAGONAL;
            if (last != null && straight && last.kind() == step.kind() && sameWay(last.to().subtract(last.from()), b.subtract(a))) {
                out.set(out.size() - 1, new Segment(last.kind(), last.from(), b, last.ticks() + step.ticks(), last.first(), i));
            } else {
                out.add(new Segment(step.kind(), a, b, step.ticks(), i, i));
            }
            at = step.to();
        }
        return out;
    }

    private static boolean sameWay(Vec3 u, Vec3 v) {
        Vec3 a = new Vec3(u.x, 0, u.z).normalize();
        Vec3 b = new Vec3(v.x, 0, v.z).normalize();
        return a.dot(b) > 0.999;
    }

    /** One tick of the way: null while under way, else how it ended. */
    public Outcome tick(Body body) {
        total++;
        passages.closeBehind(body, false);
        if (body.entity().getY() < world.level().getMinBuildHeight() + 1) {
            return end(body, new Outcome(false, "fell out of the world"));
        }
        if (body.entity().isPassenger()) {
            return leaveSeat(body);
        }
        if (seat != null) {
            // Put down beside the seat, not where the way was to go on: the rest of it is looked for from here.
            seat = null;
            pending = null;
            ahead = null;
            lost = false;
            landing = MOST_LANDING;
            carried = true;
        }
        if (landing > 0) {
            return lookAgain(body);
        }
        if (pending != null) {
            return resume(body);
        }
        if (index < segments.size()) {
            Outcome cut = lookAhead(body);
            if (cut != null || pending != null) {
                return cut;
            }
        }
        if (index >= segments.size()) {
            return atTheEnd(body);
        }
        return advance(body);
    }

    /** A search for the rest of the way from the last foothold of the way as it is now, made while the body is on its way there. */
    private Request ahead;
    /** The rest found, until the body is where it can be joined on. */
    private Route rest;
    /** No rest was found from there. The body goes to where the way ends now, and looks round once more before it owns up. */
    private boolean lost;
    /** The next of the farther segments to be looked at. */
    private int checked;

    /** So many segments are looked at on every tick, and one of so many more. */
    private static final int NEAR = 3;
    private static final int FAR = 12;
    /** The rest of the way is looked for from a foothold about this many ticks before the body, so the search has the time. */
    private static final double LEAD = 20;
    /** A run can still be brought to a stand on a block's middle this far away. */
    private static final double ROOM_TO_BRAKE = 0.9;
    /** After the joint so many segments are gone over with the speed the body brings; then it has settled into the way as foreseen. */
    private static final int SETTLED_AFTER = 3;

    /** Finds out in time what has changed on the way, and has the rest looked for while the body goes on over what is whole. */
    private Outcome lookAhead(Body body) {
        int broken = broken(body);
        if (broken >= 0) {
            Outcome stop = turnOff(body, broken);
            if (stop != null || pending != null) {
                return stop;
            }
        }
        if (ahead != null) {
            Start found = ahead.tickOnTheRun();
            if (found != null) {
                ahead = null;
                rest = found.refused() == null ? found.navigator().route : null;
                lost = rest == null;
            }
        }
        if (rest != null) {
            join(body);
        }
        return null;
    }

    /** The first move of the way that no longer holds, or -1. The next segments are looked at always, one of the farther ones in turn. */
    private int broken(Body body) {
        if (passed.get(index).changed(world.level()) && body.entity().onGround()) {
            int failed = failsNow(body);
            if (failed >= 0) {
                return failed;
            }
            passed.get(index).renew(world.level());
        }
        for (int i = index + 1; i < Math.min(index + NEAR, segments.size()); i++) {
            int failed = failsLater(i);
            if (failed >= 0) {
                return failed;
            }
        }
        int farther = index + NEAR + checked++ % (FAR - NEAR);
        return farther < segments.size() ? failsLater(farther) : -1;
    }

    /** The segment under way, from where the body is: what it has begun on the ground it can still leave off. */
    private int failsNow(Body body) {
        Segment seg = segments.get(index);
        int step = stepUnderWay(body);
        for (int i = step; i <= seg.last(); i++) {
            if (!firm(i)) {
                return i;
            }
        }
        Drive same = drive.copy();
        if (same == null) {
            // Its keys were worked out beforehand, for the blocks as they were.
            drive = new Drive();
            same = new Drive();
        }
        Forecast forecast = forecast(open(seg), segments, new double[segments.size()], state(body), null, same, index, index + 1);
        return forecast.failed() < 0 ? -1 : Math.max(step, forecast.failed());
    }

    private int failsLater(int segment) {
        if (!passed.get(segment).changed(world.level())) {
            return -1;
        }
        Segment seg = segments.get(segment);
        for (int i = seg.first(); i <= seg.last(); i++) {
            if (!firm(i)) {
                return i;
            }
        }
        Forecast forecast = forecast(open(seg), segments, new double[segments.size()], standing(world, seg.from()), null, new Drive(), segment, segment + 1);
        if (forecast.failed() < 0) {
            passed.get(segment).renew(world.level());
        }
        return forecast.failed();
    }

    /** With the doors of this segment open, as the body will open them. */
    private World open(Segment seg) {
        return Passages.forecast(world, steps.subList(seg.first(), seg.last() + 1));
    }

    /** Whether there is still something to stand, land or swim on where a move goes. */
    private boolean firm(int step) {
        BlockPos cell = steps.get(step).to();
        if (!world.loaded(cell)) {
            return true;
        }
        return switch (steps.get(step).kind()) {
            case WALK -> world.standable(cell) || world.doorway(cell);
            case SWIM -> world.water(cell);
            default -> world.canLand(cell);
        };
    }

    /** The move the body is making. */
    private int stepUnderWay(Body body) {
        Segment seg = segments.get(index);
        int count = seg.last() - seg.first() + 1;
        return seg.first() + Mth.clamp(Mth.floor(progress(body.entity().position(), seg) * count), 0, count - 1);
    }

    /** Leaves off the way before the broken move, and has the rest looked for from a foothold the body has yet to come to. */
    private Outcome turnOff(Body body, int broken) {
        int under = stepUnderWay(body);
        String why = "ground changed ahead on the way to " + steps.get(broken).to().toShortString();
        if (broken == under || broken == under + 1 && body.entity().onGround()
                && horizontal(body.entity().position(), Vec3.atBottomCenterOf(steps.get(under).to())) < ROOM_TO_BRAKE) {
            return replan(body, why, false);
        }
        int joint = joint(body, under, broken - 1);
        TrodLine.LOGGER.info("[nav] {}; the rest is looked for from {} on the run", why, steps.get(joint).to().toShortString());
        trust(broken, false);
        cut(joint);
        lookFrom(steps.get(joint).to());
        return null;
    }

    private void lookFrom(BlockPos cell) {
        turns++;
        rest = null;
        lost = false;
        ahead = new Request(world, cell, target, roads, allowGaps, needsReturn ? origin : null);
        exact.forEach((from, moves) -> moves.forEach(move -> ahead.planner.reject(from, move)));
    }

    /** The first foothold far enough before the body for a search to end in time, else the last whole one. */
    private int joint(Body body, int under, int last) {
        double left = -ticks;
        for (int i = index; i < segments.size(); i++) {
            Segment seg = segments.get(i);
            double each = foreseenEach[i] / (seg.last() - seg.first() + 1);
            for (int step = seg.first(); step <= seg.last(); step++) {
                left += each;
                if (step >= last) {
                    return last;
                }
                BlockPos cell = steps.get(step).to();
                if (step >= under && left >= LEAD && world.canLand(cell)
                        && (step > under || horizontal(body.entity().position(), Vec3.atBottomCenterOf(cell)) >= ROOM_TO_BRAKE)) {
                    return step;
                }
            }
        }
        return last;
    }

    /** The way ends with this move from now on: the body comes to a stand there unless the rest is joined on before. */
    private void cut(int last) {
        int ending = 0;
        while (segments.get(ending).last() < last) {
            ending++;
        }
        Segment seg = segments.get(ending);
        double share = (last - seg.first() + 1.0) / (seg.last() - seg.first() + 1);
        segments = new ArrayList<>(segments.subList(0, ending + 1));
        foreseenEach = java.util.Arrays.copyOf(foreseenEach, ending + 1);
        passed = new ArrayList<>(passed.subList(0, ending + 1));
        steps = new ArrayList<>(steps.subList(0, last + 1));
        pieceOf = new ArrayList<>(pieceOf.subList(0, last + 1));
        if (share < 1) {
            segments.set(ending, new Segment(seg.kind(), seg.from(), Vec3.atBottomCenterOf(steps.get(last).to()), seg.ticks() * share, seg.first(), last));
            foreseenEach[ending] *= share;
        }
        foresee();
    }

    /** Hangs the rest on the way if the body can go over the joint at the speed it has; else it comes to a stand there first. */
    private void join(Body body) {
        Drive same = drive.copy();
        if (ticks > 0 && same == null) {
            return;
        }
        List<Planner.Step> joined = new ArrayList<>(steps);
        joined.addAll(rest.steps());
        List<Segment> ways = new ArrayList<>(segments);
        for (Segment seg : rest.segments()) {
            ways.add(new Segment(seg.kind(), seg.from(), seg.to(), seg.ticks(), seg.first() + steps.size(), seg.last() + steps.size()));
        }
        int settled = Math.min(ways.size(), segments.size() + SETTLED_AFTER);
        if (forecast(Passages.forecast(world, joined.subList(0, ways.get(settled - 1).last() + 1)), ways, new double[ways.size()], state(body), null,
                ticks > 0 ? same : new Drive(), index, settled).failed() >= 0) {
            return;
        }
        double[] times = java.util.Arrays.copyOf(foreseenEach, ways.size());
        System.arraycopy(rest.times(), 0, times, segments.size(), rest.times().length);
        steps = joined;
        segments = ways;
        foreseenEach = times;
        pieceOf = new ArrayList<>(pieceOf);
        pieceOf.addAll(rest.pieces());
        passed.addAll(rest.passed());
        fromRoad = (int) pieceOf.stream().filter(java.util.Objects::nonNull).count();
        rest = null;
        foresee();
    }

    private void foresee() {
        foreseen = total - ticks;
        for (int i = index; i < foreseenEach.length; i++) {
            foreseen += foreseenEach[i];
        }
    }

    /** At the end of the way as it is now: at the target, or where the rest is still being looked for. */
    private Outcome atTheEnd(Body body) {
        if (ahead == null && rest == null && !lost) {
            return arrived(body);
        }
        body.drive(Input.still(body.entity().getYRot()));
        if (!body.entity().onGround() && !body.entity().isInWater()) {
            return null;
        }
        carried = true;
        if (rest != null) {
            // From a stand here it is as it was foreseen.
            Route found = rest;
            rest = null;
            follow(here(body), found);
            return segments.isEmpty() ? arrived(body) : null;
        }
        pending = ahead != null ? ahead : new Request(world, here(body), target, roads, allowGaps, needsReturn ? origin : null);
        ahead = null;
        lost = false;
        return resume(body);
    }

    private Seat seat;
    private int seats;

    private Outcome leaveSeat(Body body) {
        String what = body.entity().getVehicle().getType().getDescriptionId();
        if (seat == null) {
            TrodLine.LOGGER.info("[nav] taken in by {} at {} after {} ticks", what, fmt(body.entity().position()), total);
            seat = new Seat(world);
            if (++seats > MOST_SEATS) {
                return end(body, new Outcome(false, "it is taken in again and again by " + what + " at " + body.entity().blockPosition().toShortString()));
            }
        }
        Vec3 ahead = index < segments.size() ? segments.get(index).to() : Vec3.atBottomCenterOf(target);
        return seat.leave(body, ahead) ? null
                : end(body, new Outcome(false, what + " at " + body.entity().blockPosition().toShortString() + " does not let it out"));
    }

    /** The steps to the middle of the cell a move starts from, for a body that stands at its edge. */
    private Parkour centring;
    private boolean centred;

    /** Off the middle by more than a move allows for, or beside the cell on something lower: goes there first, once a move. */
    private boolean centre(Body body, Segment seg) {
        if (centring == null) {
            Vec3 at = body.entity().position();
            Vec3 middle = seg.from().with(Direction.Axis.Y, world.floor(stepFrom(seg.first())));
            double off = horizontal(at, middle);
            double level = Math.abs(at.y - middle.y);
            if (centred || !body.entity().onGround() || body.entity().isInWater() || off > MOST_CENTRING || level > Physics.STEP
                    || off <= START_SLACK && (index > 0 || level < LEVEL)) {
                return false;
            }
            centred = true;
            centring = Parkour.centre(world, state(body), middle);
        }
        Input keys = centring == null ? Drive.MISSED : centring.next(state(body));
        if (keys == Drive.MISSED || keys == Drive.DONE) {
            centring = null;
            return false;
        }
        body.drive(keys);
        return true;
    }

    /** The search takes the body for one in the very middle of its cell, and few stand so exactly. */
    private static final double EXACT = 0.005;
    /** Ways looked for in vain before it goes as it is. */
    private static final int MOST_REHEARSALS = 5;
    private boolean rehearsed;
    /** Moves that hold from the middle only, for as long as this way is walked. */
    private final Map<BlockPos, List<Planner.Step>> exact = new HashMap<>();
    /** The way to go after all if there is no other. */
    private Route spare;
    private BlockPos spareFrom;

    /** Drives the whole way in the model once more from where the body really is; false when another is looked for. */
    private boolean rehearse(Body body) {
        rehearsed = true;
        if (exact.size() >= MOST_REHEARSALS || !body.entity().onGround() || horizontal(body.entity().position(), segments.getFirst().from()) < EXACT) {
            return true;
        }
        int failed = forecast(Passages.forecast(world, steps), segments, new double[segments.size()], state(body)).failed();
        if (failed < 0) {
            return true;
        }
        BlockPos at = stepFrom(failed);
        TrodLine.LOGGER.info("[nav] {} from {} to {} does not hold from {}", steps.get(failed).kind(), at.toShortString(),
                steps.get(failed).to().toShortString(), fmt(body.entity().position()));
        exact.computeIfAbsent(at, k -> new ArrayList<>()).add(steps.get(failed));
        spare = route;
        spareFrom = routeStart;
        pending = new Request(world, routeStart, target, roads, allowGaps, needsReturn ? origin : null);
        exact.forEach((from, moves) -> moves.forEach(move -> pending.planner.reject(from, move)));
        body.drive(Input.still(body.entity().getYRot()));
        return false;
    }

    private Outcome advance(Body body) {
        Segment seg = segments.get(index);
        if (ticks == 0 && centre(body, seg)) {
            return null;
        }
        if (index == 0 && ticks == 0 && !rehearsed && !rehearse(body)) {
            return resume(body);
        }
        if (ticks == 0) {
            drive = new Drive();
            boolean wet = seg.kind() == Planner.Kind.SWIM || seg.kind() == Planner.Kind.EXIT || body.entity().isInWater();
            boolean near = horizontal(body.entity().position(), seg.from()) <= START_SLACK;
            if (!near || Math.abs(body.entity().getY() - seg.from().y) > (wet ? WET_SLACK : 0.6)) {
                // Still in the air from the move before (a climb out, a hop): let it come down before judging.
                if (near && !body.entity().onGround() && !body.entity().isInWater() && settling < MOST_SETTLING) {
                    settling++;
                    body.drive(Input.still(body.entity().getYRot()));
                    return null;
                }
                return replan(body, "it was at " + fmt(body.entity().position()) + ", not at the segment's start " + fmt(seg.from()), false);
            }
            settling = 0;
        }
        if (!supportAhead(body, seg)) {
            return replan(body, "ground changed ahead on the way to " + fmt(seg.to()), false);
        }
        ticks++;
        double expected = Math.max(seg.ticks(), foreseenEach[index]);
        if (ticks > limit(expected)) {
            return replan(body, seg.kind().name().toLowerCase() + " to " + fmt(seg.to()) + " took over " + (ticks - 1) + " ticks (foreseen "
                    + Math.round(expected) + ")", true);
        }
        Input keys = drive.keys(seg, following(segments, index), state(body), body.entity().isInWater(), world);
        if (keys == Drive.CONTINUE) {
            // The landing tick belongs to the next takeoff. Do not repeat the last air input.
            ticks--;
            next(body);
            return advance(body);
        }
        if (keys == Drive.DONE) {
            if (body.keys() != null && body.keys().jump()) {
                body.drive(Input.still(body.entity().getYRot()));
            }
            return next(body);
        }
        if (keys == Drive.MISSED) {
            return replan(body, "unsafe jump to " + fmt(seg.to()) + " from " + fmt(body.entity().position()), true);
        }
        body.drive(keys);
        return null;
    }

    /** A straight run can cover many blocks. Check the next footholds while there is still room to brake. */
    private boolean supportAhead(Body body, Segment seg) {
        if (seg.kind() == Planner.Kind.SWIM) {
            BlockPos cell = steps.get(seg.last()).to();
            return world.swimmable(cell) || world.afloat(cell) && !world.swimmable(stepFrom(seg.last()));
        }
        if (seg.kind() == Planner.Kind.DESCEND || seg.kind() == Planner.Kind.EXIT) {
            return world.standable(steps.get(seg.last()).to());
        }
        if (seg.kind() != Planner.Kind.WALK && seg.kind() != Planner.Kind.DIAGONAL) {
            return true;
        }
        Vec3 position = body.entity().position();
        double progress = progress(position, seg);
        int count = seg.last() - seg.first() + 1;
        int first = seg.first() + Mth.clamp(Mth.floor(progress * count), 0, count - 1);
        for (int step = first; step <= Math.min(first + 1, seg.last()); step++) {
            BlockPos cell = steps.get(step).to();
            if (!world.loaded(cell) || !world.standable(cell)
                    && (seg.kind() != Planner.Kind.WALK || !world.doorway(cell) || !passages.enter(body, cell))) {
                return false;
            }
        }
        return true;
    }

    /** The share of a segment behind the body, on the ground plan: a run up a staircase climbs unevenly. */
    private static double progress(Vec3 position, Segment seg) {
        Vec3 along = seg.to().subtract(seg.from()).multiply(1, 0, 1);
        return along.lengthSqr() == 0 ? 0 : position.subtract(seg.from()).dot(along) / along.lengthSqr();
    }

    private static Segment following(List<Segment> segments, int index) {
        return index + 1 < segments.size() ? segments.get(index + 1) : null;
    }

    private static double limit(double foreseen) {
        return foreseen * SLOW + GRACE;
    }

    /**
     * The keys for one tick of a segment, worked out from the body's state alone, so a body is driven and its
     * time foreseen by the same hands.
     */
    static final class Drive {
        static final Input CONTINUE = Input.still(0);
        /** The segment is done: on to the next. */
        static final Input DONE = Input.still(0);
        /** A jump came down off its cell. */
        static final Input MISSED = Input.still(0);
        private boolean leftGround;
        private int aligning;
        private static final int ALIGN_TICKS = 14;
        private Parkour maneuver;

        /** For the model to go on from the middle of a segment; null when its keys were worked out beforehand. */
        Drive copy() {
            if (maneuver != null) {
                return null;
            }
            Drive copy = new Drive();
            copy.leftGround = leftGround;
            copy.aligning = aligning;
            return copy;
        }

        Input keys(Segment seg, Segment following, Physics.State s, boolean wet, World terrain) {
            float yaw = Planner.yaw(seg.to().x - s.x, seg.to().z - s.z);
            double left = Math.hypot(seg.to().x - s.x, seg.to().z - s.z);
            switch (seg.kind()) {
                case WALK, DIAGONAL -> {
                    if (following == null) {
                        if (left < PASS && Math.hypot(s.vx, s.vz) < 0.05) {
                            return DONE;
                        }
                        return coastsTo(s, yaw, left, terrain) ? Input.still(yaw) : Input.sprint(yaw);
                    }
                    if (left < PASS || passed(s, seg)) {
                        return DONE;
                    }
                    return Input.sprint(yaw);
                }
                case DESCEND -> {
                    if (s.onGround && onLevel(s, seg) && left < 0.5) {
                        return DONE;
                    }
                    return Input.walk(yaw);
                }
                case SWIM -> {
                    // Off the bank by walking; in the water forward with the jump key held, which keeps the head up.
                    if (left < 0.4 && Math.abs(s.y - seg.to().y) < 1.0) {
                        return DONE;
                    }
                    return wet ? Input.walk(yaw).jumping() : Input.walk(yaw);
                }
                case EXIT -> {
                    if (s.onGround && onLevel(s, seg) && left < 0.6) {
                        return DONE;
                    }
                    return Input.walk(yaw).jumping();
                }
                case SIDESTEP, CLIMB, CORNER -> {
                    if (maneuver == null) {
                        maneuver = Parkour.plan(terrain, s, BlockPos.containing(seg.from()), BlockPos.containing(seg.to()), seg.kind());
                    }
                    return maneuver == null ? MISSED : maneuver.next(s);
                }
                case JUMP, ASCEND -> {
                    BlockPos goal = BlockPos.containing(seg.to());
                    if (!s.onGround) {
                        // An earlier hop can still be in flight at +0.42, inside START_SLACK.
                        // A takeoff we have not issued cannot have missed its landing yet.
                        return leftGround ? Jump.steer(s, goal) : Input.still(yaw);
                    }
                    if (leftGround) {
                        if (!terrain.canLand(goal) || !Jump.landed(s, goal, terrain.floor(goal))) {
                            return MISSED;
                        }
                        // Carry momentum only if the next arc and its emergency stop are safe
                        // from the actual contact point. A turn can still require braking first.
                        if (following != null && (following.kind() == Planner.Kind.JUMP || following.kind() == Planner.Kind.ASCEND)
                                && left <= START_SLACK) {
                            Jump onward = Jump.find(terrain, s, BlockPos.containing(following.to()));
                            if (onward != null && !onward.first().sneak()) {
                                return CONTINUE;
                            }
                        }
                        return Jump.stopped(s, goal) ? DONE : Jump.brake(s, goal);
                    }
                    Jump jump = Jump.find(terrain, s, goal);
                    if (jump == null) {
                        if (++aligning > ALIGN_TICKS) {
                            return MISSED;
                        }
                        Input correction = Jump.align(terrain, s, BlockPos.containing(seg.from()));
                        return correction != null ? correction : MISSED;
                    }
                    leftGround = jump.first().jump();
                    return jump.first();
                }
            }
            return DONE;
        }
    }

    private record Forecast(int ticks, int failed) {}

    /** A long straight segment can fail at any of its individual steps. */
    private static Forecast blocked(Segment seg, Physics.State body) {
        int count = seg.last() - seg.first() + 1;
        int passed = Mth.floor(count * progress(new Vec3(body.x, body.y, body.z), seg) + 0.5);
        return new Forecast(0, seg.first() + Mth.clamp(passed, 0, count - 1));
    }

    /**
     * The ticks the way takes, foreseen by driving the body through it in the model with the same keys as the body
     * including acceleration, turns and current while crossing water. Each segment's foreseen ticks go into the array. A failure identifies the obstructed move.
     */
    private static Forecast forecast(World world, List<Segment> segments, double[] each, List<Passed> passed) {
        return segments.isEmpty() ? new Forecast(0, -1)
                : forecast(world, segments, each, standing(world, segments.getFirst().from()), passed, new Drive(), 0, segments.size());
    }

    private static Forecast forecast(World world, List<Segment> segments, double[] each, Physics.State s) {
        return forecast(world, segments, each, s, null, new Drive(), 0, segments.size());
    }

    /** From one segment to another, the last not included; the first may be under way by the given hands. Writes down the blocks each goes by, if asked. */
    private static Forecast forecast(World world, List<Segment> segments, double[] each, Physics.State s, List<Passed> passed,
            Drive drive, int index, int end) {
        // Gone over within one tick, so no block changes on the way.
        world = world.remembering();
        Input held = Input.still(0);
        int total = 0;
        int ticks = 0;
        while (true) {
            total++;
            if (index >= end) {
                return new Forecast(total, -1);
            }
            if (passed != null && passed.size() <= index) {
                passed.add(new Passed());
                passed.getLast().by(s, world.level());
            }
            Segment seg = segments.get(index);
            ticks++;
            if (ticks > limit(seg.ticks()) || total > MOST_FORECAST) {
                return blocked(seg, s);
            }
            Input keys = drive.keys(seg, following(segments, index), s, world.immersion(s) != null, world);
            if (keys == Drive.MISSED) {
                return blocked(seg, s);
            }
            if (keys == Drive.CONTINUE) {
                each[index++] = ticks - 1;
                ticks = 0;
                drive = new Drive();
                total--;
                continue;
            }
            if (keys == Drive.DONE) {
                if (held.jump()) {
                    held = Input.still(held.yaw());
                }
                each[index] = ticks;
                index++;
                ticks = 0;
                drive = new Drive();
                if (index >= end) {
                    return new Forecast(total, -1);
                }
            } else {
                held = keys;
            }
            Physics.advance(s, held, world);
            if (passed != null) {
                passed.getLast().by(s, world.level());
            }
        }
    }

    /** Longest way the model drives through before it gives up foreseeing. */
    private static final int MOST_FORECAST = 20_000;

    private static Physics.State standing(World world, Vec3 at) {
        BlockPos cell = BlockPos.containing(at.x, at.y + 0.01, at.z);
        return Physics.State.standing(at.x, world.canLand(cell) ? world.floor(cell) : at.y, at.z);
    }

    private Outcome next(Body body) {
        Segment done = segments.get(index);
        went.add(done.kind().name().toLowerCase() + " " + ticks + "/" + Math.round(foreseenEach[index]));
        for (int i = done.first(); i <= done.last(); i++) {
            walked.add(steps.get(i));
            trust(i, true);
            if (trodden.add(steps.get(i).to())) {
                vain = 0;
            }
        }
        index++;
        ticks = 0;
        centred = false;
        return index >= segments.size() ? atTheEnd(body) : null;
    }

    private Outcome arrived(Body body) {
        if (roads != null && walked.size() == stepsFrom(origin)) {
            roads.remember(world.level(), origin, walked);
        }
        int changes = replans + turns;
        TrodLine.LOGGER.info("[nav] arrived in {} ticks (foreseen {}), {} new ways; segments taken/foreseen: {}", total,
                Math.round(foreseen), changes, went);
        return end(body, new Outcome(true, "arrived at " + target.toShortString() + " in " + total + " ticks (foreseen "
                + Math.round(foreseen) + ")" + (fromRoad > 0 ? "; " + fromRoad + " of its moves by a known road" : "")
                + (changes > 0 ? "; found a new way " + changes + (changes == 1 ? " time" : " times") + " midway" : "")));
    }

    /** Whether every move from the start was gone (no new way was looked for midway): only then is it a road. */
    private int stepsFrom(BlockPos start) {
        return replans == 0 && !carried ? steps.size() : -1;
    }

    private void trust(int step, boolean ok) {
        Roads.Piece piece = pieceOf == null ? null : pieceOf.get(step);
        if (piece != null && roads != null) {
            roads.ran(world.level(), piece, ok);
        }
    }

    /**
     * Looks for a new way from where the body is, and gives up with the reason once that has got it nowhere twice. When the segment
     * itself failed (it took too long, a jump came down wrong), the move it was making when it failed is left out of
     * every way looked for a while, so the new way goes round it.
     */
    private Outcome replan(Body body, String why, boolean moveFailed) {
        body.drive(new Input(0, 0, body.entity().getYRot(), false, false, true));
        TrodLine.LOGGER.info("[nav] {} after {} ticks; segments taken/foreseen so far: {}", why, total, went);
        if (index < segments.size()) {
            Segment failed = segments.get(index);
            for (int i = failed.first(); i <= failed.last(); i++) {
                trust(i, false);
            }
            if (moveFailed) {
                int worst = failed.first();
                double nearest = Double.MAX_VALUE;
                for (int i = failed.first(); i <= failed.last(); i++) {
                    double d = horizontal(body.entity().position(), Vec3.atBottomCenterOf(stepFrom(i)));
                    if (d < nearest) {
                        nearest = d;
                        worst = i;
                    }
                }
                Planner.Failed.add(world.level(), stepFrom(worst), steps.get(worst).to());
            }
        }
        BlockPos here = here(body);
        ahead = null;
        rest = null;
        lost = false;
        if (vain < MOST_REPLANS && startsFrom(body, here)) {
            vain++;
            replans++;
            pending = new Request(world, here, target, roads, allowGaps, needsReturn ? origin : null);
            return resume(body);
        }
        return end(body, new Outcome(false, why + "; stopped at " + here.toShortString()));
    }

    /** Ticks a body let out of a seat is given to come to a place a way can start from. */
    private static final int MOST_LANDING = 40;
    private int landing;
    /** Something else has moved the body midway: what it walked is no road from the start. */
    private boolean carried;

    /** A new way for a body that something else has moved: no move of its own failed, so none is held against it. */
    private Outcome lookAgain(Body body) {
        BlockPos here = here(body);
        if (startsFrom(body, here)) {
            landing = 0;
            spare = null;
            pending = new Request(world, here, target, roads, allowGaps, needsReturn ? origin : null);
            return resume(body);
        }
        body.drive(Input.still(body.entity().getYRot()));
        return --landing > 0 ? null : end(body, new Outcome(false, "let out of a seat at " + here.toShortString() + " with nothing firm under it"));
    }

    private BlockPos here(Body body) {
        return World.bodyCell(world, body.entity().getX(), body.entity().getY(), body.entity().getZ());
    }

    private boolean startsFrom(Body body, BlockPos here) {
        return body.entity().onGround() && world.canLand(here) || world.afloat(here);
    }

    private Outcome resume(Body body) {
        Start replacement = pending.tick();
        if (replacement == null) {
            return null;
        }
        pending = null;
        if (replacement.refused() != null && spare != null) {
            follow(spareFrom, spare);
            spare = null;
            rehearsed = true;
            return null;
        }
        spare = null;
        if (replacement.refused() != null) {
            return end(body, replacement.refused());
        }
        Navigator next = replacement.navigator();
        follow(next.origin, next.route);
        return segments.isEmpty() ? arrived(body) : null;
    }

    /** The cell a move of the way starts from. */
    private BlockPos stepFrom(int step) {
        return step == 0 ? routeStart : steps.get(step - 1).to();
    }

    private Outcome end(Body body, Outcome outcome) {
        passages.closeBehind(body, true);
        body.drive(null);
        return outcome;
    }

    /** Whether letting go of the keys now leaves the body at the end, by its slowing down in the model. */
    private static boolean coastsTo(Physics.State s, float yaw, double left, Physics.Terrain terrain) {
        Physics.State c = s.copy();
        double x0 = c.x;
        double z0 = c.z;
        for (int t = 0; t < 30 && (Math.abs(c.vx) > 0.003 || Math.abs(c.vz) > 0.003); t++) {
            Physics.step(c, Input.still(yaw), terrain);
        }
        return Math.hypot(c.x - x0, c.z - z0) >= left - 0.1;
    }

    private static boolean passed(Physics.State s, Segment seg) {
        Vec3 along = seg.to().subtract(seg.from());
        Vec3 done = new Vec3(s.x, s.y, s.z).subtract(seg.from());
        double len = Math.hypot(along.x, along.z);
        return len > 0 && (done.x * along.x + done.z * along.z) / len >= len;
    }

    /** Whether the body stands in the segment's end cell's layer (on a slab or farmland it stands a little lower or higher). */
    private static boolean onLevel(Physics.State s, Segment seg) {
        return World.cellOf(s.x, s.y, s.z).getY() == Mth.floor(seg.to().y + 0.01);
    }

    private static Physics.State state(Body body) {
        Physics.State s = new Physics.State(body.entity().getX(), body.entity().getY(), body.entity().getZ(), body.entity().onGround());
        Vec3 v = body.entity().getDeltaMovement();
        s.vx = v.x;
        s.vy = v.y;
        s.vz = v.z;
        return s;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", v.x, v.y, v.z);
    }
}
