package io.github.lito130965.trodline;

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
 * diagonally), stepping up a block with a jump, walking off a ledge of up to three blocks, and jumping gaps. Every move is costed in game ticks, and every jump is tried in the physics model on the
 * real blocks first, so the plan holds only moves the body can make. What the body is and can do the world's
 * {@link MovementProfile} tells; one that holds on to walls and ceilings has the moves of {@link Surfaces} besides.
 */
public final class Planner {
    /** The kinds of move between two standing cells. */
    public enum Kind {
        WALK, DIAGONAL, ASCEND, DESCEND, JUMP,
        /** Swimming from water cell to water cell, or into water from the bank. */
        SWIM,
        /** Climbing out of water onto the bank. */
        EXIT,
        /** Keep the order stable: roads persist move ordinals. */
        SIDESTEP, CLIMB,
        /** A hop round the corner of a wall onto the next cell across it: a spiral staircase about its column. */
        CORNER,
        /** Along a wall or a ceiling, onto one or off it: for a body whose profile holds on to them. */
        CLING
    }

    /** One move: to this cell, by this kind, in about this many ticks, held up there from this side (down on the ground). */
    public record Step(BlockPos to, Kind kind, double ticks, Direction support) {
        public Step(BlockPos to, Kind kind, double ticks) {
            this(to, kind, ticks, Direction.DOWN);
        }

        Spot spot() {
            return new Spot(to, support);
        }
    }

    public record Plan(List<Step> steps, boolean complete, int searched) {
    }

    /** Highest drop a player walks off. */
    public static final int MOST_FALL = 3;
    /** Widest gap a player jumps. */
    public static final int MOST_GAP = 4;
    /** Dropping to a lower ledge gives enough air time for a sideways offset at full reach. */
    private static final int DROP_OFFSET = 2;
    /** Searching stops after this many cells, keeping the way to the nearest one reached. */
    private static final int MOST_SEARCHED = 30_000;
    /** The heuristic's ticks per block for a player: a little under a running jump's, so it never overestimates. */
    private static final double HEURISTIC = 2.8;
    /** Under a low roof a body that has to bend goes only when the way round is so much longer. */
    private static final double BENT = 1.4;

    /** How far past the nearest place reached the next one is looked for, to tell what is in the way. */
    private static final int OBSTACLE_REACH = 12;
    private static final int OBSTACLE_DOWN = 16;
    private static final int OBSTACLE_UP = 4;

    /** Each block is looked at once for a plan. */
    private World world;
    private final boolean allowGaps;
    private final Roads.Graph roads;
    private final Map<Spot, List<Step>> neighbors = new HashMap<>();
    private int remaining = MOST_SEARCHED;
    private record Edge(Spot from, Spot to, Kind kind) {}
    private final MovementProfile body;
    /** Ticks to run one block, straight and diagonally. */
    private final double block;
    private final double diagonal;
    private final double heuristic;
    /** Blocks from takeoff to landing on one level. */
    private final int reach;
    /** Whole blocks its best jump gets up. */
    private final int up;
    private final java.util.Set<Edge> rejected = new java.util.HashSet<>();

    /** A failed forecast belongs to this plan only. A real failed walk has its own, longer memory. */
    boolean reject(Spot from, Step step) {
        return rejected.add(new Edge(from, step.spot(), step.kind())) && remaining > 0;
    }

    /** Takes it back: the move holds after all, and was left out only to see what there is besides. */
    void allow(Spot from, Step step) {
        rejected.remove(new Edge(from, step.spot(), step.kind()));
    }

    public Planner(World world) {
        this(world, true, null);
    }

    Planner(World world, boolean allowGaps, Roads roads) {
        this.roads = roads == null ? null : roads.graph(world.level());
        this.world = world.remembering();
        this.allowGaps = allowGaps;
        body = world.profile();
        block = body.block();
        diagonal = block * Math.sqrt(2);
        heuristic = HEURISTIC * (block / MovementProfile.PLAYER.block()) / body.fastest();
        reach = body.maxGap() + 1;
        up = (int) body.maxRise();
    }

