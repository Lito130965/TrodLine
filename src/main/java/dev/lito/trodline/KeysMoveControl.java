package dev.lito.trodline;

import java.util.function.Supplier;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.MoveControl;

/**
 * Moves a mob as a player's keys move a player, while keys are given; else as mobs move (to a wanted position). The
 * game then does the rest with the same numbers it uses for players, which {@link Physics} foresees.
 */
public final class KeysMoveControl extends MoveControl {
    private final Supplier<Input> keys;

    public KeysMoveControl(Mob mob, Supplier<Input> keys) {
        super(mob);
        this.keys = keys;
    }

    @Override
    public void tick() {
        Input in = keys.get();
        if (in == null) {
            super.tick();
            return;
        }
        operation = Operation.WAIT;
        mob.setYRot(in.yaw());
        mob.setYBodyRot(in.yaw());
        mob.setYHeadRot(in.yaw());
        boolean sprinting = in.sprinting();
        mob.setSprinting(sprinting);
        mob.setShiftKeyDown(in.sneak());
        // A player's own tick does this for a player.
        if (in.sneak() && mob.isPassenger()) {
            mob.stopRiding();
        }
        // A mob's setSpeed also sets its forward key; the keys are set after it.
        mob.setSpeed(Physics.groundSpeed(sprinting));
        float scale = in.sneak() ? Physics.SNEAK_SCALE : 1F;
        mob.setZza(in.forward() * scale);
        mob.setXxa(in.strafe() * scale);
        if (in.jump()) {
            mob.getJumpControl().jump();
        }
    }
}
