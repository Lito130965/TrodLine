package io.github.lito130965.trodline;

import java.util.function.Supplier;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.MoveControl;

/**
 * Moves a mob as a player's keys move a player, while keys are given; else as mobs move (to a wanted position). The
 * game then does the rest with the same numbers it uses for players, which {@link Physics} foresees. A body with a
 * profile of its own also has to give {@link MovementProfile#airSpeed} as its flying speed.
 */
public final class KeysMoveControl extends MoveControl {
    private final Supplier<Input> keys;
    private final MovementProfile profile;
    private boolean weightless;

    public KeysMoveControl(Mob mob, Supplier<Input> keys) {
        this(mob, keys, MovementProfile.PLAYER);
    }

    public KeysMoveControl(Mob mob, Supplier<Input> keys, MovementProfile profile) {
        super(mob);
        this.keys = keys;
        this.profile = profile;
    }

    @Override
    public void tick() {
        Input in = keys.get();
        grip(in == null ? null : in.grip());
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
        mob.setSpeed(profile.groundSpeed(sprinting));
        float scale = in.sneak() ? Physics.SNEAK_SCALE : 1F;
        mob.setZza(in.forward() * scale);
        mob.setXxa(in.strafe() * scale);
        if (in.jump()) {
            var strength = mob.getAttribute(Attributes.JUMP_STRENGTH);
            if (strength != null && strength.getBaseValue() != in.jump(profile)) {
                strength.setBaseValue(in.jump(profile));
            }
            // Else a mob leaps out of water at every jump instead of floating up as a player.
            mob.getNavigation().setCanFloat(true);
            mob.getJumpControl().jump();
        }
    }

    /** Gravity is taken off by this control only, so only then does it give it back. */
    private void grip(Input.Grip grip) {
        if (grip != null) {
            mob.setNoGravity(true);
            mob.setDeltaMovement(grip.motion());
            mob.resetFallDistance();
            weightless = true;
        } else if (weightless) {
            mob.setNoGravity(false);
            weightless = false;
        }
    }
}
