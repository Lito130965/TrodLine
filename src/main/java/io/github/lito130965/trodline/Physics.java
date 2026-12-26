package io.github.lito130965.trodline;

import java.util.List;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The game's own movement of a player's body, tick by tick, worked out ahead: the same numbers and the same order as
 * the game (LivingEntity.aiStep and travel, Entity.move), so a run, a jump or a fall can be foreseen to the hundredth
 * of a block before the body tries it. Climbing uses the ladder at the feet, as in vanilla. A body of another
 * {@link MovementProfile} moves by the same rules with its own size, pace and jump.
 */
public final class Physics {
    /** A player's body. */
    public static final double HALF_WIDTH = 0.3;
    public static final double HEIGHT = 1.8;

    static final double GRAVITY = 0.08;
    static final double DRAG_Y = 0.98;
    static final float AIR_FRICTION = 0.91F;
    static final float JUMP = 0.42F;
    static final double SPRINT_JUMP_BOOST = 0.2;
    static final float WALK_SPEED = 0.1F;
    /** The walking speed with the sprint's +30%, as the attribute modifier gives it. */
    static final float SPRINT_SPEED = (float) (0.1 * 1.3);
    static final float AIR_SPEED = 0.02F;
    static final float AIR_SPRINT_SPEED = 0.025999999F;
    /** Keys move the body at 98% (aiStep scales the input every tick). */
    static final float INPUT_SCALE = 0.98F;
    /** Sneaking moves at 30%, as the player's sneaking speed. */
    public static final float SNEAK_SCALE = 0.3F;
    /** Most blocks' friction; ice and slime differ. */
    public static final float FRICTION = 0.6F;
    /** Ticks between jumps while the jump key is held. */
    static final int JUMP_DELAY = 10;
    private static final float CLIMB_LIMIT = 0.15F;
    private static final double CLIMB_IMPULSE = 0.2;
    private static final double TINY = 0.003;
    private static final double EPS = 1.0E-7;

    private Physics() {
    }

    /**
     * What the body moves among: the blocks' real collision shapes (a slab's half, farmland's 15/16, a fence's 1.5)
     * and what the block under the feet does to walking and jumping (ice, soul sand, honey), as the game asks them.
     */
    public interface Terrain {
        Iterable<VoxelShape> colliders(AABB box);

        default boolean ladder(double x, double y, double z) {
            return false;
        }

        /** Whether the soles of a body here rest on a block, if only by a corner. */
        default boolean holds(double x, double y, double z) {
            return true;
        }

        /** The friction of the block under a body standing here (0.6 for most, 0.98 for ice). */
        default float friction(double x, double y, double z) {
            return FRICTION;
        }

        /** How much the block here slows walking (soul sand 0.4, honey 0.4; most 1). */
        default float speedFactor(double x, double y, double z) {
            return 1F;
        }

        /** The same for a body that no block holds: it counts only what is right under its middle. */
        default float speedFactorInAir(double x, double y, double z) {
            return speedFactor(x, y, z);
        }

        /** Whether the block under a body standing here throws it back up and holds its feet, as slime does. */
        default boolean springy(double x, double y, double z) {
            return false;
        }

        /** How high the block here lets a body jump (honey 0.5; most 1). */
        default float jumpFactor(double x, double y, double z) {
            return 1F;
        }
    }

    /** How high a body walks up without jumping: a slab, a path, a step. */
    public static final float STEP = 0.6F;

    /** The body's place and motion, and what the game keeps between ticks for it. */
    public static final class State {
        public double x, y, z;
        public double vx, vy, vz;
        public boolean onGround;
        public boolean horizontalCollision;
        int jumpDelay;
        /**
         * Where the block that holds it is looked for. On the tick a body walks off an edge the game still counts it as
         * standing on what it has left, so that ice, soul sand and honey have their say in the jump it begins there.
         */
        double soleX, soleZ;
        final MovementProfile body;
        /** How high it is now, by the posture it has taken for the tick. */
        double height;

        public State(double x, double y, double z, boolean onGround) {
            this(MovementProfile.PLAYER, x, y, z, onGround);
        }

        public State(MovementProfile body, double x, double y, double z, boolean onGround) {
            this.body = body;
            this.height = body.upright();
            this.x = x;
            this.y = y;
            this.z = z;
            this.soleX = x;
            this.soleZ = z;
            this.onGround = onGround;
        }

        /** A body standing still on the ground: the game pulls it down every tick and the ground stops it. */
        public static State standing(double x, double y, double z) {
            return standing(MovementProfile.PLAYER, x, y, z);
        }

