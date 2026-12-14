package dev.aiassist.nav;

import java.util.ArrayList;
import java.util.List;

import dev.aiassist.avatar.AvatarEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Takes the avatar from where it stands to a cell by the planner's way, with a player's keys: the way cut into
 * simple segments (a straight run, a step up, a drop, a jump), each begun by checking the body is where it was meant
 * to be, put right when it is a little off, and given up on with a reason when it is far off or takes too long, after
 * looking for a new way twice. The reason goes back to the AI, which decides what to do.
 */
public final class Navigator {
    /** One piece of the way done with the same keys: a straight run, or a single step up, drop or jump. */
    public record Segment(Planner.Kind kind, Vec3 from, Vec3 to, double ticks) {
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
    private static final double LEVEL = 0.05;

    private final World world;
    private final BlockPos target;
    private List<Segment> segments;
    private int index;
    private int ticks;
    private boolean leftGround;
    private int replans;
    private int total;
    private double foreseen;

    private Navigator(World world, BlockPos target, List<Segment> segments) {
        this.world = world;
        this.target = target;
        this.segments = segments;
        this.foreseen = segments.stream().mapToDouble(Segment::ticks).sum();
    }

    /** A navigator under way, or why there is none. */
    public record Start(Navigator navigator, Outcome refused) {
    }

    /** A way from the cell the body stands in to the target cell, or a reason there is none. */
    public static Start start(World world, BlockPos from, BlockPos target) {
        if (!world.standable(target)) {
            return new Start(null, new Outcome(false, target.toShortString() + " is not a place to stand (it needs ground under it and room for a body)"));
        }
        Planner.Plan plan = new Planner(world).plan(from, target);
        if (!plan.complete()) {
            return new Start(null, new Outcome(false, "no way found to " + target.toShortString() + " by walking, climbing a block, dropping up to "
                    + Planner.MOST_FALL + " or jumping gaps up to " + Planner.MOST_GAP + (plan.steps().isEmpty() ? ""
                    : "; the nearest it can get is " + plan.steps().get(plan.steps().size() - 1).to().toShortString())));
        }
        return new Start(new Navigator(world, target, segments(from, plan.steps())), null);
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
        for (Planner.Step step : steps) {
            Vec3 a = Vec3.atBottomCenterOf(at);
            Vec3 b = Vec3.atBottomCenterOf(step.to());
            Segment last = out.isEmpty() ? null : out.get(out.size() - 1);
            boolean straight = step.kind() == Planner.Kind.WALK || step.kind() == Planner.Kind.DIAGONAL;
            if (last != null && straight && last.kind() == step.kind() && sameWay(last.to().subtract(last.from()), b.subtract(a))) {
                out.set(out.size() - 1, new Segment(last.kind(), last.from(), b, last.ticks() + step.ticks()));
            } else {
                out.add(new Segment(step.kind(), a, b, step.ticks()));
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
            return end(avatar, new Outcome(true, "arrived at " + target.toShortString() + " in " + total + " ticks (foreseen "
                    + Math.round(foreseen) + ")"));
        }
        Segment seg = segments.get(index);
        if (ticks == 0) {
            leftGround = false;
            if (horizontal(avatar.position(), seg.from()) > START_SLACK || Math.abs(avatar.getY() - seg.from().y) > 0.6) {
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
                if (avatar.onGround() && Math.abs(avatar.getY() - seg.to().y) < LEVEL && left < 0.5) {
                    return next(avatar);
                }
                Input keys = Input.walk(yaw);
                avatar.drive(seg.kind() == Planner.Kind.ASCEND && avatar.onGround() ? keys.jumping() : keys);
            }
            case JUMP -> {
                if (!avatar.onGround()) {
                    leftGround = true;
                } else if (leftGround) {
                    if (Math.abs(avatar.getY() - seg.to().y) < LEVEL) {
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
        index++;
        ticks = 0;
        return index >= segments.size() ? end(avatar, new Outcome(true, "arrived at " + target.toShortString() + " in " + total
                + " ticks (foreseen " + Math.round(foreseen) + ")")) : null;
    }

    /** Looks for a new way from where the body is, twice at most; then gives up with the reason. */
    private Outcome replan(AvatarEntity avatar, String why) {
        BlockPos here = avatar.blockPosition();
        if (replans < MOST_REPLANS && avatar.onGround() && world.standable(here)) {
            replans++;
            Planner.Plan plan = new Planner(world).plan(here, target);
            if (plan.complete()) {
                segments = segments(here, plan.steps());
                index = 0;
                ticks = 0;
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