    /** A cell come to, or with a jump named a cell some untried jump may come to no sooner than this. */
    private record Node(Spot at, double cost, double estimate, Spot from, Step jump) {
    }

    /** What the jumps tried so far take, 0 for those the model refused. The others stand at the least they could take. */
    private final Map<Edge, Double> tried = new HashMap<>();

    /** How many places it has looked at. */
    int looked() {
        return MOST_SEARCHED - remaining;
    }

    /** How many jumps the model was asked about. */
    int asked() {
        return tried.size();
    }

    private boolean untried(Spot from, Step step) {
        return (step.kind() == Kind.JUMP || step.kind() == Kind.ASCEND) && !tried.containsKey(new Edge(from, step.spot(), step.kind()));
    }

    /** The jump as the model makes it, or null when it does not. Tried once for a plan and all the plans that follow a refusal. */
    private Step tried(Spot from, Step jump) {
        double ticks = tried.computeIfAbsent(new Edge(from, jump.spot(), jump.kind()), edge -> jumpTicks(from.pos(), jump.to()));
        return ticks > 0 ? new Step(jump.to(), jump.kind(), ticks) : null;
    }

    /**
     * Moves the body tried and failed lately, kept a while per world and left out of every way looked for meanwhile,
     * so a new way does not run into the same failure again (the place may change: a block broken, water drained).
     */
    public static final class Failed {
        /** How long a failed move stays out: five minutes of game time. */
        static final long KEEP = 6000;
        /** What one sort of body cannot do another may. */
        private record Where(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, MovementProfile body) {
        }

        private static final Map<Where, Map<Long, Long>> FAILED = new java.util.concurrent.ConcurrentHashMap<>();

        private Failed() {
        }

        private static long key(BlockPos from, BlockPos to) {
            return from.asLong() * 31 + to.asLong();
        }

        public static void add(net.minecraft.world.level.Level level, BlockPos from, BlockPos to) {
            add(level, MovementProfile.PLAYER, from, to);
        }

        public static void add(net.minecraft.world.level.Level level, MovementProfile body, BlockPos from, BlockPos to) {
            FAILED.computeIfAbsent(new Where(level.dimension(), body), k -> new java.util.concurrent.ConcurrentHashMap<>())
                    .put(key(from, to), level.getGameTime() + KEEP);
        }

        public static boolean has(net.minecraft.world.level.Level level, BlockPos from, BlockPos to) {
            return has(of(level, MovementProfile.PLAYER), level, from, to);
        }

        /** Those of one sort of body, or null: asked once for a search. */
        static Map<Long, Long> of(net.minecraft.world.level.Level level, MovementProfile body) {
            return FAILED.get(new Where(level.dimension(), body));
        }

        static boolean has(Map<Long, Long> failed, net.minecraft.world.level.Level level, BlockPos from, BlockPos to) {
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

    /** Normal movement resumes on the following server tick when the current slice runs out. */
    static final class Budget {
        private int left;
        long longestNode;
        private final long deadline;

        Budget(int nodes, long nanos) {
            left = nodes;
            deadline = System.nanoTime() + nanos;
        }

        static Budget unlimited() {
            return new Budget(Integer.MAX_VALUE, Long.MAX_VALUE);
        }

        boolean take() {
            return left-- > 0 && System.nanoTime() - deadline < 0;
        }
    }

    public Plan plan(BlockPos from, BlockPos to) {
        world = world.remembering();
        neighbors.clear();
        tried.clear();
        remaining = MOST_SEARCHED;
        return new Search(Spot.ground(from), List.of(to), false).advance(Budget.unlimited());
    }

    /** A single request shares its expansion budget and collision checks across route candidates. */
    final class Search {
        private final List<BlockPos> goals;
        private final boolean roadsOnly;
        private final Map<Spot, Double> best = new HashMap<>();
        private final Map<Spot, Step> came = new HashMap<>();
        private final Map<Spot, Spot> parent = new HashMap<>();
        private final PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.estimate, b.estimate));
        private final Map<Long, Long> failed = Failed.of(world.level(), body);
        private Spot nearest;
        private double nearestH;
        private int searched;

