package io.github.lito130965.trodline;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Whatever is walked: something alive of a player's size that is moved by a player's keys. The engine reads where the
 * body is from its entity, and acts on it by nothing but the keys and the hand; who owns the body, and whether it is a
 * mob on the server or the player at the screen, the engine does not know.
 */
public interface Body {
    /** The living thing itself, for its place, speed and surroundings. The engine never moves it but by {@link #drive}. */
    LivingEntity entity();

    /** Holds these keys from now on; null lets go of them and gives the body back to its owner. */
    void drive(Input keys);

    /** The keys held now, or null when the engine is not driving. */
    Input keys();

    /** Clicks a block with an empty hand, as a player opens a door. */
    void press(BlockHitResult hit);
}
