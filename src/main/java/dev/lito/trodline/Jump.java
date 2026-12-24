package dev.lito.trodline;

import net.minecraft.core.BlockPos;

/** A short run and a jump, verified from the actual position and momentum before committing. */
record Jump(Input first, int ticks) {
    private static final double POST_HALF_WIDTH = 0.125;
    static final double MAX_RISE = 1.26;
    private static final double LANDING_MARGIN = 0.08;
    private static final int MAX_BACKUP = 5;
    private static final double LONG_JUMP = 3.7;
    static final int MAX_RUN = 7;
    static final int MAX_FLIGHT = 24;
    private static final double STOP_SPEED = 0.04;
    private static final double CENTER = 0.34;

    static Jump find(World world, Physics.State start, BlockPos goal) {
        if (!start.onGround || !world.loaded(goal) || !world.canLand(goal)) {
            return null;
        }
        double floor = world.floor(goal);
        if (!inHeight(floor - start.y)) {
            return null;
        }
        Jump direct = approach(world, start, goal, floor);
        if (direct != null || distance(start, goal) < LONG_JUMP) {
            return direct;
        }
        // A full tick of sprint can carry the feet past the lip. Start a little farther back
        // so the last stride ends on the block. Recheck the whole approach on every tick.
        Physics.State back = start.copy();
        Input reverse = new Input(-1, 0, yaw(start, goal), false, false, true);
        for (int ticks = 1; ticks <= MAX_BACKUP; ticks++) {
            Physics.step(back, reverse, world);
            if (!back.onGround || back.horizontalCollision || Math.abs(back.y - start.y) > 0.01
                    || !world.safeInFlight(back)) {
                break;
            }
            Jump jump = approach(world, back, goal, floor);
            if (jump != null) {
                return new Jump(reverse, ticks + jump.ticks());
            }
        }
        return null;
    }

    /** Leaves room for the height of the arc above the takeoff point. */
    private static boolean inHeight(double rise) {
        return -rise <= Planner.MOST_FALL - 1 && rise <= MAX_RISE;
    }

    /** Real takeoffs can start off centre after a turn or a push. Try one supported
     * correction at a time, then solve the arc again with the new position and velocity. */
    static Input align(World world, Physics.State start, BlockPos from) {
        if (!world.canLand(from) || distance(start, from) < LANDING_MARGIN && Math.hypot(start.vx, start.vz) < STOP_SPEED) {
            return null;
        }
        Physics.State next = start.copy();
        Input correction = distance(start, from) < LANDING_MARGIN
                ? new Input(0, 0, yaw(start, from), false, false, true) : Input.creep(yaw(start, from));
        Physics.step(next, correction, world);
        return landed(next, from, world.floor(from)) && world.safeInFlight(next) ? correction : null;
    }

    private static Jump approach(World world, Physics.State start, BlockPos goal, double floor) {
        Physics.State run = start.copy();
        for (int delay = 0; delay <= MAX_RUN; delay++) {
            boolean fast = distance(run, goal) > 2.5;
            int ticks = flight(world, run, goal, floor, fast);
            if (ticks == 0) {
                fast = !fast;
                ticks = flight(world, run, goal, floor, fast);
            }
            if (ticks > 0) {
                Input first = delay == 0 ? launch(start, goal, fast) : Input.sprint(yaw(start, goal));
                return new Jump(first, delay + ticks);
            }
            Physics.step(run, Input.sprint(yaw(run, goal)), world);
            if (!run.onGround || run.horizontalCollision || Math.abs(run.y - start.y) > 0.01 || !world.safeInFlight(run)) {
                break;
            }
        }
        return null;
    }

    /**
     * Whether a body in the air can still come down on the goal if nothing at all is in its way. Blocks only take
     * height and speed from it, so where this says no the model would say no as well, a hundred times dearer.
     */
    static boolean canReach(Physics.State s, BlockPos goal, double floor) {
        return glides(toStand(s, goal, floor), Math.hypot(s.vx, s.vz), s.y, s.vy, floor);
    }

    /** The same for a jump not begun: the ground gives the push of its last step and the leap of a sprint. */
    static boolean canReach(World world, Physics.State start, BlockPos goal, double floor, boolean sprint) {
        float friction = world.friction(start.x, start.y, start.z);
        double speed = Math.hypot(start.vx, start.vz) + (sprint ? Physics.SPRINT_JUMP_BOOST : 0)
                + Physics.groundSpeed(sprint) * Physics.groundPush(friction);
        double vy = Physics.JUMP * world.jumpFactor(start.x, start.y, start.z);
        return glides(toStand(start, goal, floor) - speed, speed * friction * Physics.AIR_FRICTION, start.y + vy,
                (vy - Physics.GRAVITY) * Physics.DRAG_Y, floor);
    }

    /** From the body to the nearest place it would stand on the goal at, over the ground. */
    private static double toStand(Physics.State s, BlockPos goal, double floor) {
        double support = support(goal, floor);
        return Math.hypot(Math.max(0, Math.abs(goal.getX() + 0.5 - s.x) - support), Math.max(0, Math.abs(goal.getZ() + 0.5 - s.z) - support));
    }

    private static boolean glides(double left, double speed, double y, double vy, double floor) {
        return glide(left, speed, y, vy, floor) > 0;
    }