        Search(Spot from, List<BlockPos> goals, boolean roadsOnly) {
            this.goals = goals;
            this.roadsOnly = roadsOnly;
            best.put(from, 0.0);
            open.add(new Node(from, 0, estimate(from.pos()), null, null));
            nearest = from;
            nearestH = estimate(from.pos());
        }

        /** Whether it ended because it had looked at so many places, not because there were no more. */
        boolean atTheLimit() {
            return remaining <= 0;
        }

        /**
         * What the search stopped at, in words, once it has ended without the goal: the next place to stand beyond the
         * nearest one reached and what lies between, so whoever asked knows if a bridge, stairs or another goal is needed.
         */
        String obstacle() {
            if (atTheLimit()) {
                return "; the search ended at its limit of " + MOST_SEARCHED + " places";
            }
            BlockPos nearest = this.nearest.pos();
            // The one that makes the least detour of the way from here through it to the goal.
            BlockPos beyond = null;
            double shortest = Double.MAX_VALUE;
            for (BlockPos pos : BlockPos.betweenClosed(nearest.offset(-OBSTACLE_REACH, -OBSTACLE_DOWN, -OBSTACLE_REACH),
                    nearest.offset(OBSTACLE_REACH, OBSTACLE_UP, OBSTACLE_REACH))) {
                double left = estimate(pos);
                double detour = Math.sqrt(pos.distSqr(nearest)) * heuristic + left;
                if (detour < shortest && left < nearestH && world.loaded(pos) && world.standable(pos) && !best.containsKey(Spot.ground(pos))) {
                    beyond = pos.immutable();
                    shortest = detour;
                }
            }
            if (beyond == null) {
                return "";
            }
            int gap = Math.max(Math.abs(beyond.getX() - nearest.getX()), Math.abs(beyond.getZ() - nearest.getZ())) - 1;
            double rise = world.floor(beyond) - world.floor(nearest);
            List<String> between = new ArrayList<>();
            List<String> most = new ArrayList<>();
            if (gap > 0) {
                between.add(gap + (gap == 1 ? " block" : " blocks") + " across");
            }
            if (gap > body.maxGap()) {
                most.add("jumps " + body.maxGap() + " across");
            }
            if (Math.abs(rise) > Physics.STEP) {
                between.add(Math.round(Math.abs(rise)) + (rise > 0 ? " up" : " down"));
            }
            if (rise > body.maxRise()) {
                most.add("jumps " + (int) body.maxRise() + " up");
            } else if (rise < -body.maxDrop()) {
                most.add("falls " + body.maxDrop());
            }
            return "; past there the next place to stand is " + beyond.toShortString()
                    + (between.isEmpty() ? "" : ", " + String.join(" and ", between))
                    + (most.isEmpty() ? ", and no step or jump leads to it" : ", and it " + String.join(" and ", most) + " at most");
        }

        private double estimate(BlockPos at) {
            double distance = Double.MAX_VALUE;
            for (BlockPos goal : goals) {
                distance = Math.min(distance, at.distSqr(goal));
            }
            return Math.sqrt(distance) * heuristic;
        }

