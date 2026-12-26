package io.github.lito130965.trodline;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** A cell with a body in it, and the side it is held up from there: down on the ground and afloat, else a wall's side or up. */
record Spot(BlockPos pos, Direction support) {
    static Spot ground(BlockPos pos) {
        return new Spot(pos, Direction.DOWN);
    }

    boolean onGround() {
        return support == Direction.DOWN;
    }
}
