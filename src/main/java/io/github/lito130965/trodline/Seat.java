package io.github.lito130965.trodline;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Gets a body out of a boat or a cart that took it in: they seat whatever creature they touch, asked or not. A player
 * gets out by the sneak key, and where it faces decides on which side it is put down, so the body first turns to where
 * there is ground to stand on, the way ahead before any other.
 */
public final class Seat {
    private static final float TURN = 45F;
    /** Straight ahead, then a little to either side, back last. */
    private static final int[] TURNS = {0, 1, -1, 2, -2, 3, -3, 4};
    /** Ticks the sneak key is held before the seat counts as one that does not let go. */
    private static final int MOST_HELD = 20;

    private final World world;
    private int turned;
    private int held;

    public Seat(World world) {
        this.world = world;
    }

    /** One tick toward getting out, the way ahead being that way. False when the seat does not let the body go. */
    public boolean leave(Body body, Vec3 ahead) {
        LivingEntity entity = body.entity();
        if (held == 0 && turned < TURNS.length && (turned == 0 || !firm(entity))) {
            // The seat may hold the body to a part of the circle: what it faces is known only on the tick after.
            Vec3 way = ahead.subtract(entity.position());
            body.drive(Input.still(Mth.wrapDegrees(Planner.yaw(way.x, way.z) + TURN * TURNS[turned++])));
            return true;
        }
        body.drive(new Input(0, 0, entity.getYRot(), false, false, true));
        return ++held <= MOST_HELD;
    }

    /** Whether the game would now put the body down on ground a way can start from, and not on top of the seat. */
    private boolean firm(LivingEntity entity) {
        Vec3 down = entity.getVehicle().getDismountLocationForPassenger(entity);
        BlockPos cell = World.cellOf(down.x, down.y, down.z);
        return world.loaded(cell) && world.standable(cell) && Math.abs(world.floor(cell) - down.y) < Physics.STEP;
    }
}