        Plan advance(Budget budget) {
            while (!open.isEmpty() && remaining > 0) {
                if (!budget.take()) {
                    return null;
                }
                Node node = open.poll();
                double known = best.getOrDefault(node.at, Double.MAX_VALUE);
                if (node.jump != null) {
                    // Its turn has come and nothing shorter leads there: only now is the model worth asking.
                    Step jump = node.cost < known ? tried(node.from, node.jump) : null;
                    if (jump != null) {
                        come(node.from, node.cost - node.jump.ticks() * weight(node.from, jump), jump);
                    }
                    continue;
                }
                if (node.cost > known) {
                    continue;
                }
                searched++;
                remaining--;
                if (isGoal(node.at)) {
                    return new Plan(back(node.at, came, parent), true, searched);
                }
                double nh = estimate(node.at.pos());
                if (nh < nearestH) {
                    nearestH = nh;
                    nearest = node.at;
                }
                if (roadsOnly && !roads.leaves(node.at.pos())) {
                    continue;
                }
                long started = Navigator.Request.PROFILE ? System.nanoTime() : 0;
                for (Step step : neighbors.computeIfAbsent(node.at, Planner.this::moves)) {
                    if (Failed.has(failed, world.level(), node.at.pos(), step.to())
                            || !rejected.isEmpty() && rejected.contains(new Edge(node.at, step.spot(), step.kind()))) {
                        continue;
                    }
                    if (roadsOnly) {
                        Roads.Piece piece = known(node.at, step);
                        if (piece == null || piece.distrusted()) {
                            continue;
                        }
                    }
                    double before = node.cost + turn(parent.get(node.at), node.at.pos(), step.to());
                    if (!untried(node.at, step)) {
                        Step done = step.kind() == Kind.JUMP || step.kind() == Kind.ASCEND ? tried(node.at, step) : step;
                        if (done != null) {
                            come(node.at, before, done);
                        }
                        continue;
                    }
                    double least = before + step.ticks() * weight(node.at, step);
                    if (least < best.getOrDefault(step.spot(), Double.MAX_VALUE)) {
                        open.add(new Node(step.spot(), least, least + estimate(step.to()), node.at, step));
                    }
                }
                if (Navigator.Request.PROFILE) {
                    budget.longestNode = Math.max(budget.longestNode, System.nanoTime() - started);
                }
            }
            return new Plan(back(nearest, came, parent), false, searched);
        }

        /** Beside a wall at a goal one can stand in is not there yet; a goal with no ground is come to on any side of it. */
        private boolean isGoal(Spot at) {
            return goals.contains(at.pos()) && (at.onGround() || !world.canLand(at.pos()));
        }

        /** To a cell by a move known to hold, if that is sooner than any way there before it. */
        private void come(Spot from, double before, Step step) {
            double cost = before + step.ticks() * weight(from, step);
            Spot to = step.spot();
            if (cost < best.getOrDefault(to, Double.MAX_VALUE)) {
                best.put(to, cost);
                came.put(to, step);
                parent.put(to, from);
                open.add(new Node(to, cost, cost + estimate(step.to()), null, null));
            }
        }
    }

    /** A known road's distrust makes its moves dearer. */
    private double weight(Spot at, Step step) {
        Roads.Piece piece = known(at, step);
        return piece == null ? 1 : 1 + piece.penalty();
    }

    /** Roads are kept of the ground only. */
    Roads.Piece known(Spot at, Step step) {
        return roads == null || step.kind() == Kind.CLING ? null : roads.match(at.pos(), step);
    }

    /** Turning redirects momentum. Estimate two ticks for a right angle, then simulate the full route. */
    private static double turn(Spot from, BlockPos at, BlockPos after) {
        BlockPos before = from == null ? null : from.pos();
        if (before == null) {
            return 0;
        }
        int x = at.getX() - before.getX();
        int z = at.getZ() - before.getZ();
        int dx = after.getX() - at.getX();
        int dz = after.getZ() - at.getZ();
        double length = Math.hypot(x, z) * Math.hypot(dx, dz);
        return length == 0 ? 0 : 2 * (1 - (x * dx + z * dz) / length);
    }

    private static List<Step> back(Spot end, Map<Spot, Step> came, Map<Spot, Spot> parent) {
        List<Step> steps = new ArrayList<>();
        for (Spot at = end; came.containsKey(at); at = parent.get(at)) {
            steps.add(came.get(at));
        }
        Collections.reverse(steps);
        return steps;
    }

    /**
     * Ticks to swim one block, as measured: 9 on still water in tests, 12 on average in natural ponds (4 to 34 as the
     * body bobs and the water flows). These search estimates are checked against the current in the route forecast.
     */
    static final double SWIM_BLOCK = 12;
    /**
     * Ticks to swim one block with a block right over the water's surface (leaves, a bridge): the head bumps it and
     * the body cannot float up, as measured (21 to 61, 45 on average in the open).
     */
    static final double SWIM_LOW = 45;
    /** Ticks to come to the middle of the water cell once in it, as measured: none, the drive counts it done on the way down. */
    static final double SWIM_SETTLE = 0;
    /** Ticks to climb out onto the bank, as measured (8 to 34, 20 on average). */
    static final double EXIT_TICKS = 20;

