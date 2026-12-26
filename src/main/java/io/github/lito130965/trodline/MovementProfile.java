package io.github.lito130965.trodline;

import java.util.List;

/**
 * What sort of body is walked: its size, its pace and what it can do. A {@link World} looks at the blocks with the
 * eyes of one profile, so every search and forecast in it is for that body. {@link #PLAYER} is the engine's default,
 * and other bodies are told by how they differ from it.
 *
 * @param width      in blocks, up to a whole cell
 * @param height     standing upright, in blocks
 * @param minHeight  as low as it can get, under a roof or flat against a wall; the same as the height for a body that cannot
 * @param speed      blocks a tick at a run on common ground
 * @param leaps      the jumps it has, from the weakest up, each as the speed it takes off at (the game's jump strength).
 *                   The way is made with the weakest that does; told by heights in {@link #jumping}
 * @param maxGap     the widest gap it jumps, 0 for a body that jumps none
 * @param maxDrop    the highest drop it walks off
 * @param sprintJump whether it jumps on a straight run for speed; jumps the way needs do not depend on it
 * @param walls      whether it holds on to walls and ladders and moves along them
 * @param ceiling    the same for ceilings
 * @param roads      whether it may use and add to the memory of roads ({@link Roads}) it is given
 * @param doors      whether it opens doors, gates and trapdoors in its way. One that does not takes a shut door for a wall,
 *                   and still passes an open one
 * @param paces      how much of its speed it has at which height, from the lowest up; none for one speed at any height
 * @param climbing   how much of its speed it has along walls and ceilings, whatever its height there
 */
