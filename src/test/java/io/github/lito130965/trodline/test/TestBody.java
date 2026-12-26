package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.Body;
import io.github.lito130965.trodline.Input;
import io.github.lito130965.trodline.KeysMoveControl;
import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.Physics;
import io.github.lito130965.trodline.Roads;
import io.github.lito130965.trodline.World;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

/** The least a body can be: a mob of a player's size with keys. It walks where it is told, and knows no other mod. */
final class TestBody extends PathfinderMob implements Body {
    private static final EntityDimensions PLAYER = EntityDimensions.scalable(0.6F, 1.8F).withEyeHeight(1.62F);

    private Input keys;
    private Navigator.Request asked;
    private Navigator way;
    /** How the walk ended, or null while it lasts. */
    Navigator.Outcome outcome;
    /** What leading it costs the server, to be read by a test. */
    long spent;
    long slowest;
    int led;

    /** The type only lends its attributes: nothing of a zombie is in it. */
    TestBody(ServerLevel level, Vec3 at) {
        super(EntityType.ZOMBIE, level);
        // The zombie's own box is higher, and lasts until it is asked for anew.
        refreshDimensions();
        // Else a mob leaps in water at every jump instead of floating up as a player.
        getNavigation().setCanFloat(true);
        setPersistenceRequired();
        moveControl = new KeysMoveControl(this, () -> keys);
        moveTo(at.x, at.y, at.z, -90F, 0F);
        level.addFreshEntity(this);
    }

    void walkTo(BlockPos target) {
        walkTo(target, null, true);
    }

    void walkTo(BlockPos target, Roads roads, boolean allowGaps) {
        World world = new World(level());
        asked = new Navigator.Request(world, World.bodyCell(world, getX(), getY(), getZ()), target, roads, allowGaps, false);
        way = null;
        outcome = null;
    }

    void follow(Navigator navigator) {
        asked = null;
        way = navigator;
        outcome = null;
    }

    Navigator way() {
        return way;
    }

    @Override
    protected void customServerAiStep() {
        long began = System.nanoTime();
        lead();
        long took = System.nanoTime() - began;
        spent += took;
        slowest = Math.max(slowest, took);
        led++;
    }

    private void lead() {
        if (asked != null) {
            Navigator.Start start = asked.tick();
            if (start != null) {
                asked = null;
                way = start.navigator();
                outcome = start.refused();
            }
        } else if (way != null && outcome == null) {
            outcome = way.tick(this);
        }
    }

    @Override
    protected EntityDimensions getDefaultDimensions(Pose pose) {
        return PLAYER;
    }

    @Override
    protected Vec3 maybeBackOffFromEdge(Vec3 motion, MoverType type) {
        return keys != null && keys.sneak() && onGround() ? Physics.backOffEdge(getBoundingBox(), motion, new World(level())) : motion;
    }

    @Override
    protected float getFlyingSpeed() {
        return Physics.airSpeed(isSprinting());
    }

    @Override
    public LivingEntity entity() {
        return this;
    }

    @Override
    public void drive(Input keys) {
        this.keys = keys;
    }

    @Override
    public Input keys() {
        return keys;
    }

    @Override
    public void press(BlockHitResult hit) {
        FakePlayer hand = FakePlayerFactory.getMinecraft((ServerLevel) level());
        hand.moveTo(position());
        hand.gameMode.useItemOn(hand, level(), ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit);
    }
}