    /** The moves from a water cell: on through the water, or out onto a bank no higher than a jump from it. */
    private List<Step> swims(BlockPos at) {
        List<Step> moves = new ArrayList<>();
        // Caught by a current that runs off an edge: through more of it is the way out, if the forecast makes it.
        boolean caught = !world.swimmable(at);
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(d);
            if (!world.loaded(next)) {
                continue;
            }
            for (int dy = 1; dy >= -1; dy--) {
                BlockPos cell = next.above(dy);
                if ((world.swimmable(cell) || caught && world.afloat(cell))
                        && (dy <= 0 || world.water(at.above()) && world.open(at.getX(), at.getY() + 2, at.getZ()))) {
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

    private List<Step> moves(Spot at) {
        List<Step> moves = at.onGround() ? moves(at.pos()) : new ArrayList<>();
        Surfaces.moves(world, at, moves);
        return moves;
    }

    /** The moves a body standing at this cell can make, judged by the heights it stands on, not just the cells. */
    List<Step> moves(BlockPos at) {
        if (world.afloat(at)) {
            return swims(at);
        }
        List<Step> moves = new ArrayList<>();
        if (allowGaps && !body.walls()) {
            Parkour.ladders(world, at, moves);
        }
        double here = world.standable(at) || !world.doorway(at) ? world.floor(at) : at.getY();
        double slowdown = slowdown(at, here);
        boolean gaps = allowGaps && body.maxGap() > 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos next = at.relative(d);
            if (!world.loaded(next)) {
                continue;
            }
            if (allowGaps) {
                Parkour.fences(world, at, d, moves);
            }
            if (!world.standable(next) && world.doorway(next) && Math.abs(next.getY() - here) <= Physics.STEP) {
                moves.add(new Step(next, Kind.WALK, block / share(at, next)));
                continue;
            }
            BlockPos land = landing(at, next);
            if (land != null) {
                double rise = world.floor(land) - here;
                if (rise <= Physics.STEP && rise >= -Physics.STEP) {
                    moves.add(new Step(land, Kind.WALK, block * slowdown * bent(at, land)));
                } else if (rise > Physics.STEP) {
                    if (!world.full(land.below()) && walksUp(at, land)) {
                        moves.add(new Step(land, Kind.WALK, block * slowdown * bent(at, land)));
                    }
                    // Offered beside the walk: a turn on a stair may hold at a standstill only.
                    offerJump(at, land, Kind.ASCEND, moves);
                } else if (rise >= -body.maxDrop()) {
                    moves.add(new Step(land, Kind.DESCEND, block / share(at, land) + fallTicks((int) Math.ceil(-rise))));
                }
            }
            higher(at, next, Kind.ASCEND, moves);
            if (land == null && water(next) != null) {
                double ticks = enter(at, water(next));
                if (ticks > 0) {
                    moves.add(new Step(water(next), Kind.SWIM, ticks + SWIM_SETTLE));
                }
            }
            if (gaps && (land == null || world.floor(land) < here - Physics.STEP) && world.room(next)) {
                jumpsOver(at, d.getStepX(), d.getStepZ(), moves);
                staggeredJumps(at, d, moves);
            }
        }
        // Diagonals on about level ground, when both corners are clear for the whole body.
        Direction[] around = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
        for (int i = 0; i < 4; i++) {
            Direction a = around[i];
            Direction b = around[(i + 1) % 4];
            BlockPos next = at.relative(a).relative(b);
            if (!world.loaded(next)) {
                continue;
            }
            if (!world.room(at.relative(a)) || !world.room(at.relative(b))) {
                if (gaps) {
                    cornerHop(at, a, b, moves);
                    cornerHop(at, b, a, moves);
                }
                continue;
            }
            if (world.standable(next) && Math.abs(world.floor(next) - here) <= Physics.STEP) {
                moves.add(new Step(next, Kind.DIAGONAL, diagonal * slowdown * bent(at, next, at.relative(a), at.relative(b))));
            } else if (gaps) {
                // A raised corner needs a jump even when it touches the takeoff block.
                if (world.standable(next.above())) {
                    tryJump(at, next, moves);
                } else if (world.room(next)) {
                    jumpsOver(at, next.getX() - at.getX(), next.getZ() - at.getZ(), moves);
                }
            }
        }
        return moves;
    }

    /** Slime lets a body go this many times slower: 0.088 of a block a tick where it runs 0.28. */
    private static final double SPRINGY = 3.2;

    /** The steady speed on a slowing block follows v = acceleration + drag * speedFactor * v.
     * The full forecast also includes the inertia brought onto and off the block. */
    private double slowdown(BlockPos at, double floor) {
        if (world.springy(at.getX() + 0.5, floor, at.getZ() + 0.5)) {
            return SPRINGY;
        }
        double factor = world.speedFactor(at.getX() + 0.5, floor, at.getZ() + 0.5);
        double drag = Physics.FRICTION * Physics.AIR_FRICTION;
        return Math.max(1, (1 - drag * factor) / (1 - drag));
    }

    /**
     * Where a body going from one cell into the next column ends up standing: the highest standing cell in that column
     * from a block up to the farthest drop, with open air between (no ceiling in the way of the body).
     */
    private BlockPos landing(BlockPos at, BlockPos next) {
        BlockPos up = next.above();
        if (world.standable(up) && world.openOver(next)) {
            return up;
        }
        for (int down = 0; down <= body.maxDrop() + 1; down++) {
            BlockPos cell = next.below(down);
            if (world.standable(cell)) {
                return cell;
            }
            if (!world.open(cell.getX(), cell.getY(), cell.getZ()) || down == 0 && !world.room(next)) {
                return null;
            }
        }
        return null;
    }

    /** How much dearer a move is where the body cannot stand upright, and where it is slower for that. */
    private double bent(BlockPos from, BlockPos feet, BlockPos... corners) {
        return (world.upright(feet) ? 1 : BENT) / share(from, feet, corners);
    }

    /** What the lowest place of a move leaves of the speed: the body stoops before a roof, and beside one when it cuts the corner. */
    private double share(BlockPos from, BlockPos to, BlockPos... corners) {
        if (body.paces().isEmpty()) {
            return 1;
        }
        double share = Math.min(body.share(world.height(from)), body.share(world.height(to)));
        for (BlockPos corner : corners) {
            share = Math.min(share, body.share(world.height(corner)));
        }
        return share;
    }

    /**
     * The water cell a body walking off into this column comes to swim in, if the column holds water within a drop:
     * the body goes in at its standing height, so the column needs room for its head there too.
     */
    private BlockPos water(BlockPos next) {
        if (!world.open(next.getX(), next.getY() + 1, next.getZ())) {
            return null;
        }
        for (int down = 0; down <= body.maxDrop(); down++) {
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
        float yaw = yaw(water.getX() - at.getX(), water.getZ() - at.getZ());
        Physics.State s = world.standing(at);
        double ticks = 0;
        for (int t = 0; t < ENTER_TICKS; t++) {
            Physics.step(s, Input.walk(yaw), world);
            if (Mth.floor(s.x) == water.getX() && Mth.floor(s.z) == water.getZ() && s.y < water.getY() + WATER_TOP) {
                ticks = t + 1;
                break;
            }
        }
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

    /** Each open edge owns the offsets closer to its normal than to either perpendicular.
     * Equal offsets already belong to the diagonal rays. Check each arc independently. */
    private void staggeredJumps(BlockPos at, Direction forward, List<Step> moves) {
        Direction side = forward.getClockWise();
        for (int ahead = 2; ahead <= reach; ahead++) {
            BlockPos center = at.relative(forward, ahead);
            for (int offset = 1; offset < ahead && ahead * ahead + offset * offset <= reach * reach + DROP_OFFSET * DROP_OFFSET; offset++) {
                BlockPos left = center.relative(side, -offset);
                BlockPos right = center.relative(side, offset);
                if (world.loaded(left)) {
                    tryJump(at, left, moves);
                }
                if (world.loaded(right)) {
                    tryJump(at, right, moves);
                }
            }
        }
    }

    /** One side of the corner is a wall and the other is air: past the wall by the open side. With ground there it walks. */
    private void cornerHop(BlockPos at, Direction open, Direction wall, List<Step> moves) {
        BlockPos beside = at.relative(open);
        if (!world.room(beside) || world.room(at.relative(wall))) {
            return;
        }
        BlockPos ground = landing(at, beside);
        if (ground != null && Math.abs(world.floor(ground) - world.floor(at)) <= Physics.STEP) {
            return;
        }
        BlockPos land = landing(at, beside.relative(wall));
        if (land != null) {
            Parkour.corner(world, at, land, moves);
        }
    }

    private void tryJump(BlockPos at, BlockPos column, List<Step> moves) {
        BlockPos land = world.fenceTop(column) ? column : landing(at, column);
        if (land != null && (at.distSqr(column) <= reach * reach || world.floor(land) < world.floor(at))) {
            offerJump(at, land, Kind.JUMP, moves);
        }
        if (at.distSqr(column) <= reach * reach) {
            higher(at, column, Kind.JUMP, moves);
        }
    }

    /** Places in a column that only a jump of more than a block gets up to. The model decides what lies in the way. */
    private void higher(BlockPos at, BlockPos column, Kind kind, List<Step> moves) {
        for (int rise = 2; rise <= up; rise++) {
            BlockPos ledge = column.above(rise);
            if (world.standable(ledge)) {
                offerJump(at, ledge, kind, moves);
            }
        }
    }

    /** Consider each landing, including jumps over a walkable depression. Physics decides reach. */
    private void jumpsOver(BlockPos at, int dx, int dz, List<Step> moves) {
        for (int distance = 2; distance * Math.hypot(dx, dz) <= reach; distance++) {
            BlockPos column = at.offset(dx * distance, 0, dz * distance);
            if (!world.loaded(column)) {
                break;
            }
            tryJump(at, column, moves);
            if (!world.room(column)) {
                break;
            }
        }
    }

    /** Most ticks one block of a walk upwards may take in the model, from a standstill. */
    private static final int WALK_UP_TICKS = 12;

    /**
     * Whether a block's own steps carry a walking body a whole block up without a jump, as a stair's two halves do
     * from its low side. Tried in the model, so a stair's back or side, which stops the body, stays a jump.
     */
    private boolean walksUp(BlockPos at, BlockPos land) {
        double floor = world.floor(land);
        Input ahead = Input.sprint(yaw(land.getX() - at.getX(), land.getZ() - at.getZ()));
        Physics.State s = world.standing(at);
        for (int tick = 0; tick < WALK_UP_TICKS; tick++) {
            Physics.step(s, ahead, world);
            if (!s.onGround || s.horizontalCollision || !world.safeInFlight(s)) {
                return false;
            }
            if (Mth.floor(s.x) == land.getX() && Mth.floor(s.z) == land.getZ() && Math.abs(s.y - floor) < LEVEL_WITH) {
                return true;
            }
        }
        return false;
    }

    private static final double LEVEL_WITH = 0.01;

    /**
     * Adds a jump the model has not been asked about yet, at the least it could take: a free arc's time, and no less
     * than the search counts for the distance. A ceiling cuts an arc short, so under one only the distance counts.
     */
    private void offerJump(BlockPos at, BlockPos land, Kind kind, List<Step> moves) {
        int free = Jump.leastTicks(world, at, land);
        if (free == 0) {
            return;
        }
        double far = Math.sqrt(at.distSqr(land)) * heuristic;
        moves.add(new Step(land, kind, clearAbove(at) && clearAbove(land) ? Math.max(far, free) : far));
    }

    private boolean clearAbove(BlockPos feet) {
        return world.open(feet, body.cells(), body.cells() + Math.max(1, up) - 1);
    }

    private double jumpTicks(BlockPos at, BlockPos land) {
        Physics.State start = world.standing(at);
        Jump jump = Jump.find(world, start, land);
        return jump == null ? 0 : jump.ticks();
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
