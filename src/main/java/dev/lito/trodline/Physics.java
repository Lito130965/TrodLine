package dev.aiassist.nav;

import net.minecraft.util.Mth;

/**
 * The game's own movement of a player's body, tick by tick, worked out ahead: the same numbers and the same order as
 * the game (LivingEntity.aiStep and travel, Entity.move), so a run, a jump or a fall can be foreseen to the hundredth
 * of a block before the avatar tries it. Only plain ground and air: water, ladders and slippery blocks come later.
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
    private static final double TINY = 0.003;
    private static final double EPS = 1.0E-7;

    private Physics() {
    }

    /** What the body stands among: which block cells are solid (full blocks for now). */
    @FunctionalInterface
    public interface Terrain {
        boolean solid(int x, int y, int z);
    }

    /** The body's place and motion, and what the game keeps between ticks for it. */
    public static final class State {
        public double x, y, z;
        public double vx, vy, vz;
        public boolean onGround;
        public boolean horizontalCollision;
        int jumpDelay;

        public State(double x, double y, double z, boolean onGround) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.onGround = onGround;
        }

        /** A body standing still on the ground: the game pulls it down every tick and the ground stops it. */
        public static State standing(double x, double y, double z) {
            State s = new State(x, y, z, true);
            s.vy = -GRAVITY * DRAG_Y;
            return s;
        }

        public State copy() {
            State s = new State(x, y, z, onGround);
            s.vx = vx;
            s.vy = vy;
            s.vz = vz;
            s.horizontalCollision = horizontalCollision;
            s.jumpDelay = jumpDelay;
            return s;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.ROOT, "(%.3f, %.3f, %.3f) v(%.3f, %.3f, %.3f)%s", x, y, z, vx, vy, vz, onGround ? " ground" : "");
        }
    }

    public static float groundSpeed(boolean sprinting) {
        return sprinting ? SPRINT_SPEED : WALK_SPEED;
    }

    public static float airSpeed(boolean sprinting) {
        return sprinting ? AIR_SPRINT_SPEED : AIR_SPEED;
    }

    /** One game tick of the body under these keys. */
    public static void step(State s, Input in, Terrain terrain) {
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
        boolean sprinting = in.sprinting();
        if (in.jump()) {
            if (s.onGround && s.jumpDelay == 0) {
                s.vy = JUMP;
                if (sprinting) {
                    float f = in.yaw() * (float) (Math.PI / 180.0);
                    s.vx += -Mth.sin(f) * SPRINT_JUMP_BOOST;
                    s.vz += Mth.cos(f) * SPRINT_JUMP_BOOST;
                }
                s.jumpDelay = JUMP_DELAY;
            }
        } else {
            s.jumpDelay = 0;
        }
        float keys = in.sneak() ? SNEAK_SCALE : 1F;
        double strafe = in.strafe() * keys * INPUT_SCALE;
        double forward = in.forward() * keys * INPUT_SCALE;
        float friction = FRICTION;
        float drag = s.onGround ? friction * AIR_FRICTION : AIR_FRICTION;
        float speed = s.onGround ? groundSpeed(sprinting) * (0.21600002F / (friction * friction * friction)) : airSpeed(sprinting);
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
        move(s, terrain);
        s.vx *= drag;
        s.vz *= drag;
        s.vy = (s.vy - GRAVITY) * DRAG_Y;
    }

    /** Moves the body by its motion, stopped by solid blocks: up or down first, then the larger of the two sideways. */
    private static void move(State s, Terrain terrain) {
        double wantY = s.vy;
        double dy = clipY(s, wantY, terrain);
        s.y += dy;
        boolean xFirst = Math.abs(s.vx) >= Math.abs(s.vz);
        double dx;
        double dz;
        if (xFirst) {
            dx = clipX(s, s.vx, terrain);
            s.x += dx;
            dz = clipZ(s, s.vz, terrain);
            s.z += dz;
        } else {
            dz = clipZ(s, s.vz, terrain);
            s.z += dz;
            dx = clipX(s, s.vx, terrain);
            s.x += dx;
        }
        boolean hitX = Math.abs(dx - s.vx) > EPS;
        boolean hitZ = Math.abs(dz - s.vz) > EPS;
        boolean hitY = Math.abs(dy - wantY) > EPS;
        s.horizontalCollision = hitX || hitZ;
        s.onGround = hitY && wantY < 0;
        if (hitX) {
            s.vx = 0;
        }
        if (hitZ) {
            s.vz = 0;
        }
        if (hitY) {
            s.vy = 0;
        }
    }

    private static double clipY(State s, double d, Terrain t) {
        if (d == 0) {
            return 0;
        }
        int x0 = Mth.floor(s.x - HALF_WIDTH + EPS);
        int x1 = Mth.floor(s.x + HALF_WIDTH - EPS);
        int z0 = Mth.floor(s.z - HALF_WIDTH + EPS);
        int z1 = Mth.floor(s.z + HALF_WIDTH - EPS);
        if (d < 0) {
            int from = Mth.floor(s.y - EPS);
            int to = Mth.floor(s.y + d);
            for (int y = from; y >= to; y--) {
                for (int x = x0; x <= x1; x++) {
                    for (int z = z0; z <= z1; z++) {
                        if (t.solid(x, y, z) && y + 1 <= s.y + EPS) {
                            return Math.max(d, y + 1 - s.y);
                        }
                    }
                }
            }
        } else {
            double top = s.y + HEIGHT;
            int from = Mth.floor(top + EPS);
            int to = Mth.floor(top + d);
            for (int y = from; y <= to; y++) {
                for (int x = x0; x <= x1; x++) {
                    for (int z = z0; z <= z1; z++) {
                        if (t.solid(x, y, z) && y >= top - EPS) {
                            return Math.min(d, y - top);
                        }
                    }
                }
            }
        }
        return d;
    }

    private static double clipX(State s, double d, Terrain t) {
        return clipSide(d, s.x, s.y, s.z, t, true);
    }

    private static double clipZ(State s, double d, Terrain t) {
        return clipSide(d, s.z, s.y, s.x, t, false);
    }

    /** Sideways along x (alongX) or z: the body's leading face against the first solid cell in the way. */
    private static double clipSide(double d, double along, double y, double across, Terrain t, boolean alongX) {
        if (d == 0) {
            return 0;
        }
        int y0 = Mth.floor(y + EPS);
        int y1 = Mth.floor(y + HEIGHT - EPS);
        int c0 = Mth.floor(across - HALF_WIDTH + EPS);
        int c1 = Mth.floor(across + HALF_WIDTH - EPS);
        double face = d > 0 ? along + HALF_WIDTH : along - HALF_WIDTH;
        int from = d > 0 ? Mth.floor(face - EPS) + 1 : Mth.floor(face + EPS) - 1;
        int to = Mth.floor(face + d);
        int step = d > 0 ? 1 : -1;
        for (int a = from; d > 0 ? a <= to : a >= to; a += step) {
            for (int yy = y0; yy <= y1; yy++) {
                for (int c = c0; c <= c1; c++) {
                    boolean solid = alongX ? t.solid(a, yy, c) : t.solid(c, yy, a);
                    if (solid) {
                        return d > 0 ? Math.min(d, a - face) : Math.max(d, a + 1 - face);
                    }
                }
            }
        }
        return d;
    }
}