public record MovementProfile(float width, float height, float minHeight, double speed, List<Float> leaps, int maxGap, int maxDrop,
        boolean sprintJump, boolean walls, boolean ceiling, boolean roads, boolean doors, List<Pace> paces, double climbing) {
    /**
     * How fast a body goes on the ground from this height up to where the next pace begins.
     *
     * @param from  the height in blocks as the body has it now, not the one it was born with
     * @param share of the speed of the profile, above 0 and up to 1
     */
    public record Pace(double from, double share) {
        public Pace {
            if (!(from >= 0 && from <= TALLEST) || !isShare(share)) {
                throw new IllegalArgumentException("A pace begins at a height from 0 to " + TALLEST + " and is a share of the speed, above 0 and up to 1");
            }
        }

        public static Pace from(double height, double share) {
            return new Pace(height, share);
        }
    }

    private static boolean isShare(double share) {
        return share > 0 && share <= 1;
    }

    /** What a jump of 0.42 comes to under the game's gravity. */
    private static final double PLAYER_JUMP = Physics.peak(Physics.JUMP);
    public static final MovementProfile PLAYER = new MovementProfile(0.6F, 1.8F, 1.8F, 0.2806, List.of(Physics.JUMP),
            Planner.MOST_GAP, Planner.MOST_FALL, false, false, false, true, true, List.of(), 1);

    private static final int TALLEST = 32;
    private static final int HIGHEST_JUMP = 16;
    private static final double ROUNDING = 1.0E-3;
    private static final int WIDEST_GAP = 16;
    private static final int DEEPEST_DROP = 64;

    public MovementProfile {
        if (!(width > 0 && width <= 1 && minHeight > 0 && height >= minHeight && height <= TALLEST && speed > 0 && speed <= 1) || maxGap < 0 || maxGap > WIDEST_GAP || maxDrop < 0 || maxDrop > DEEPEST_DROP) {
            throw new IllegalArgumentException("Invalid body dimensions or movement limits");
        }
        if (!isShare(climbing)) {
            throw new IllegalArgumentException("Climbing is a share of the speed, above 0 and up to 1");
        }
        paces = paces.stream().sorted(java.util.Comparator.comparingDouble(Pace::from)).toList();
        leaps = leaps.stream().sorted().distinct().toList();
        if (leaps.isEmpty() || !(leaps.getFirst() >= 0) || !(Physics.peak(leaps.getLast()) <= HIGHEST_JUMP + ROUNDING)) {
            throw new IllegalArgumentException("A body needs a jump, from 0 to " + HIGHEST_JUMP + " blocks high");
        }
        if ((walls || ceiling) && minHeight > 1) {
            throw new IllegalArgumentException("A body on a wall or a ceiling must fit into one cell");
        }
    }

    /** With no lower posture. */
    public MovementProfile sized(float width, float height) {
        return sized(width, height, height);
    }

    public MovementProfile sized(float width, float height, float minHeight) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    public MovementProfile running(double speed) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    /**
     * Slower when it is lower. Each pace holds from its height up to the next one; under the first the first holds:
     * {@code pacing(Pace.from(1, 0.3), Pace.from(2, 0.6), Pace.from(4, 1))}. In the air and in water the height does not count.
     */
    public MovementProfile pacing(Pace... paces) {
        return pacing(List.of(paces));
    }

    public MovementProfile pacing(List<Pace> paces) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    /** Along walls and ceilings with this share of its speed. */
    public MovementProfile climbing(double share) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, share);
    }

    /** With one jump, so high. */
    public MovementProfile jumping(double height, int maxGap) {
        return jumping(List.of(height), maxGap);
    }

    /**
     * With several jumps to choose from, by how high the feet get. A higher one is longer in the air and so goes farther,
     * too; the widest gap says how far places to land on are looked for.
     */
    public MovementProfile jumping(List<Double> heights, int maxGap) {
        return new MovementProfile(width, height, minHeight, speed, heights.stream().map(MovementProfile::leap).toList(), maxGap, maxDrop,
                sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    private static float leap(double height) {
        return height == PLAYER_JUMP ? Physics.JUMP : (float) Physics.takeOff(height);
    }

    public MovementProfile dropping(int maxDrop) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    public MovementProfile sprintJumping(boolean sprintJump) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    public MovementProfile clinging(boolean walls, boolean ceiling) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    public MovementProfile usingRoads(boolean roads) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    /** Whether it may open doors, gates and wooden trapdoors by hand. */
    public MovementProfile openingDoors(boolean doors) {
        return new MovementProfile(width, height, minHeight, speed, leaps, maxGap, maxDrop, sprintJump, walls, ceiling, roads, doors, paces, climbing);
    }

    double halfWidth() {
        return this.width == PLAYER_WIDTH ? Physics.HALF_WIDTH : width / 2.0;
    }

    /** As the game holds it: 1.8 as a float is a little more than 1.8. */
    double upright() {
        return height == PLAYER_HEIGHT ? Physics.HEIGHT : height;
    }

    private static final float PLAYER_WIDTH = 0.6F;
    private static final float PLAYER_HEIGHT = 1.8F;

    double lowest() {
        return minHeight == height ? upright() : minHeight;
    }

    /** Whether it can make itself lower. */
    boolean bends() {
        return minHeight < height;
    }

    /** The cells one over another that it needs at the least to be in a place. */
    int cells() {
        return (int) Math.ceil(lowest());
    }

    int uprightCells() {
        return (int) Math.ceil(upright());
    }

    /** The share of its speed on the ground at such a height. */
    double share(double height) {
        double share = paces.isEmpty() ? 1 : paces.getFirst().share();
        for (Pace pace : paces) {
            // A roof is told by the shapes of blocks, and they are a hair off the whole block at times.
            if (height + ROUNDING >= pace.from()) {
                share = pace.share();
            }
        }
        return share;
    }

    /** The greatest share it has anywhere: no way is quicker than at this one. */
    double fastest() {
        double most = paces.isEmpty() ? 1 : 0;
        for (Pace pace : paces) {
            most = Math.max(most, pace.share());
        }
        return Math.max(most, walls || ceiling ? climbing : 0);
    }

    double slowest() {
        double least = walls || ceiling ? climbing : 1;
        for (Pace pace : paces) {
            least = Math.min(least, pace.share());
        }
        return least;
    }

    /** Blocks a tick along a wall or a ceiling. */
    double climb() {
        return speed * climbing;
    }

    /** How many times faster than a player. */
    private double pace() {
        return speed / PLAYER.speed;
    }

    /** What to give the game as the speed of such a body for this tick, at its full height. */
    public float groundSpeed(boolean sprinting) {
        return groundSpeed(sprinting, height);
    }

    /** The same at the height it has now. */
    public float groundSpeed(boolean sprinting, double height) {
        return (float) (Physics.groundSpeed(sprinting) * pace() * share(height));
    }

    /** What to give the game as its speed in the air ({@code LivingEntity.getFlyingSpeed}). */
    public float airSpeed(boolean sprinting) {
        return (float) (Physics.airSpeed(sprinting) * pace());
    }

    /** What to give the game as its jump strength for a jump nothing more is said about: the weakest. */
    public float jump() {
        return leaps.getFirst();
    }

    /** How high its feet get in its best jump. */
    public double jumpHeight() {
        return Physics.peak(leaps.getLast());
    }

    /** Ticks to run one block. */
    double block() {
        return 1 / speed;
    }

    /** Highest ledge its best jump gets onto. */
    double maxRise() {
        return rise(leaps.getLast());
    }

    /** Highest ledge a jump gets onto: a hair over the arc, for a height given in whole pixels. */
    static double rise(float leap) {
        return Physics.peak(leap) + (Jump.MAX_RISE - PLAYER_JUMP);
    }
}
