package dev.aiassist.nav;

/**
 * What a player's hands do in one tick: the keys held and where it faces. The movement engine drives the avatar
 * by these alone, as a player plays, so that what the physics model foresees is what the avatar does.
 *
 * @param forward 1 forward, -1 back, 0 neither
 * @param strafe  1 left, -1 right, 0 neither
 * @param yaw     the facing, in degrees as the game counts them (0 = south, 90 = west)
 */
public record Input(float forward, float strafe, float yaw, boolean jump, boolean sprint, boolean sneak) {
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

    public Input jumping() {
        return new Input(forward, strafe, yaw, true, sprint, sneak);
    }

    /** Sprinting needs to go forward and not sneak, as for a player. */
    public boolean sprinting() {
        return sprint && forward > 0 && !sneak;
    }
}
