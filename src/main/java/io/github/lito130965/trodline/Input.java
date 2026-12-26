package io.github.lito130965.trodline;

import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * What a player's hands do in one tick: the keys held and where it faces. The movement engine drives a body
 * by these alone, as a player plays, so that what the physics model foresees is what the body does.
 *
 * @param forward 1 forward, -1 back, 0 neither
 * @param strafe  1 left, -1 right, 0 neither
 * @param yaw     the facing, in degrees as the game counts them (0 = south, 90 = west)
 * @param room    the height there is for the body on this tick, in blocks, up to its own. The body picks a posture no
 *                higher; 0 for a body that knows only one
 * @param grip    held on to a wall or a ceiling, which no player's key does; null on the ground and in the air
 * @param leap    the strength of the jump ({@link MovementProfile#leaps}), 0 for the body's ordinary one
 */
public record Input(float forward, float strafe, float yaw, boolean jump, boolean sprint, boolean sneak, float room, Grip grip, float leap) {
    /**
     * Weightless on this tick and moved by exactly so much, as far as blocks let it.
     *
     * @param support where what it holds on to is: a wall's side or up. Down on its way from there to the ground
     */
    public record Grip(Direction support, Vec3 motion) {
    }

    public Input(float forward, float strafe, float yaw, boolean jump, boolean sprint, boolean sneak) {
        this(forward, strafe, yaw, jump, sprint, sneak, 0, null, 0);
    }

    public static Input still(float yaw) {
        return new Input(0, 0, yaw, false, false, false);
    }

    public static Input walk(float yaw) {
        return new Input(1, 0, yaw, false, false, false);
    }

    public static Input sprint(float yaw) {
        return new Input(1, 0, yaw, false, true, false);
    }

    public static Input creep(float yaw) {
        return new Input(1, 0, yaw, false, false, true);
    }

    /** Along a wall or a ceiling, or from one to another. */
    public static Input cling(float yaw, Direction support, Vec3 motion) {
        return new Input(0, 0, yaw, false, false, false, 0, new Grip(support, motion), 0);
    }

    public Input jumping() {
        return jumping(0);
    }

    Input jumping(float leap) {
        return new Input(forward, strafe, yaw, true, sprint, sneak, room, grip, leap);
    }

    /** What to give the game as the jump strength of such a body on this tick. */
    public float jump(MovementProfile body) {
        return leap > 0 ? leap : body.jump();
    }

    Input under(double room) {
        return new Input(forward, strafe, yaw, jump, sprint, sneak, (float) room, grip, leap);
    }

    /** Whether it holds on to a wall or a ceiling. */
    public boolean clings() {
        return grip != null && grip.support != Direction.DOWN;
    }

    /** Sprinting needs to go forward and not sneak, as for a player. */
    public boolean sprinting() {
        return sprint && forward > 0 && !sneak;
    }
}