    /** Ticks of flight straight ahead with all the push there is in the air until it is down at the floor there, 0 when it falls short. */
    private static int glide(double left, double speed, double y, double vy, double floor) {
        for (int tick = 1; tick <= MAX_FLIGHT && (vy >= 0 || y >= floor - ROUNDING); tick++) {
            speed += Physics.airSpeed(true);
            left -= speed;
            y += vy;
            if (left <= ROUNDING && vy < 0 && y <= floor + ROUNDING) {
                return tick;
            }
            speed *= Physics.AIR_FRICTION;
            vy = (vy - Physics.GRAVITY) * Physics.DRAG_Y;
        }
        return 0;
    }

    /**
     * No jump from a stand to a place that much lower or higher takes less with nothing over it: the shortest run-up
     * that lets the free arc reach that far. 0 when none does, and the model need not be asked. Ground that is not
     * common gives other speeds, so there only the height counts.
     */
    static int leastTicks(World world, BlockPos from, BlockPos goal) {
        double x = from.getX() + 0.5;
        double z = from.getZ() + 0.5;
        double y = world.floor(from);
        double floor = world.floor(goal);
        if (!inHeight(floor - y)) {
            return 0;
        }
        boolean common = world.friction(x, y, z) == Physics.FRICTION;
        double across = common ? toStand(new Physics.State(x, y, z, true), goal, floor) : 0;
        double leap = Physics.JUMP * world.jumpFactor(x, y, z);
        double push = Physics.groundSpeed(true) * Physics.groundPush(Physics.FRICTION);
        double drag = Physics.FRICTION * Physics.AIR_FRICTION;
        double speed = 0;
        for (int delay = 0; delay <= MAX_RUN; delay++) {
            double leaving = speed + Physics.SPRINT_JUMP_BOOST + push;
            int ticks = glide(across - leaving, leaving * drag, y + leap, (leap - Physics.GRAVITY) * Physics.DRAG_Y, floor);
            if (ticks > 0) {
                return delay + 1 + ticks;
            }
            speed += push;
            across -= speed;
            speed *= drag;
        }
        return 0;
    }

    /** The model takes sines from a table: a bound must not cut finer than it does. */
    private static final double ROUNDING = 0.01;

    private static int flight(World world, Physics.State start, BlockPos goal, double floor, boolean sprint) {
        if (!canReach(world, start, goal, floor, sprint)) {
            return 0;
        }
        Physics.State s = start.copy();
        Physics.step(s, launch(s, goal, sprint), world);
        if (s.onGround || s.vy <= 0 || !world.safeInFlight(s)) {
            return 0;
        }
        double falling = 0;
        for (int tick = 2; tick <= MAX_FLIGHT; tick++) {
            double previousY = s.y;
            Physics.step(s, steer(s, goal), world);
            if (!world.safeInFlight(s)) {
                return 0;
            }
            // The game accumulates downward travel on airborne ticks before ground contact.
            if (!s.onGround) {
                falling += Math.max(0, previousY - s.y);
                if (falling > Planner.MOST_FALL) {
                    return 0;
                }
            }
            if (s.onGround) {
                if (!landed(s, goal, floor)) {
                    return 0;
                }
                for (int brake = 0; brake < MAX_FLIGHT; brake++) {
                    if (stopped(s, goal)) {
                        return tick + brake;
                    }
                    Physics.step(s, brake(s, goal), world);
                    if (!landed(s, goal, floor) || !world.safeInFlight(s)) {
                        return 0;
                    }
                }
                return 0;
            }
            if (!canReach(s, goal, floor)) {
                return 0;
            }
        }
        return 0;
    }

    /** How far from the goal's middle, along either axis, the body still stands on it. */
    private static double support(BlockPos goal, double floor) {
        // A fence post has a quarter-block core. Ignore connecting arms for safety.
        double halfSupport = floor == goal.getY() + 0.5 ? POST_HALF_WIDTH : 0.5;
        return halfSupport + Physics.HALF_WIDTH - LANDING_MARGIN;
    }

    static boolean landed(Physics.State s, BlockPos goal, double floor) {
        double reach = support(goal, floor);
        return s.onGround && Math.abs(s.y - floor) < 0.01
                && Math.abs(goal.getX() + 0.5 - s.x) < reach && Math.abs(goal.getZ() + 0.5 - s.z) < reach;
    }

    static boolean stopped(Physics.State s, BlockPos goal) {
        return distance(s, goal) < CENTER && Math.hypot(s.vx, s.vz) < STOP_SPEED;
    }

    static Input brake(Physics.State s, BlockPos goal) {
        if (distance(s, goal) < CENTER) {
            return new Input(0, 0, yaw(s, goal), false, false, true);
        }
        return Input.creep(yaw(s, goal));
    }

    static float yaw(Physics.State s, BlockPos goal) {
        return Planner.yaw(goal.getX() + 0.5 - s.x, goal.getZ() + 0.5 - s.z);
    }

    private static double distance(Physics.State s, BlockPos goal) {
        return Math.hypot(goal.getX() + 0.5 - s.x, goal.getZ() + 0.5 - s.z);
    }

    static Input launch(Physics.State s, BlockPos goal, boolean sprint) {
        float yaw = yaw(s, goal);
        return (sprint ? Input.sprint(yaw) : Input.walk(yaw)).jumping();
    }

    static Input steer(Physics.State s, BlockPos goal) {
        // Aim ahead of the body so it can shed speed before a narrow landing.
        double dx = goal.getX() + 0.5 - s.x - 3 * s.vx;
        double dz = goal.getZ() + 0.5 - s.z - 3 * s.vz;
        // Countersteer with the back key instead of turning the body around in mid-air.
        if (dx * s.vx + dz * s.vz < 0) {
            return new Input(-1, 0, Planner.yaw(-dx, -dz), false, false, false);
        }
        return Input.sprint(Planner.yaw(dx, dz));
    }
}
