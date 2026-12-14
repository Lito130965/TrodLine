package dev.aiassist.nav;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import dev.aiassist.avatar.AvatarEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Takes the avatar from where it stands to a cell by the planner's way, with a player's keys: the way cut into
 * simple segments (a straight run, a step up, a drop, a jump), each begun by checking the body is where it was meant
 * to be, put right when it is a little off, and given up on with a reason when it is far off or takes too long, after
 * looking for a new way twice. The reason goes back to the AI, which decides what to do.
 */
public final class Navigator {
    /** One piece of the way done with the same keys: a straight run, or a single step up, drop or jump. */
    public record Segment(Planner.Kind kind, Vec3 from, Vec3 to, double ticks, int first, int last) {
    }

    public record Outcome(boolean ok, String message) {
    }

    /** How far from a segment's start the body may be and still begin it. */
    private static final double START_SLACK = 0.8;
    /** Close enough to a segment's end to go on to the next. */
    private static final double PASS = 0.35;
    /** A segment may take this many times its foreseen ticks, plus a little, before it counts as failed. */
    private static final double SLOW = 2.0;
    private static final int GRACE = 30;
    private static final int MOST_REPLANS = 2;

    private final World world;
    private final BlockPos target;
    private final Roads roads;
    private final BlockPos origin;
    /** The moves of the way now followed, and for each the road piece it came from (null when worked out afresh). */
    private List<Planner.Step> steps;
    private List<Roads.Piece> pieceOf;
    /** The moves gone as foreseen, kept as a road when the way ends well. */
    private final List<Planner.Step> walked = new ArrayList<>();
    private int fromRoad;
    private List<Segment> segments;
    private int index;
    private int ticks;
    private boolean leftGround;
    private int replans;
    private int total;
    private double foreseen;

    private Navigator(World world, BlockPos origin, BlockPos target, Roads roads, Route route) {
        this.world = world;
        this.origin = origin;
        this.target = target;
        this.roads = roads;
        follow(origin, route);
        this.foreseen = segments.stream().mapToDouble(Segment::ticks).sum();
    }

    /** A way to follow: its moves, and the road piece each came from. */
    private record Route(List<Planner.Step> steps, List<Roads.Piece> pieces, double cost) {
    }

    private void follow(BlockPos from, Route route) {
        steps = route.steps();
        pieceOf = route.pieces();
        segments = segments(from, steps);
        index = 0;
        ticks = 0;
        fromRoad = (int) pieceOf.stream().filter(java.util.Objects::nonNull).count();
    }

    /** The quicker of a way worked out afresh and one along a known road (joined and left by short ways of its own). */
    private static Route route(World world, BlockPos from, BlockPos target, Roads roads) {
        Planner planner = new Planner(world);
        Planner.Plan direct = planner.plan(from, target);
        Route best = direct.complete() ? fresh(direct.steps()) : null;
        if (roads != null) {
            Optional<Roads.Stretch> stretch = roads.toward(world, from, target, planner);
            if (stretch.isPresent()) {
                List<Roads.Piece> road = Roads.pieces(stretch.get());
                Planner.Plan in = planner.plan(from, road.get(0).from);
                Planner.Plan out = new Planner(world).plan(road.get(road.size() - 1).step.to(), target);
                if (in.complete() && out.complete()) {
                    List<Planner.Step> steps = new ArrayList<>(in.steps());
                    List<Roads.Piece> pieces = new ArrayList<>(java.util.Collections.nCopies(in.steps().size(), null));
                    for (Roads.Piece piece : road) {
                        steps.add(piece.step);
                        pieces.add(piece);
                    }
                    steps.addAll(out.steps());
                    pieces.addAll(java.util.Collections.nCopies(out.steps().size(), null));
                    double cost = fresh(in.steps()).cost() + Roads.cost(stretch.get()) + fresh(out.steps()).cost();
                    if (best == null || cost < best.cost()) {
                        best = new Route(steps, pieces, cost);
                    }
                }
            }
        }
        if (best == null && !direct.steps().isEmpty()) {
            return new Route(direct.steps(), null, -1);
        }
        return best;
    }

    private static Route fresh(List<Planner.Step> steps) {
        return new Route(steps, new ArrayList<>(java.util.Collections.nCopies(steps.size(), null)),
                steps.stream().mapToDouble(Planner.Step::ticks).sum());
    }