        public static State standing(MovementProfile body, double x, double y, double z) {
            State s = new State(body, x, y, z, true);
            s.vy = -GRAVITY * DRAG_Y;
            return s;
        }

        public State copy() {
            State s = new State(body, x, y, z, onGround);
            s.height = height;
            s.vx = vx;
            s.vy = vy;
            s.vz = vz;
            s.horizontalCollision = horizontalCollision;
            s.jumpDelay = jumpDelay;
            s.soleX = soleX;
            s.soleZ = soleZ;
            return s;
        }

        AABB box() {
            return box(height);
        }

        private AABB box(double height) {
            double half = body.halfWidth();
            return new AABB(x - half, y, z - half, x + half, y + height, z + half);
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "(%.3f, %.3f, %.3f) v(%.3f, %.3f, %.3f)%s", x, y, z, vx, vy, vz, onGround ? " ground" : "");
        }
    }

    public static float groundSpeed(boolean sprinting) {
        return sprinting ? SPRINT_SPEED : WALK_SPEED;
    }

    /** How much of a step's push the ground passes on: all of it on most blocks, less on ice. */
    static float groundPush(float friction) {
        return 0.21600002F / (friction * friction * friction);
    }

    public static float airSpeed(boolean sprinting) {
        return sprinting ? AIR_SPRINT_SPEED : AIR_SPEED;
    }

    /** How high a jump that begins at this speed takes the feet. */
    static double peak(double v) {
        double y = 0;
        while (v > 0) {
            y += v;
            v = (v - GRAVITY) * DRAG_Y;
        }
        return y;
    }

    /** The speed a jump of this height begins at. */
    static double takeOff(double rise) {
        double low = 0;
        double high = FASTEST_JUMP;
        for (int i = 0; i < HALVINGS; i++) {
            double v = (low + high) / 2;
            if (peak(v) < rise) {
                low = v;
            } else {
                high = v;
            }
        }
        return high;
    }

    private static final double FASTEST_JUMP = 2;
    private static final int HALVINGS = 28;

    /** A player's box at a place. */
    public static AABB box(double x, double y, double z) {
        return new AABB(x - HALF_WIDTH, y, z - HALF_WIDTH, x + HALF_WIDTH, y + HEIGHT, z + HALF_WIDTH);
    }

    /** One game tick of the body under these keys. */
    public static void step(State s, Input in, Terrain terrain) {
        walk(s, in, terrain, null);
    }

    private static void walk(State s, Input in, Terrain terrain, World water) {
        settle(s);
        s.height = room(s, in, terrain);
        boolean sprinting = in.sprinting();
        if (in.grip() != null) {
            s.vx = in.grip().motion().x;
            s.vy = in.grip().motion().y;
            s.vz = in.grip().motion().z;
        }
        if (!in.jump()) {
            s.jumpDelay = 0;
        } else if (s.onGround) {
            takeOff(s, in, terrain);
        }
        // In the air there is no block to ask.
        float friction = s.onGround ? terrain.friction(s.soleX, s.y, s.soleZ) : 1F;
        float drag = friction * AIR_FRICTION;
        float speed = s.onGround ? s.body.groundSpeed(sprinting, (float) s.height) * groundPush(friction) : s.body.airSpeed(sprinting);
        push(s, in, speed);
        if (terrain.ladder(s.x, s.y, s.z)) {
            s.vx = Mth.clamp(s.vx, -CLIMB_LIMIT, CLIMB_LIMIT);
            s.vz = Mth.clamp(s.vz, -CLIMB_LIMIT, CLIMB_LIMIT);
            s.vy = Math.max(s.vy, -CLIMB_LIMIT);
        }
        move(s, terrain, in.sneak(), water);
        if ((s.horizontalCollision || in.jump()) && terrain.ladder(s.x, s.y, s.z)) {
            s.vy = CLIMB_IMPULSE;
        }
        s.vx *= drag;
        s.vz *= drag;
        s.vy = (s.vy - (in.grip() == null ? GRAVITY : 0)) * DRAG_Y;
    }

    /** What every tick begins with: the pause between jumps runs down, and motion too small to see is dropped. */
    static void settle(State s) {
        if (s.jumpDelay > 0) {
            s.jumpDelay--;
        }
        if (Math.abs(s.vx) < TINY) {
            s.vx = 0;
        }
        if (Math.abs(s.vy) < TINY) {
            s.vy = 0;
        }
        if (Math.abs(s.vz) < TINY) {
            s.vz = 0;
        }
    }

    private static void takeOff(State s, Input in, Terrain terrain) {
        if (s.jumpDelay > 0) {
            return;
        }
        s.vy = in.jump(s.body) * terrain.jumpFactor(s.soleX, s.y, s.soleZ);
        if (in.sprinting()) {
            float f = in.yaw() * (float) (Math.PI / 180.0);
            s.vx += -Mth.sin(f) * SPRINT_JUMP_BOOST;
            s.vz += Mth.cos(f) * SPRINT_JUMP_BOOST;
        }
        s.jumpDelay = JUMP_DELAY;
    }

    /** The keys' push: along the facing, no stronger for two keys than for one. */
    private static void push(State s, Input in, float speed) {
        float keys = in.sneak() ? SNEAK_SCALE : 1F;
        double strafe = in.strafe() * keys * INPUT_SCALE;
        double forward = in.forward() * keys * INPUT_SCALE;
        double len = strafe * strafe + forward * forward;
        if (len >= EPS) {
            double scale = len > 1.0 ? 1.0 / Math.sqrt(len) : 1.0;
            double ix = strafe * scale * speed;
            double iz = forward * scale * speed;
            float sin = Mth.sin(in.yaw() * (float) (Math.PI / 180.0));
            float cos = Mth.cos(in.yaw() * (float) (Math.PI / 180.0));
            s.vx += ix * cos - iz * sin;
            s.vz += iz * cos + ix * sin;
        }
    }

    record Water(double depth, Vec3 flow) {}
    private static final double CURRENT_PUSH = 0.014;
    private static final double FLOAT_UP = 0.04;
    private static final double WATER_DRAG = 0.8;
    private static final double WATER_SPRINT_DRAG = 0.9;
    private static final double BANK_BOOST = 0.3;
    static final double SHALLOW = 0.4;

    private static void carry(State s, Water water) {
        s.vx += water.flow.x * CURRENT_PUSH;
        s.vy += water.flow.y * CURRENT_PUSH;
        s.vz += water.flow.z * CURRENT_PUSH;
    }

    /** One tick where there may be water: swimming when the body touches any, as the game decides it at the tick's start. */
    public static void advance(State s, Input in, World world) {
        Water water = world.immersion(s);
        if (water == null) {
            walk(s, in, world, world);
        } else {
            swim(s, in, water, world);
        }
    }

    /** LivingEntity.travel in water with the jump key held to rise. Keep inertia across
     * the waterline instead of resetting the body at each cell. */
    static void swim(State s, Input in, Water water, World world) {
        carry(s, water);
        settle(s);
        s.height = room(s, in, world);
        if (!in.jump()) {
            s.jumpDelay = 0;
        } else if (s.onGround && water.depth <= SHALLOW) {
            takeOff(s, in, world);
        } else {
            s.vy += FLOAT_UP;
        }
        push(s, in, AIR_SPEED);
        double y = s.y;
        move(s, world, in.sneak(), null);
        double drag = in.sprinting() ? WATER_SPRINT_DRAG : WATER_DRAG;
        s.vx *= drag;
        s.vz *= drag;
        s.vy *= WATER_DRAG;
        if (!in.sprinting()) {
            s.vy -= GRAVITY / 16;
        }
        if (s.horizontalCollision) {
            AABB over = s.box().move(s.vx, y + STEP + s.vy - s.y, s.vz);
            if (world.level().noCollision(over) && !world.level().containsAnyLiquid(over)) {
                s.vy = BANK_BOOST;
            }
        }
    }

    /** The body goes as far as the blocks let it, up a step on the ground, and then the block slows it. */
    private static void move(State s, Terrain terrain, boolean sneak, World entering) {
        Vec3 want = new Vec3(s.vx, s.vy, s.vz);
        if (sneak && s.onGround && want.y <= 0) {
            want = backOffEdge(s.box(), want, terrain);
        }
        Vec3 got = clear(s, want, terrain);
        boolean hitX = !Mth.equal(want.x, got.x);
        boolean hitZ = !Mth.equal(want.z, got.z);
        boolean hitY = want.y != got.y;
        s.x += got.x;
        s.y += got.y;
        s.z += got.z;
        s.horizontalCollision = hitX || hitZ;
        s.onGround = hitY && want.y < 0;
        if (s.onGround) {
            boolean held = terrain.holds(s.x, s.y, s.z);
            s.soleX = held ? s.x : s.x - got.x;
            s.soleZ = held ? s.z : s.z - got.z;
        }
        // A body that was dry looks for water once more where it has come to, and the current takes it on this very tick.
        Water water = entering == null ? null : entering.immersion(s);
        if (water != null) {
            carry(s, water);
        }
        if (hitX) {
            s.vx = 0;
        }
        if (hitZ) {
            s.vz = 0;
        }
        if (hitY) {
            s.vy = 0;
        }
        // A body that sneaks is neither thrown back nor held.
        if (s.onGround && !sneak && terrain.springy(s.soleX, s.y, s.soleZ)) {
            s.vy = -want.y;
            if (s.vy < SPRING_HOLDS) {
                double hold = SPRING_SLOWS + s.vy * SPRING_LETS_GO;
                s.vx *= hold;
                s.vz *= hold;
            }
        }
        float f = s.onGround ? terrain.speedFactor(s.soleX, s.y, s.soleZ) : terrain.speedFactorInAir(s.x, s.y, s.z);
        s.vx *= f;
        s.vz *= f;
    }

    /** Slime slows a body that comes down on it slower than this, the less the faster it comes. */
    private static final double SPRING_HOLDS = 0.1;
    private static final double SPRING_SLOWS = 0.4;
    private static final double SPRING_LETS_GO = 0.2;

    /** So far ahead of itself a body looks for what hangs over its way. */
    private static final double LOOK_AHEAD = 0.7;
    /** Boxes that touch do not meet. */
    private static final double TOUCH = 1.0E-4;

    /**
     * The height there is for the body where these keys take it next: its own in the open, less under a roof, the least
     * against a wall or a ceiling. The body is lowered before it comes under a roof and raised once it is out again. The
     * model and whoever drives the body ask here, so both have the same posture.
     */
    static double room(State s, Input in, Terrain terrain) {
        double least = s.body.lowest();
        double most = s.body.upright();
        if (!s.body.bends()) {
            return most;
        }
        if (in.grip() != null) {
            return least;
        }
        double rise = Math.max(0, in.jump() && s.onGround ? in.jump(s.body) : s.vy);
        AABB low = s.box(least);
        Vec3 along = Vec3.ZERO;
        if (in.forward() != 0 || in.strafe() != 0) {
            double yaw = in.yaw() * (Math.PI / 180.0);
            along = new Vec3(in.strafe() * Math.cos(yaw) - in.forward() * Math.sin(yaw), 0, in.forward() * Math.cos(yaw) + in.strafe() * Math.sin(yaw))
                    .normalize().scale(LOOK_AHEAD);
        }
        Vec3 drift = new Vec3(2 * s.vx, 0, 2 * s.vz);
        // Mostly there is nothing over the body at all, and one look tells that.
        AABB around = low.expandTowards(along).minmax(low.expandTowards(drift));
        if (headroom(around.setMaxY(low.maxY), most + STEP, rise, terrain) >= most + STEP) {
            return most;
        }
        double room = Math.min(headroom(low, most, rise, terrain), Math.min(ahead(low, along, most, rise, terrain), ahead(low, drift, most, rise, terrain)));
        return Math.max(least, room);
    }

    /** The same over the way that the lowest posture can go. Where a step may be in the way, over the step as well. */
    private static double ahead(AABB low, Vec3 along, double most, double rise, Terrain terrain) {
        if (along.lengthSqr() == 0) {
            return most;
        }
        Vec3 free = slide(low, along, list(terrain.colliders(low.expandTowards(along))));
        double room = headroom(low.expandTowards(free), most, rise, terrain);
        if (free.distanceToSqr(along) > TOUCH) {
            AABB lifted = low.move(0, STEP, 0);
            if (!terrain.colliders(lifted.deflate(TOUCH)).iterator().hasNext()) {
                Vec3 over = slide(lifted, along, list(terrain.colliders(lifted.expandTowards(along))));
                if (over.horizontalDistanceSqr() > free.horizontalDistanceSqr() + TOUCH) {
                    room = Math.min(room, headroom(lifted.expandTowards(over), most, rise, terrain));
                }
            }
        }
        return room;
    }

    /** From the feet to the lowest thing over this space, when the feet go up by so much. */
    private static double headroom(AABB space, double most, double rise, Terrain terrain) {
        AABB over = new AABB(space.minX + TOUCH, space.maxY - TOUCH, space.minZ + TOUCH, space.maxX - TOUCH, space.minY + most + rise, space.maxZ - TOUCH);
        double ceiling = over.maxY;
        for (VoxelShape shape : terrain.colliders(over)) {
            for (AABB box : shape.toAabbs()) {
                if (box.intersects(over)) {
                    ceiling = Math.min(ceiling, Math.max(box.minY, over.minY));
                }
            }
        }
        return ceiling - space.minY - rise;
    }

    /** Mobs lack the player's edge protection. Apply the same supported displacement in both simulations. */
    public static Vec3 backOffEdge(AABB body, Vec3 motion, Terrain terrain) {
        double x = motion.x;
        double z = motion.z;
        while (x != 0 && unsupported(body, x, 0, terrain)) {
            x = towardZero(x);
        }
        while (z != 0 && unsupported(body, 0, z, terrain)) {
            z = towardZero(z);
        }
        while ((x != 0 || z != 0) && unsupported(body, x, z, terrain)) {
            x = towardZero(x);
            z = towardZero(z);
        }
        return new Vec3(x, motion.y, z);
    }

    private static boolean unsupported(AABB body, double x, double z, Terrain terrain) {
        AABB feet = new AABB(body.minX, body.minY - STEP, body.minZ, body.maxX, body.minY, body.maxZ);
        // Keep enough support for residual motion after releasing sneak.
        return !terrain.colliders(feet.deflate(0.1, 0, 0.1).move(x, 0, z)).iterator().hasNext();
    }

    private static double towardZero(double value) {
        return Math.copySign(Math.max(0, Math.abs(value) - 0.05), value);
    }

    /**
     * How far the blocks let it go. Stopped on the ground, or as it comes down, it tries the ledges in its way from the
     * lowest up and goes onto the first that lets it further.
     */
    private static Vec3 clear(State s, Vec3 want, Terrain terrain) {
        if (want.equals(Vec3.ZERO)) {
            return want;
        }
        AABB box = s.box();
        Vec3 level = slide(box, want, list(terrain.colliders(box.expandTowards(want))));
        boolean lands = want.y < 0 && level.y != want.y;
        boolean stopped = level.x != want.x || level.z != want.z;
        if (!stopped || !lands && !s.onGround) {
            return level;
        }
        double down = lands ? level.y : 0;
        AABB foot = box.move(0, down, 0);
        // Standing, it counts the floor it touches in as well.
        AABB reach = foot.expandTowards(want.x, STEP, want.z).expandTowards(0, lands ? 0 : -FLOOR_REACH, 0);
        List<VoxelShape> shapes = list(terrain.colliders(reach));
        for (float up = ledge(foot, shapes, BELOW_FEET); up <= STEP; up = ledge(foot, shapes, up)) {
            if (up == (float) level.y) {
                continue;
            }
            Vec3 raised = slide(foot, new Vec3(want.x, up, want.z), shapes);
            if (raised.horizontalDistanceSqr() > level.horizontalDistanceSqr()) {
                return raised.add(0, down, 0);
            }
        }
        return level;
    }

    private static final float FLOOR_REACH = 1.0E-5F;
    /** A ledge level with the feet is over this. */
    private static final float BELOW_FEET = -Float.MIN_VALUE;

    /** The lowest edge of a shape over this height, counted from the feet; endlessly high when there is none. */
    private static float ledge(AABB foot, List<VoxelShape> shapes, float over) {
        float lowest = Float.POSITIVE_INFINITY;
        for (VoxelShape shape : shapes) {
            var edges = shape.getCoords(Direction.Axis.Y);
            for (int i = 0; i < edges.size(); i++) {
                float up = (float) (edges.getDouble(i) - foot.minY);
                if (up > over) {
                    lowest = Math.min(lowest, up);
                }
            }
        }
        return lowest;
    }

    private static final Direction.Axis[] ALONG_X = {Direction.Axis.Y, Direction.Axis.X, Direction.Axis.Z};
    private static final Direction.Axis[] ALONG_Z = {Direction.Axis.Y, Direction.Axis.Z, Direction.Axis.X};

    /** One axis after another as far as the shapes let it: height first, then the longer way of the two. */
    private static Vec3 slide(AABB box, Vec3 want, List<VoxelShape> shapes) {
        if (shapes.isEmpty()) {
            return want;
        }
        Vec3 gone = Vec3.ZERO;
        for (Direction.Axis axis : Math.abs(want.x) < Math.abs(want.z) ? ALONG_Z : ALONG_X) {
            double most = want.get(axis);
            if (most != 0) {
                gone = gone.with(axis, Shapes.collide(axis, box.move(gone), shapes, most));
            }
        }
        return gone;
    }

    private static List<VoxelShape> list(Iterable<VoxelShape> shapes) {
        List<VoxelShape> out = new java.util.ArrayList<>();
        shapes.forEach(out::add);
        return out;
    }
}
