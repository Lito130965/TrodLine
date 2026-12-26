package io.github.lito130965.trodline;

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
 * left whole, and so it is when the target moves ({@link #aim}). The reason goes back to whoever asked for the way,
 * who decides what to do.
 */
public final class Navigator {
    /**
     * One piece of the way done with the same keys: a straight run, or a single step up, drop or jump.
     *
     * @param off     what holds the body up where it begins: down for the ground, else a wall's side or up
     * @param support the same where it ends
     * @param edge    the point it goes by on its way round a block's edge or off the rungs of a ladder, else null
     * @param lane    how far off the middles of the cells it runs, to pass an open door it would else touch, or null
     */
    public record Segment(Planner.Kind kind, Vec3 from, Vec3 to, double ticks, int first, int last, Direction off, Direction support, Vec3 edge, Vec3 lane) {
        private Segment(Planner.Kind kind, Vec3 from, Vec3 to, double ticks, int first, int last) {
            this(kind, from, to, ticks, first, last, Direction.DOWN, Direction.DOWN, null, null);
        }

        private Segment upTo(Vec3 to, double ticks, int last) {
            return new Segment(kind, from, to, ticks, first, last, off, support, edge, lane);
        }

        /** At a speed so many times lower; what is not run takes as long as before. */
        private Segment slower(double times) {
            return switch (kind) {
                case WALK, DIAGONAL, CLING -> new Segment(kind, from, to, ticks * times, first, last, off, support, edge, lane);
                default -> this;
            };
        }

        private Segment later(int steps) {
            return new Segment(kind, from, to, ticks, first + steps, last + steps, off, support, edge, lane);
        }

        /** The whole run off the middle: there is room for that in every cell, and it is in line before it comes to the door. */
        private Segment along(Vec3 lane) {
            return new Segment(kind, from.add(lane), to.add(lane), ticks, first, last, off, support, edge, lane);
        }

        private boolean clings() {
            return kind == Planner.Kind.CLING;
        }
    }

    /** How a walk, or a search for a way, ended. */
    public enum Reason {
        /** The body stands at the target. The only good end. */
        ARRIVED,
        /** Refused: the target is in a chunk that is not loaded. The engine loads none. */
        NOT_LOADED,
        /** Refused: this body cannot stand or hold on at the target. Water is passed, but is no place to be sent to. */
        NOT_A_PLACE,
        /** Refused: the target is in a small room closed on every side. */
        ENCLOSED,
        /** Refused: everything the body can reach was looked at, and the target is not there. */
        NO_WAY,
        /** Refused: the search stopped at its limit of places. There may be a way. */
        SEARCH_LIMIT,
        /** Refused: there is a way by its looks, but in the forecast the body fails a move of it. */
        UNSAFE,
        /** Refused: the target can be reached, but there is no way back, and one was asked for. */
        NO_RETURN,
        /** Midway: a move failed or the blocks changed, and new ways got the body nowhere. */
        STUCK,
        /** Midway: a boat, a cart or the like holds the body or keeps taking it in. */
        SEAT,
        /** Midway: put down by a seat where there is nothing firm to start from. */
        NO_FOOTING,
        /** Midway: the body fell out of the world. */
        OUT_OF_WORLD
    }

    /**
     * @param reason  what happened, for a program
     * @param message the same in words, with places and what lies in the way: for a log or a person, not to be parsed
     */
    public record Outcome(Reason reason, String message) {
        public boolean ok() {
            return reason == Reason.ARRIVED;
        }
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

    private final Passages passages;
    private World world;
    private BlockPos target;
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
    private Spot routeStart;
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

    private Navigator(World world, Spot start, BlockPos target, Roads roads, Route route, boolean allowGaps, boolean needsReturn) {
        this.needsReturn = needsReturn;
        this.world = world;
        passages = new Passages(world.profile());
        this.origin = start.pos();
        this.target = target;
        this.roads = roads;
        this.allowGaps = allowGaps;
        follow(start, route);
    }

    private record Route(List<Planner.Step> steps, List<Roads.Piece> pieces, List<Segment> segments,
            double[] times, List<Passed> passed, int ticks, double cost) {
        Spot end(Spot from) {
            return steps.isEmpty() ? from : steps.getLast().spot();
        }
    }

    private Route route;
    /** The blocks along each segment, to see when they change. */
    private List<Passed> passed;

    private void follow(Spot from, Route route) {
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
        turnAt = NOWHERE;
        lost = false;
        checked = 0;
        trackedFrom = 0;
    }

    /** The same search can be finished immediately for a probe or resumed each tick for a walk. */
    public static final class Request {
        private static final int NODES_PER_TICK = 128;
        private static final long NANOS_PER_TICK = 4_000_000;
        /** A wait of this many ticks is not seen. After it a search takes more of each tick, to end the wait sooner. */
        private static final int UNSEEN_TICKS = 4;
        private static final int HASTE = 2;
        private static final int HASTY_NODES = 1024;
        private final World world;
        private final Spot from;
        private BlockPos target;
        private final List<BlockPos> destinations;
        private List<BlockPos> goals;
        private final BlockPos returnTo;
        private final Roads roads;
        private final boolean allowGaps;
        private Planner planner;
        /** Moves the caller has found not to hold: no search of this request takes them. */
        private final Map<Spot, List<Planner.Step>> leftOut = new HashMap<>();
        /** Slices of work so far: between two of them the world goes on. */
        private int slices;
        private boolean anew;
        private Planner.Search search;
        private Route best;
        private Route outbound;
        private boolean roadsOnly;
        private String failure;
        private boolean checkedRooms;
        /** A jump left out for one more search: the way with it holds, but the jump takes much longer than it was taken for. */
        private Planner.Step doubted;
        private Spot doubtedFrom;
        private boolean doubtedOnce;
        /** So many ticks over what the search took it for are worth another search. It has all the moves by then and is quick. */
        private static final double DOUBTFUL = 8;
        private int ticks;

        public Request(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps, boolean needsReturn) {
            this(world, Spot.ground(from), target, roads, allowGaps, needsReturn ? from : null);
        }

        /** From where the body is now, a wall or a ceiling it holds on to included. */
        public Request(World world, Body body, BlockPos target, Roads roads, boolean allowGaps) {
            this(world, spot(world, body), target, roads, allowGaps, null);
        }

        private Request(World world, Spot from, BlockPos target, Roads roads, boolean allowGaps, BlockPos returnTo) {
            this(world, from, List.of(target), roads, allowGaps, returnTo);
        }

        public Request(World world, BlockPos from, List<BlockPos> destinations, Roads roads, boolean allowGaps, boolean needsReturn) {
            this(world, Spot.ground(from), destinations, roads, allowGaps, needsReturn ? from : null);
        }

        private Request(World world, Spot from, List<BlockPos> destinations, Roads roads, boolean allowGaps, BlockPos returnTo) {
            this.world = world;
            this.from = from;
            this.destinations = new ArrayList<>(destinations);
            this.target = destinations.getFirst();
            this.returnTo = returnTo;
            this.roads = world.profile().roads() ? roads : null;
            this.allowGaps = allowGaps;
            planner = new Planner(world, allowGaps, this.roads);
            begin(from, this.destinations);
        }

        void leaveOut(Spot at, Planner.Step move) {
            leftOut.computeIfAbsent(at, k -> new ArrayList<>()).add(move);
            planner.reject(at, move);
        }

        /**
         * A search remembers the blocks it has seen. When one went meanwhile, every way it finds may lead over the hole and
         * fail in the model, so it looks at everything once more before it refuses.
         */
        private boolean startsAnew() {
            if (anew || slices <= 1) {
                return false;
            }
            anew = true;
            planner = new Planner(world, allowGaps, roads);
            leftOut.forEach((at, moves) -> moves.forEach(move -> planner.reject(at, move)));
            outbound = null;
            target = destinations.getFirst();
            begin(from, destinations);
            return true;
        }

        private void begin(Spot start, List<BlockPos> goals) {
            this.goals = goals;
            search = planner.new Search(start, goals, false);
            roadsOnly = false;
            best = null;
            failure = null;
            doubted = null;
            doubtedOnce = false;
        }

        /**
         * A search takes a jump from a stand in the middle of its cell. Come to at an angle it may need a stand-off first, a
         * step back in plain sight, and a way round it be quicker. Leaves the worst of such jumps out for the next search.
         */
        private boolean doubt(Spot start, List<Planner.Step> steps, List<Segment> segments, double[] times) {
            if (doubtedOnce) {
                return false;
            }
            double most = DOUBTFUL;
            int worst = -1;
            for (int i = 0; i < segments.size(); i++) {
                Segment seg = segments.get(i);
                if ((seg.kind() == Planner.Kind.JUMP || seg.kind() == Planner.Kind.ASCEND) && times[i] - seg.ticks() >= most) {
                    most = times[i] - seg.ticks();
                    worst = seg.first();
                }
            }
            if (worst < 0) {
                return false;
            }
            doubtedOnce = true;
            doubted = steps.get(worst);
            doubtedFrom = worst == 0 ? start : steps.get(worst - 1).spot();
            if (!planner.reject(doubtedFrom, doubted)) {
                planner.allow(doubtedFrom, doubted);
                doubted = null;
                return false;
            }
            return true;
        }

        public static final boolean PROFILE = Boolean.getBoolean("trodline.profile");

        /** Places looked at so far: what the search has cost. */
        public int searched() {
            return planner.looked();
        }

        /** So much of a tick for a body that runs meanwhile: it has the time, and others on the server run too. */
        private static final long NANOS_ON_THE_RUN = 4_000_000;

        private Start tickOnTheRun() {
            return advance(new Planner.Budget(NODES_PER_TICK, NANOS_ON_THE_RUN));
        }

        /** Null while planning. The caller holds position until a route or a refusal is ready. */
        public Start tick() {
            int share = ticks++ < UNSEEN_TICKS ? 1 : HASTE;
            // A body that stands and waits is held up by the time alone.
            Planner.Budget budget = new Planner.Budget(share == 1 ? NODES_PER_TICK : HASTY_NODES, NANOS_PER_TICK * share);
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

        Start advance(Planner.Budget budget) {
            slices++;
            if (!world.loaded(target)) {
                return new Start(null, new Outcome(Reason.NOT_LOADED, target.toShortString() + " is in a chunk that is not loaded"));
            }
            if (!world.stop(target) && !(allowGaps && world.fenceTop(target)) && !Surfaces.anywhere(world, target)) {
                return new Start(null, new Outcome(Reason.NOT_A_PLACE, target.toShortString() + " is not a place to stand (it needs ground under it and room for a body)"));
            }
            if (!checkedRooms) {
                checkedRooms = true;
                if (destinations.size() == 1 && world.enclosed(target, from.pos())) {
                    destinations.clear();
                }
                if (destinations.isEmpty()) {
                    return new Start(null, new Outcome(Reason.ENCLOSED, "no way found to " + target.toShortString() + " (enclosed)"));
                }
                target = destinations.getFirst();
            }
            while (true) {
                Planner.Plan plan = search.advance(budget);
                if (plan == null) {
                    return null;
                }
                if (doubted != null) {
                    planner.allow(doubtedFrom, doubted);
                    doubted = null;
                }
                Spot start = outbound == null ? from : outbound.end(from);
                BlockPos end = outbound == null ? target : returnTo;
                if (plan.complete()) {
                    List<Planner.Step> steps = plan.steps();
                    List<Segment> segments = segments(world, start, steps);
                    double[] times = new double[segments.size()];
                    List<Passed> passed = new ArrayList<>();
                    Forecast forecast = forecast(Passages.forecast(world, steps), segments, times, passed);
                    if (forecast.failed() >= 0) {
                        int i = forecast.failed();
                        Spot at = i == 0 ? start : steps.get(i - 1).spot();
                        Planner.Step step = steps.get(i);
                        failure = step.kind() + " from " + at.pos().toShortString() + " to " + step.to().toShortString();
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
                        if (doubt(start, steps, segments, times)) {
                            search = planner.new Search(start, goals, roadsOnly);
                            continue;
                        }
                    }
                    // Compare a continuous chain of known roads with the unrestricted route.
                    if (!roadsOnly && roads != null && roads.graph(world.level()).leaves(start.pos())
                            && (best == null || best.pieces().contains(null))) {
                        roadsOnly = true;
                        search = planner.new Search(start, goals, true);
                        continue;
                    }
                }
                if (best == null && failure != null && startsAnew()) {
                    continue;
                }
                if (best == null) {
                    String nearest = plan.steps().isEmpty() ? "" : "; the nearest it can get is " + plan.steps().getLast().to().toShortString();
                    String reason = failure != null ? "could not safely simulate the way to " + end.toShortString() + " at " + failure
                            : "no way found to " + end.toShortString() + nearest + search.obstacle();
                    if (outbound != null && destinations.size() > 1) {
                        // A nearer ledge without an exit must not hide a reachable spot beside the target.
                        destinations.remove(target);
                        target = destinations.getFirst();
                        outbound = null;
                        begin(from, destinations);
                        continue;
                    }
                    Reason why = outbound != null ? Reason.NO_RETURN : failure != null ? Reason.UNSAFE
                            : search.atTheLimit() ? Reason.SEARCH_LIMIT : Reason.NO_WAY;
                    if (outbound != null) {
                        reason = "no safe return from " + target.toShortString() + ": " + reason;
                    }
                    return new Start(null, new Outcome(why, reason));
                }
                if (outbound == null) {
                    target = best.end(from).pos();
                }
                if (outbound == null && returnTo != null && !target.equals(returnTo)) {
                    outbound = best;
                    begin(best.end(from), List.of(returnTo));
                    continue;
                }
                return new Start(new Navigator(world, from, target, roads, outbound == null ? best : outbound, allowGaps, returnTo != null), null);
            }
        }
    }

    private static Route route(Spot from, List<Planner.Step> steps, Planner planner, List<Segment> segments,
            double[] times, List<Passed> passed, int ticks) {
        List<Roads.Piece> pieces = new ArrayList<>(steps.size());
        double cost = ticks;
        Spot at = from;
        for (Planner.Step step : steps) {
            Roads.Piece piece = planner.known(at, step);
            if (piece != null) {
                cost += step.ticks() * piece.penalty();
            }
            pieces.add(piece);
            at = step.spot();
        }
        return new Route(steps, pieces, segments, times, passed, ticks, cost);
    }

    public record Start(Navigator navigator, Outcome refused) {
    }

    /** A way from the cell the body stands in to the target cell (along known roads when quicker), or a reason there is none. */
    public static Start start(World world, BlockPos from, BlockPos target, Roads roads) {
        return start(world, from, target, roads, true);
    }

    /** A way without gaps must stay on connected ground, even when a remembered road crosses a gap. */
    public static Start start(World world, BlockPos from, BlockPos target, Roads roads, boolean allowGaps) {
        return start(world, from, target, roads, allowGaps, false);
    }

    /** A trip there and back needs an independently executable route back, including any required detour. */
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
        Jump jump = Jump.find(world, state(world, body), goal);
        if (jump == null || !jump.first().jump()) {
            return null;
        }
        List<Planner.Step> steps = List.of(new Planner.Step(goal, Planner.Kind.JUMP, jump.ticks()));
        Route route = new Route(steps, java.util.Collections.singletonList(null), segments(world, Spot.ground(from), steps),
                new double[]{jump.ticks()}, List.of(new Passed()), jump.ticks(), jump.ticks());
        return new Navigator(world, Spot.ground(from), goal, null, route, false, false);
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
    static List<Segment> segments(World world, Spot from, List<Planner.Step> steps) {
        List<Segment> out = new ArrayList<>();
        Spot at = from;
        for (int i = 0; i < steps.size(); i++) {
            Planner.Step step = steps.get(i);
            boolean clings = step.kind() == Planner.Kind.CLING;
            Vec3 a = clings ? held(world, at) : Vec3.atBottomCenterOf(at.pos());
            Vec3 b = clings ? held(world, step.spot()) : Vec3.atBottomCenterOf(step.to());
            Vec3 edge = clings ? Surfaces.edge(world, a, at, b, step.spot()) : null;
            Vec3 lane = step.kind() == Planner.Kind.WALK ? lane(world, at.pos(), step.to()) : null;
            Segment last = out.isEmpty() ? null : out.get(out.size() - 1);
            boolean straight = step.kind() == Planner.Kind.WALK || step.kind() == Planner.Kind.DIAGONAL
                    || clings && last != null && last.off() == last.support() && last.support() == step.support() && last.edge() == null && edge == null;
            if (last != null && straight && last.kind() == step.kind() && sameWay(last.to().subtract(last.from()), b.subtract(a), clings)
                    && (lane == null || last.lane() == null || lane.equals(last.lane()))) {
                Segment run = lane != null && last.lane() == null ? last.along(lane) : last;
                out.set(out.size() - 1, run.upTo(run.lane() == null ? b : b.add(run.lane()), last.ticks() + step.ticks(), i));
            } else {
                Segment next = new Segment(step.kind(), a, b, step.ticks(), i, i, at.support(), step.support(), edge, null);
                out.add(lane == null ? next : next.along(lane));
            }
            at = step.spot();
        }
        return out;
    }

    /** Off the middle to the side of the way, for a door in either cell; null where the middle does. */
    private static Vec3 lane(World world, BlockPos from, BlockPos to) {
        for (BlockPos cell : List.of(to, from)) {
            Vec3 lane = world.lane(cell);
            if (lane != null) {
                Vec3 aside = to.getX() == from.getX() ? new Vec3(lane.x, 0, 0) : new Vec3(0, 0, lane.z);
                if (aside.lengthSqr() > 0) {
                    return aside;
                }
            }
        }
        return null;
    }

    private static Vec3 held(World world, Spot spot) {
        Vec3 feet = Surfaces.feet(world, spot);
        return feet != null ? feet : Vec3.atBottomCenterOf(spot.pos());
    }

    private static boolean sameWay(Vec3 u, Vec3 v, boolean upToo) {
        Vec3 plane = new Vec3(1, upToo ? 1 : 0, 1);
        return u.multiply(plane).normalize().dot(v.multiply(plane).normalize()) > 0.999;
    }

    /** The least height there is for the body on a segment, up to its own. */
    public double clearance(int segment) {
        return passed.get(segment).room();
    }

    /** What is left of the way as foreseen: the feet on every tick, jumps and falls included. */
    public List<Vec3> course() {
        return courseFrom(index, ticks - trackedFrom);
    }

    private List<Vec3> courseFrom(int segment, int tick) {
        List<Vec3> course = new ArrayList<>();
        for (int i = segment; i < segments.size(); i++) {
            List<Vec3> track = passed.get(i).track();
            for (Vec3 feet : track.subList(Math.min(i == segment ? tick : 0, track.size()), track.size())) {
                // A segment cut short keeps the track of the whole.
                if (i == segments.size() - 1 && progress(feet, segments.get(i)) > 1) {
                    break;
                }
                course.add(feet);
            }
        }
        return course;
    }

    private List<Vec3> dropped = List.of();

    /** The part of the way last given up because blocks changed, as {@link #course} had it; a new list each time. */
    public List<Vec3> dropped() {
        return dropped;
    }

    private static final int NOWHERE = -1;
    /** The first try for a joint is so many ticks ahead of the body: the closer it is, the sooner the body turns. */
    private static final double TURN_LEAD = 6;
    private static final double MOST_TURN_LEAD = 48;
    /** A search that has looked at so many places is dropped when the target moves on. */
    private static final int PATIENCE = 1200;
    /** The move after which the way to a new target goes off, while the old way is still whole. */
    private int turnAt = NOWHERE;
    private double turnLead = TURN_LEAD;
    private BlockPos formerTarget;
    private Outcome turned;

    /**
     * Another place to go to, on the run: the way there is looked for from a foothold ahead of the body, and until it is
     * found the body goes on by the old one. Who the place belongs to and why it moved is not asked. When there is no way
     * there the old target stays ({@link #refusal} tells why).
     *
     * @return false while the search before is still on, or when the way is at its end: then ask again, or for a new way
     */
    public boolean aim(Body body, BlockPos place) {
        if (place.equals(target)) {
            return true;
        }
        if (index >= segments.size() || pending != null || rest != null || seat != null || landing > 0
                || ahead != null && (turnAt == NOWHERE || ahead.searched() < PATIENCE)) {
            return false;
        }
        formerTarget = turnAt == NOWHERE ? target : formerTarget;
        target = place;
        turned = null;
        turnFrom(body);
        return true;
    }

    /** Why there was no way to the place last aimed at, or null. */
    public Outcome refusal() {
        return turned;
    }

    private void turnFrom(Body body) {
        turnAt = joint(body, stepUnderWay(body), steps.size() - 1, turnLead);
        ahead = request(steps.get(turnAt).spot());
        exact.forEach((from, moves) -> moves.forEach(move -> ahead.leaveOut(from, move)));
    }

    /** The speed asked for and not yet taken on, else 0. */
    private double asked;
    /** The tick of the walk the speed was last changed on. */
    private int pacedAt = -PACE_REST;
    /** A new speed has the whole way foreseen anew, so one that changes all the time is taken on only so often. */
    private static final int PACE_REST = 10;
    /** The tick of the segment under way its foreseen course begins at. */
    private int trackedFrom;

    /**
     * Another speed on the run, in blocks a tick ({@link MovementProfile#running}); the shares by height and for climbing
     * stay. Taken on at the next step on firm ground, never in a jump, and then the rest of the way is foreseen anew: what
     * cannot be done at the new speed is gone round. The walks to come need {@link World#running}.
     */
    public void running(double speed) {
        world.profile().running(speed);
        asked = speed;
    }

    /** The speed the body goes at now. */
    public double speed() {
        return world.profile().speed();
    }

    private Outcome changePace(Body body) {
        double before = world.profile().speed();
        if (asked == before) {
            asked = 0;
            return null;
        }
        Drive same = drive.copy();
        if (!rehearsed || total - pacedAt < PACE_REST || !rooted(body) || ticks > 0 && (same == null || !strides(segments.get(index).kind()))) {
            return null;
        }
        world = world.running(asked);
        asked = 0;
        pacedAt = total;
        double times = before / world.profile().speed();
        segments = new ArrayList<>(segments.stream().map(seg -> seg.slower(times)).toList());
        double[] each = new double[segments.size()];
        List<Passed> seen = new ArrayList<>(passed.subList(0, index));
        int failed = forecast(Passages.forecast(world, steps), segments, each, state(world, body), seen, ticks > 0 ? same : new Drive(), index, segments.size()).failed();
        foreseenEach = foreseenEach.clone();
        for (int i = index; i < each.length; i++) {
            foreseenEach[i] = each[i] > 0 ? each[i] + (i == index ? ticks : 0) : Math.max(foreseenEach[i], segments.get(i).ticks());
        }
        seen.addAll(passed.subList(seen.size(), passed.size()));
        passed = seen;
        trackedFrom = ticks;
        foresee();
        if (failed >= 0) {
            return turnOff(body, failed, steps.get(failed).kind() + " to " + steps.get(failed).to().toShortString() + " does not hold at the new speed");
        }
        if (ahead != null || rest != null) {
            // Looked for at the speed before.
            rest = null;
            ahead = request(steps.get(turnAt == NOWHERE ? steps.size() - 1 : turnAt).spot());
            exact.forEach((from, moves) -> moves.forEach(move -> ahead.leaveOut(from, move)));
        }
        return null;
    }

    /** Whether a move is gone step by step, so the speed may change in the middle of it. */
    private static boolean strides(Planner.Kind kind) {
        return switch (kind) {
            case WALK, DIAGONAL, CLING -> true;
            default -> false;
        };
    }

    /** The way to the new target is there, or there is none. */
    private void turn(Body body, Start found) {
        if (found.refused() != null) {
            turned = found.refused();
            target = formerTarget;
            turnAt = NOWHERE;
            return;
        }
        if (stepUnderWay(body) > turnAt) {
            // It ran past the joint meanwhile.
            turnLead = Math.min(MOST_TURN_LEAD, turnLead * 2);
            turnFrom(body);
            return;
        }
        turnLead = TURN_LEAD;
        if (turnAt < steps.size() - 1) {
            cut(turnAt);
        }
        turnAt = NOWHERE;
        turns++;
        rest = found.navigator().route;
    }

    private Request request(Spot from) {
        return new Request(world, from, target, roads, allowGaps, needsReturn ? origin : null);
    }

    /** One tick of the way: null while under way, else how it ended. */
    public Outcome tick(Body body) {
        total++;
        passages.closeBehind(body, false);
        if (body.entity().getY() < world.level().getMinBuildHeight() + 1) {
            return end(body, new Outcome(Reason.OUT_OF_WORLD, "fell out of the world"));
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
            Outcome cut = asked > 0 ? changePace(body) : null;
            if (cut == null && pending == null) {
                cut = lookAhead(body);
            }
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
                if (turnAt != NOWHERE) {
                    turn(body, found);
                } else {
                    rest = found.refused() == null ? found.navigator().route : null;
                    lost = rest == null;
                }
            }
        }
        if (rest != null) {
            join(body);
        }
        return null;
    }

    /** The first move of the way that no longer holds, or -1. The next segments are looked at always, one of the farther ones in turn. */
    private int broken(Body body) {
        if (passed.get(index).changed(world.level()) && rooted(body)) {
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
        Forecast forecast = forecast(open(seg), segments, new double[segments.size()], state(world, body), null, same, index, index + 1);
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
        Forecast forecast = forecast(open(seg), segments, new double[segments.size()], begins(world, seg), null, new Drive(), segment, segment + 1);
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
            case CLING -> Surfaces.feet(world, steps.get(step).spot()) != null;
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
        trust(broken, false);
        return turnOff(body, broken, "ground changed ahead on the way to " + steps.get(broken).to().toShortString());
    }

    private Outcome turnOff(Body body, int broken, String why) {
        int under = stepUnderWay(body);
        if (broken == under || broken == under + 1 && body.entity().onGround()
                && horizontal(body.entity().position(), Vec3.atBottomCenterOf(steps.get(under).to())) < ROOM_TO_BRAKE) {
            return replan(body, why, false);
        }
        int joint = joint(body, under, broken - 1, LEAD);
        TrodLine.LOGGER.info("[nav] {}; the rest is looked for from {} on the run", why, steps.get(joint).to().toShortString());
        drop(broken);
        cut(joint);
        lookFrom(steps.get(joint).spot());
        return null;
    }

    private void drop(int broken) {
        for (int i = index; i < segments.size(); i++) {
            if (segments.get(i).last() >= broken) {
                dropped = courseFrom(i, i == index ? ticks - trackedFrom : 0);
                return;
            }
        }
    }

    private void lookFrom(Spot spot) {
        turns++;
        rest = null;
        lost = false;
        turnAt = NOWHERE;
        ahead = request(spot);
        exact.forEach((from, moves) -> moves.forEach(move -> ahead.leaveOut(from, move)));
    }

    /** The first foothold far enough before the body for a search to end in time, else the last whole one. */
    private int joint(Body body, int under, int last, double lead) {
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
                if (step >= under && left >= lead && (seg.clings() ? firm(step) : world.canLand(cell))
                        && (step > under || seg.clings() || horizontal(body.entity().position(), Vec3.atBottomCenterOf(cell)) >= ROOM_TO_BRAKE)) {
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
            segments.set(ending, seg.upTo(seg.clings() ? seg.from().lerp(seg.to(), share) : Vec3.atBottomCenterOf(steps.get(last).to())
                    .add(seg.lane() == null ? Vec3.ZERO : seg.lane()), seg.ticks() * share, last));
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
            ways.add(seg.later(steps.size()));
        }
        int settled = Math.min(ways.size(), segments.size() + SETTLED_AFTER);
        if (forecast(Passages.forecast(world, joined.subList(0, ways.get(settled - 1).last() + 1)), ways, new double[ways.size()], state(world, body), null,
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
        idle(body);
        if (!rooted(body) && !body.entity().isInWater()) {
            return null;
        }
        carried = true;
        if (rest != null) {
            // From a stand here it is as it was foreseen.
            Route found = rest;
            rest = null;
            follow(spot(world, body), found);
            return segments.isEmpty() ? arrived(body) : null;
        }
        boolean fromHere = turnAt == NOWHERE || turnAt == steps.size() - 1;
        pending = ahead != null && fromHere ? ahead : request(spot(world, body));
        ahead = null;
        turnAt = NOWHERE;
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
                return end(body, new Outcome(Reason.SEAT, "it is taken in again and again by " + what + " at " + body.entity().blockPosition().toShortString()));
            }
        }
        Vec3 ahead = index < segments.size() ? segments.get(index).to() : Vec3.atBottomCenterOf(target);
        return seat.leave(body, ahead) ? null
                : end(body, new Outcome(Reason.SEAT, what + " at " + body.entity().blockPosition().toShortString() + " does not let it out"));
    }

    /** The steps to the middle of the cell a move starts from, for a body that stands at its edge. */
    private Parkour centring;
    private boolean centred;

    /** Off the middle by more than a move allows for, or beside the cell on something lower: goes there first, once a move. */
    private boolean centre(Body body, Segment seg) {
        if (seg.clings()) {
            return false;
        }
        if (centring == null) {
            Vec3 at = body.entity().position();
            Vec3 middle = seg.from().with(Direction.Axis.Y, world.floor(stepFrom(seg.first()).pos()));
            double off = horizontal(at, middle);
            double level = Math.abs(at.y - middle.y);
            if (centred || !body.entity().onGround() || body.entity().isInWater() || off > MOST_CENTRING || level > Physics.STEP
                    || off <= START_SLACK && (index > 0 || level < LEVEL)) {
                return false;
            }
            centred = true;
            centring = Parkour.centre(world, state(world, body), middle);
        }
        Input keys = centring == null ? Drive.MISSED : centring.next(state(world, body));
        if (keys == Drive.MISSED || keys == Drive.DONE) {
            centring = null;
            return false;
        }
        drive(body, keys);
        return true;
    }

    /** The search takes the body for one in the very middle of its cell, and few stand so exactly. */
    private static final double EXACT = 0.005;
    /** Ways looked for in vain before it goes as it is. */
    private static final int MOST_REHEARSALS = 5;
    private boolean rehearsed;
    /** Moves that hold from the middle only, for as long as this way is walked. */
    private final Map<Spot, List<Planner.Step>> exact = new HashMap<>();
    /** The way to go after all if there is no other. */
    private Route spare;
    private Spot spareFrom;

    /** Drives the whole way in the model once more from where the body really is; false when another is looked for. */
    private boolean rehearse(Body body) {
        rehearsed = true;
        if (exact.size() >= MOST_REHEARSALS || !body.entity().onGround() || horizontal(body.entity().position(), segments.getFirst().from()) < EXACT) {
            return true;
        }
        int failed = forecast(Passages.forecast(world, steps), segments, new double[segments.size()], state(world, body)).failed();
        if (failed < 0) {
            return true;
        }
        Spot at = stepFrom(failed);
        TrodLine.LOGGER.info("[nav] {} from {} to {} does not hold from {}", steps.get(failed).kind(), at.pos().toShortString(),
                steps.get(failed).to().toShortString(), fmt(body.entity().position()));
        exact.computeIfAbsent(at, k -> new ArrayList<>()).add(steps.get(failed));
        spare = route;
        spareFrom = routeStart;
        pending = request(routeStart);
        exact.forEach((from, moves) -> moves.forEach(move -> pending.leaveOut(from, move)));
        idle(body);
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
                    idle(body);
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
        if (ticks > limit(expected, world)) {
            return replan(body, seg.kind().name().toLowerCase() + " to " + fmt(seg.to()) + " took over " + (ticks - 1) + " ticks (foreseen "
                    + Math.round(expected) + ")", true);
        }
        Input keys = drive.keys(seg, following(segments, index), state(world, body), body.entity().isInWater(), world);
        if (keys == Drive.CONTINUE) {
            // The landing tick belongs to the next takeoff. Do not repeat the last air input.
            ticks--;
            next(body);
            return advance(body);
        }
        if (keys == Drive.DONE) {
            if (body.keys() != null && body.keys().jump()) {
                idle(body);
            }
            return next(body);
        }
        if (keys == Drive.MISSED) {
            return replan(body, (strides(seg.kind()) ? "fell on the way to " : "unsafe jump to ") + fmt(seg.to()) + " from " + fmt(body.entity().position()), true);
        }
        drive(body, keys);
        return null;
    }

    /** Hands over the keys with the height there is for the body where they take it on this tick, as the model has it. */
    private void drive(Body body, Input keys) {
        Input now = keys.at(world.profile().speed());
        body.drive(world.profile().bends() ? now.under(Physics.room(settled(state(world, body)), keys, world)) : now);
    }

    /** The game drops motion too small to see before it moves the body. */
    private static Physics.State settled(Physics.State s) {
        Physics.settle(s);
        return s;
    }

    /** Stands, or hangs on where it is. */
    private void idle(Body body) {
        float yaw = body.entity().getYRot();
        drive(body, clings(body) ? Input.cling(yaw, body.keys().grip().support(), Vec3.ZERO) : Input.still(yaw));
    }

    private static boolean clings(Body body) {
        return body.keys() != null && body.keys().clings();
    }

    /** On something that holds it up. */
    private static boolean rooted(Body body) {
        return body.entity().onGround() || clings(body);
    }

    /** Where the body is, and what it is held up by. */
    private static Spot spot(World world, Body body) {
        var entity = body.entity();
        if (clings(body)) {
            Spot held = new Spot(World.cellOf(entity.getX(), entity.getY(), entity.getZ()), body.keys().grip().support());
            if (Surfaces.feet(world, held) != null) {
                return held;
            }
        }
        return Spot.ground(World.bodyCell(world, entity.getX(), entity.getY(), entity.getZ()));
    }

    /** A straight run can cover many blocks. Check the next footholds while there is still room to brake. */
    private boolean supportAhead(Body body, Segment seg) {
        if (seg.kind() == Planner.Kind.SWIM) {
            BlockPos cell = steps.get(seg.last()).to();
            return world.swimmable(cell) || world.afloat(cell) && !world.swimmable(stepFrom(seg.last()).pos());
        }
        if (seg.clings()) {
            return firm(stepUnderWay(body));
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
        Vec3 along = seg.to().subtract(seg.from()).multiply(1, seg.clings() ? 1 : 0, 1);
        return along.lengthSqr() == 0 ? 0 : position.subtract(seg.from()).dot(along) / along.lengthSqr();
    }

    private static Segment following(List<Segment> segments, int index) {
        return index + 1 < segments.size() ? segments.get(index + 1) : null;
    }

    private static double limit(double foreseen, World world) {
        return foreseen * SLOW + GRACE / world.profile().slowest();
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
        private boolean pastEdge;
        /** Off the line of a run by more than this, a body that has run into something goes back to the line first. */
        private static final double OFF_LINE = 0.05;
        private static final double BACK_TO_LINE = 0.3;
        /** Close enough to a point on a wall: the rest is made up on the next stretch. */
        private static final double AT_POINT = 0.01;
        private static final int MOST_HOP = 20;
        /** So far under a walk, in blocks, no step down it makes takes it. */
        private static final double FALLEN = 1.2;
        /** Ticks ahead it looks whether it slides off: far enough to steer back, and near enough that only sneaking helps. */
        private static final int COAST = 12;
        private static final int SLIDE = 3;

        /** For the model to go on from the middle of a segment; null when its keys were worked out beforehand. */
        Drive copy() {
            if (maneuver != null) {
                return null;
            }
            Drive copy = new Drive();
            copy.leftGround = leftGround;
            copy.aligning = aligning;
            copy.pastEdge = pastEdge;
            return copy;
        }

        Input keys(Segment seg, Segment following, Physics.State s, boolean wet, World terrain) {
            float yaw = Planner.yaw(seg.to().x - s.x, seg.to().z - s.z);
            double left = Math.hypot(seg.to().x - s.x, seg.to().z - s.z);
            switch (seg.kind()) {
                case WALK, DIAGONAL -> {
                    if (fell(s, seg)) {
                        return MISSED;
                    }
                    if (following == null) {
                        if (left < PASS && Math.hypot(s.vx, s.vz) < 0.05) {
                            return DONE;
                        }
                        return coastsTo(s, yaw, left, terrain) ? Input.still(yaw) : run(s, seg, yaw, left, terrain);
                    }
                    // A wider body has to be nearer to the line of the next stretch.
                    // Beside a door it turns off only once it is out from between the panel and the wall.
                    if (seg.lane() == null && left < PASS - (s.body.halfWidth() - Physics.HALF_WIDTH) || passed(s, seg)) {
                        return DONE;
                    }
                    return run(s, seg, yaw, left, terrain);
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
                case CLING -> {
                    return cling(s, seg, following);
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
                        return leftGround ? Jump.land(terrain, s, goal, terrain.floor(goal)) : Input.still(yaw);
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

        /** On along the line. A shoulder caught on a post beside it would hold the body there: it goes sideways first. */
        private static Input run(Physics.State s, Segment seg, float yaw, double left, World terrain) {
            Input keys = stride(s, seg, yaw, left, terrain);
            if (!s.onGround || terrain.friction(s.soleX, s.y, s.soleZ) <= Physics.FRICTION || !slidesOff(s, keys, COAST, terrain)) {
                return keys;
            }
            Input back = Input.sprint(ontoLine(s, seg, terrain));
            return slidesOff(s, back, SLIDE, terrain) ? Input.creep(back.yaw()) : back;
        }

        /** Over the edge or through a block that went from under it: what it walked on is well above it. */
        private static boolean fell(Physics.State s, Segment seg) {
            return !s.onGround && s.y < Math.min(seg.from().y, seg.to().y) - FALLEN;
        }

        /**
         * On ice a body goes on the way it went, whatever the keys say, and past a turn there may be no ground. When these
         * keys take it over the edge it steers back onto its line, and at the very edge it sneaks, as a player does.
         */
        private static boolean slidesOff(Physics.State s, Input keys, int ticks, World terrain) {
            Physics.State c = s.copy();
            for (int t = 0; t < ticks; t++) {
                Physics.step(c, keys, terrain);
                // Slime throws a body up a hair on every other tick, and that is no fall.
                if (!c.onGround && c.y < s.y) {
                    return true;
                }
            }
            return false;
        }

        /** Turned aside by so much that it comes to rest on the line, with what it still slides counted in. */
        private static float ontoLine(Physics.State s, Segment seg, World terrain) {
            Vec3 along = seg.to().subtract(seg.from()).multiply(1, 0, 1).normalize();
            float friction = terrain.friction(s.soleX, s.y, s.soleZ);
            double off = (s.z - seg.from().z) * along.x - (s.x - seg.from().x) * along.z;
            double drift = (s.vz * along.x - s.vx * along.z) / (1 - friction * Physics.AIR_FRICTION);
            double push = Physics.INPUT_SCALE * s.body.groundSpeed(true) * Physics.groundPush(friction);
            double aside = Mth.clamp(-(off + drift) / push, -1, 1);
            double ahead = Math.sqrt(1 - aside * aside);
            return Planner.yaw(along.x * ahead - along.z * aside, along.z * ahead + along.x * aside);
        }

        private static Input stride(Physics.State s, Segment seg, float yaw, double left, World terrain) {
            if (seg.lane() != null) {
                return Input.sprint(inLine(s, seg, terrain));
            }
            if (s.horizontalCollision) {
                Vec3 along = seg.to().subtract(seg.from()).multiply(1, 0, 1).normalize();
                double gone = (s.x - seg.from().x) * along.x + (s.z - seg.from().z) * along.z;
                double offX = seg.from().x + along.x * gone - s.x;
                double offZ = seg.from().z + along.z * gone - s.z;
                if (Math.hypot(offX, offZ) > OFF_LINE) {
                    double on = Math.min(left, BACK_TO_LINE);
                    return Input.sprint(Planner.yaw(offX + along.x * on, offZ + along.z * on));
                }
            }
            Input keys = Input.sprint(yaw);
            return s.body.sprintJump() && s.onGround && hops(s, keys, left, terrain) ? keys.jumping() : keys;
        }

        /** Turned aside by just so much that the body is on the line after this tick and stays there: a door leaves it a hair on each side. */
        private static float inLine(Physics.State s, Segment seg, World terrain) {
            Vec3 along = seg.to().subtract(seg.from()).multiply(1, 0, 1).normalize();
            double off = (s.z - seg.from().z) * along.x - (s.x - seg.from().x) * along.z;
            double drift = s.vz * along.x - s.vx * along.z;
            double push = Physics.INPUT_SCALE * (s.onGround
                    ? s.body.groundSpeed(true) * Physics.groundPush(terrain.friction(s.soleX, s.y, s.soleZ)) : s.body.airSpeed(true));
            double aside = Mth.clamp(-(off + drift) / push, -1, 1);
            double ahead = Math.sqrt(1 - aside * aside);
            return Planner.yaw(along.x * ahead - along.z * aside, along.z * ahead + along.x * aside);
        }

        /** Whether a jump on the run comes down on the same level with some of the run left, and touches nothing. */
        private static boolean hops(Physics.State s, Input keys, double left, World terrain) {
            Physics.State c = s.copy();
            Physics.step(c, keys.jumping(), terrain);
            for (int t = 0; t < MOST_HOP && !c.onGround; t++) {
                if (c.horizontalCollision || !terrain.safeInFlight(c)) {
                    return false;
                }
                Physics.step(c, keys, terrain);
            }
            return c.onGround && Math.abs(c.y - s.y) < LEVEL && Math.hypot(c.x - s.x, c.z - s.z) < left - 1;
        }

        /** Straight to the end, round an edge by way of the point past it, at the pace of the body. */
        private Input cling(Physics.State s, Segment seg, Segment following) {
            Vec3 at = new Vec3(s.x, s.y, s.z);
            if (seg.edge() != null && !pastEdge && at.distanceTo(seg.edge()) < AT_POINT) {
                pastEdge = true;
            }
            Vec3 goal = seg.edge() != null && !pastEdge ? seg.edge() : seg.to();
            Vec3 way = goal.subtract(at);
            double far = way.length();
            if (goal == seg.to() && far < AT_POINT) {
                return following == null ? DONE : CONTINUE;
            }
            double pace = s.body.climb();
            boolean level = way.horizontalDistanceSqr() > LEVEL * LEVEL;
            float yaw = level ? Planner.yaw(way.x, way.z)
                    : Planner.yaw(seg.support().getStepX() + seg.off().getStepX(), seg.support().getStepZ() + seg.off().getStepZ());
            return Input.cling(yaw, seg.support(), far <= pace ? way : way.scale(pace / far));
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
                : forecast(world, segments, each, begins(world, segments.getFirst()), passed, new Drive(), 0, segments.size());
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
            if (ticks > limit(seg.ticks(), world) || total > MOST_FORECAST) {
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

    /** The body still, where a segment begins. */
    private static Physics.State begins(World world, Segment seg) {
        Vec3 at = seg.from();
        if (seg.off() != Direction.DOWN) {
            return new Physics.State(world.profile(), at.x, at.y, at.z, false);
        }
        BlockPos cell = BlockPos.containing(at.x, at.y + 0.01, at.z);
        return world.standing(at.x, world.canLand(cell) ? world.floor(cell) : at.y, at.z);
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
        trackedFrom = 0;
        centred = false;
        return index >= segments.size() ? atTheEnd(body) : null;
    }

    private Outcome arrived(Body body) {
        if (roads != null && walked.size() == stepsFrom(origin) && walked.stream().noneMatch(step -> step.kind() == Planner.Kind.CLING)) {
            roads.remember(world.level(), origin, walked);
        }
        int changes = replans + turns;
        TrodLine.LOGGER.info("[nav] arrived in {} ticks (foreseen {}), {} new ways; segments taken/foreseen: {}", total,
                Math.round(foreseen), changes, went);
        return end(body, new Outcome(Reason.ARRIVED, "arrived at " + target.toShortString() + " in " + total + " ticks (foreseen "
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
        if (clings(body)) {
            idle(body);
        } else {
            drive(body, new Input(0, 0, body.entity().getYRot(), false, false, true));
        }
        TrodLine.LOGGER.info("[nav] {} after {} ticks; segments taken/foreseen so far: {}", why, total, went);
        if (index < segments.size()) {
            dropped = course();
            Segment failed = segments.get(index);
            for (int i = failed.first(); i <= failed.last(); i++) {
                trust(i, false);
            }
            if (moveFailed) {
                int worst = failed.first();
                double nearest = Double.MAX_VALUE;
                for (int i = failed.first(); i <= failed.last(); i++) {
                    double d = horizontal(body.entity().position(), Vec3.atBottomCenterOf(stepFrom(i).pos()));
                    if (d < nearest) {
                        nearest = d;
                        worst = i;
                    }
                }
                Planner.Failed.add(world.level(), world.profile(), stepFrom(worst).pos(), steps.get(worst).to());
            }
        }
        Spot here = spot(world, body);
        ahead = null;
        turnAt = NOWHERE;
        rest = null;
        lost = false;
        if (vain < MOST_REPLANS && startsFrom(body, here)) {
            vain++;
            replans++;
            pending = request(here);
            return resume(body);
        }
        return end(body, new Outcome(Reason.STUCK, why + "; stopped at " + here.pos().toShortString()));
    }

    /** Ticks a body let out of a seat is given to come to a place a way can start from. */
    private static final int MOST_LANDING = 40;
    private int landing;
    /** Something else has moved the body midway: what it walked is no road from the start. */
    private boolean carried;

    /** A new way for a body that something else has moved: no move of its own failed, so none is held against it. */
    private Outcome lookAgain(Body body) {
        Spot here = spot(world, body);
        if (startsFrom(body, here)) {
            landing = 0;
            spare = null;
            pending = request(here);
            return resume(body);
        }
        idle(body);
        return --landing > 0 ? null : end(body, new Outcome(Reason.NO_FOOTING, "let out of a seat at " + here.pos().toShortString() + " with nothing firm under it"));
    }

    private boolean startsFrom(Body body, Spot here) {
        return here.onGround() ? body.entity().onGround() && world.canLand(here.pos()) || world.afloat(here.pos()) : clings(body);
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
        follow(next.routeStart, next.route);
        return segments.isEmpty() ? arrived(body) : null;
    }

    /** The cell a move of the way starts from. */
    private Spot stepFrom(int step) {
        return step == 0 ? routeStart : steps.get(step - 1).spot();
    }

    private Outcome end(Body body, Outcome outcome) {
        passages.closeBehind(body, true);
        if (outcome.ok() && clings(body)) {
            // Let go of, it would fall from where it was sent. Its owner drives it on, or gives it null to let it fall.
            idle(body);
        } else {
            body.drive(null);
        }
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

    private static Physics.State state(World world, Body body) {
        Physics.State s = new Physics.State(world.profile(), body.entity().getX(), body.entity().getY(), body.entity().getZ(), body.entity().onGround());
        Vec3 v = body.entity().getDeltaMovement();
        s.vx = v.x;
        s.vy = v.y;
        s.vz = v.z;
        s.horizontalCollision = body.entity().horizontalCollision;
        if (s.onGround && !world.holds(s.x, s.y, s.z)) {
            body.entity().mainSupportingBlockPos.ifPresent(left -> {
                s.soleX = left.getX() + 0.5;
                s.soleZ = left.getZ() + 0.5;
            });
        }
        return s;
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", v.x, v.y, v.z);
    }
}