    /** A navigator under way, or why there is none. */
    public record Start(Navigator navigator, Outcome refused) {
    }

    /** A way from the cell the body stands in to the target cell (along known roads when quicker), or a reason there is none. */
    public static Start start(World world, BlockPos from, BlockPos target, Roads roads) {
        if (!world.standable(target)) {
            return new Start(null, new Outcome(false, target.toShortString() + " is not a place to stand (it needs ground under it and room for a body)"));
        }
        Route route = route(world, from, target, roads);
        if (route == null || route.pieces() == null) {
            return new Start(null, new Outcome(false, "no way found to " + target.toShortString() + " by walking, climbing a block, dropping up to "
                    + Planner.MOST_FALL + " or jumping gaps up to " + Planner.MOST_GAP + (route == null || route.steps().isEmpty() ? ""
                    : "; the nearest it can get is " + route.steps().get(route.steps().size() - 1).to().toShortString())));
        }
        return new Start(new Navigator(world, from, target, roads, route), null);
    }

    public static Start start(World world, BlockPos from, BlockPos target) {
        return start(world, from, target, null);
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
    public Outcome tick(AvatarEntity avatar) {
        total++;
        if (avatar.getY() < world.level().getMinBuildHeight() + 1) {
            return end(avatar, new Outcome(false, "fell out of the world"));
        }
        if (index >= segments.size()) {
            return arrived(avatar);
        }
        Segment seg = segments.get(index);
        if (ticks == 0) {
            leftGround = false;
            boolean wet = seg.kind() == Planner.Kind.SWIM || seg.kind() == Planner.Kind.EXIT || avatar.isInWater();
            if (horizontal(avatar.position(), seg.from()) > START_SLACK || Math.abs(avatar.getY() - seg.from().y) > (wet ? 1.0 : 0.6)) {
                return replan(avatar, "it was at " + fmt(avatar.position()) + ", not at the segment's start " + fmt(seg.from()));
            }
        }
        ticks++;
        if (ticks > seg.ticks() * SLOW + GRACE) {
            return replan(avatar, seg.kind().name().toLowerCase() + " to " + fmt(seg.to()) + " took over " + (ticks - 1) + " ticks (foreseen "
                    + Math.round(seg.ticks()) + ")");
        }
        boolean last = index == segments.size() - 1;
        float yaw = Planner.yaw(seg.to().x - avatar.getX(), seg.to().z - avatar.getZ());
        double left = horizontal(avatar.position(), seg.to());
        Physics.State now = state(avatar);
        switch (seg.kind()) {
            case WALK, DIAGONAL -> {
                if (last) {
                    if (left < PASS && speed(avatar) < 0.05) {
                        return next(avatar);
                    }
                    Input keys = coastsTo(now, yaw, left) ? Input.still(yaw) : Input.sprint(yaw);
                    avatar.drive(keys);
                } else {
                    if (left < PASS || passed(avatar.position(), seg)) {
                        return next(avatar);
                    }
                    avatar.drive(Input.sprint(yaw));
                }
            }
            case ASCEND, DESCEND -> {
                if (avatar.onGround() && onLevel(avatar, seg) && left < 0.5) {
                    return next(avatar);
                }
                Input keys = Input.walk(yaw);
                avatar.drive(seg.kind() == Planner.Kind.ASCEND && avatar.onGround() ? keys.jumping() : keys);
            }
            case SWIM -> {
                // Swimming: forward with the jump key held keeps the head up; done over the cell's middle.
                if (left < 0.4 && Math.abs(avatar.getY() - seg.to().y) < 1.0) {
                    return next(avatar);
                }
                avatar.drive(Input.walk(yaw).jumping());
            }
            case EXIT -> {
                if (avatar.onGround() && onLevel(avatar, seg) && left < 0.6) {
                    return next(avatar);
                }
                avatar.drive(Input.walk(yaw).jumping());
            }
            case JUMP -> {
                if (!avatar.onGround()) {
                    leftGround = true;
                } else if (leftGround) {
                    if (onLevel(avatar, seg)) {
                        return next(avatar);
                    }
                    return replan(avatar, "the jump to " + fmt(seg.to()) + " landed at " + fmt(avatar.position()));
                }
                Input keys = Input.sprint(yaw);
                if (avatar.onGround() && Planner.leavesGround(now, keys, world)) {
                    keys = keys.jumping();
                }
                avatar.drive(keys);
            }
        }
        return null;
    }

    private Outcome next(AvatarEntity avatar) {
        Segment done = segments.get(index);
        for (int i = done.first(); i <= done.last(); i++) {
            walked.add(steps.get(i));
            trust(i, true);
        }
        index++;
        ticks = 0;
        return index >= segments.size() ? arrived(avatar) : null;
    }

    private Outcome arrived(AvatarEntity avatar) {
        if (roads != null && walked.size() == stepsFrom(origin)) {
            roads.remember(world.level(), origin, walked);
        }
        return end(avatar, new Outcome(true, "arrived at " + target.toShortString() + " in " + total + " ticks (foreseen "
                + Math.round(foreseen) + ")" + (fromRoad > 0 ? "; " + fromRoad + " of its moves by a known road" : "")));
    }

    /** Whether every move from the start was gone (no new way was looked for midway): only then is it a road. */
    private int stepsFrom(BlockPos start) {
        return replans == 0 ? steps.size() : -1;
    }

    private void trust(int step, boolean ok) {
        Roads.Piece piece = pieceOf == null ? null : pieceOf.get(step);
        if (piece != null && roads != null) {
            roads.ran(world.level(), piece, ok);
        }
    }

    /** Looks for a new way from where the body is, twice at most; then gives up with the reason. */
    private Outcome replan(AvatarEntity avatar, String why) {
        BlockPos here = World.cellOf(avatar.getX(), avatar.getY(), avatar.getZ());
        if (index < segments.size()) {
            Segment failed = segments.get(index);
            for (int i = failed.first(); i <= failed.last(); i++) {
                trust(i, false);
            }
        }
        here = World.bodyCell(world, avatar.getX(), avatar.getY(), avatar.getZ());
        if (replans < MOST_REPLANS && (avatar.onGround() && world.standable(here) || world.swimmable(here))) {
            replans++;
            Route route = route(world, here, target, roads);
            if (route != null && route.pieces() != null) {
                follow(here, route);
                return segments.isEmpty() ? end(avatar, new Outcome(true, "arrived at " + target.toShortString())) : null;
            }
        }
        return end(avatar, new Outcome(false, why + "; stopped at " + here.toShortString()));
    }

    private Outcome end(AvatarEntity avatar, Outcome outcome) {
        avatar.drive(null);
        return outcome;
    }

    /** Whether letting go of the keys now leaves the body at the end, by its slowing down in the model. */
    private boolean coastsTo(Physics.State s, float yaw, double left) {
        Physics.State c = s.copy();
        double x0 = c.x;
        double z0 = c.z;
        for (int t = 0; t < 30 && (Math.abs(c.vx) > 0.003 || Math.abs(c.vz) > 0.003); t++) {
            Physics.step(c, Input.still(yaw), world);
        }
        return Math.hypot(c.x - x0, c.z - z0) >= left - 0.1;
    }

    private static boolean passed(Vec3 at, Segment seg) {
        Vec3 along = seg.to().subtract(seg.from());
        Vec3 done = at.subtract(seg.from());
        double len = Math.hypot(along.x, along.z);
        return len > 0 && (done.x * along.x + done.z * along.z) / len >= len;
    }

    /** Whether the body stands in the segment's end cell's layer (on a slab or farmland it stands a little lower or higher). */
    private static boolean onLevel(AvatarEntity avatar, Segment seg) {
        return World.cellOf(avatar.getX(), avatar.getY(), avatar.getZ()).getY() == Mth.floor(seg.to().y + 0.01);
    }

    private static Physics.State state(AvatarEntity avatar) {
        Physics.State s = new Physics.State(avatar.getX(), avatar.getY(), avatar.getZ(), avatar.onGround());
        Vec3 v = avatar.getDeltaMovement();
        s.vx = v.x;
        s.vy = v.y;
        s.vz = v.z;
        return s;
    }

    private static double speed(AvatarEntity avatar) {
        Vec3 v = avatar.getDeltaMovement();
        return Math.hypot(v.x, v.z);
    }

    private static double horizontal(Vec3 a, Vec3 b) {
        return Math.hypot(a.x - b.x, a.z - b.z);
    }

    private static String fmt(Vec3 v) {
        return String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", v.x, v.y, v.z);
    }
}
