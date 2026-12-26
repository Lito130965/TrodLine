package io.github.lito130965.trodline.test;

import io.github.lito130965.trodline.Body;
import io.github.lito130965.trodline.Input;
import io.github.lito130965.trodline.KeysMoveControl;
import io.github.lito130965.trodline.MovementProfile;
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

/** The least a body can be: a mob with keys, of a player's size or of another profile. It walks where it is told, and knows no other mod. */
public final class TestBody extends PathfinderMob implements Body {
    private static final float EYES = 0.9F;

    private final MovementProfile profile;
    /** Blocks a tick, when told anything but the profile's. */
    private double speed;
    private Input keys;
    private Navigator.Request asked;
    private Navigator way;
    /** How the walk ended, or null while it lasts. */
    public Navigator.Outcome outcome;
    /** What leading it costs the server, to be read by a test. */
    long spent;
    long slowest;
    int led;

    /** The type only lends its attributes: nothing of a zombie is in it. */
    public TestBody(ServerLevel level, Vec3 at) {
        this(level, at, MovementProfile.PLAYER);
    }

    public TestBody(ServerLevel level, Vec3 at, MovementProfile profile) {
        this(EntityType.ZOMBIE, level, profile);
        moveTo(at.x, at.y, at.z, -90F, 0F);
        level.addFreshEntity(this);
    }

    public TestBody(EntityType<? extends PathfinderMob> type, net.minecraft.world.level.Level level) {
        this(type, level, MovementProfile.PLAYER);
    }

    private TestBody(EntityType<? extends PathfinderMob> type, net.minecraft.world.level.Level level, MovementProfile profile) {
        super(type, level);
        this.profile = profile;
        // The zombie's own box is higher, and lasts until it is asked for anew.
        refreshDimensions();
        setPersistenceRequired();
        moveControl = new KeysMoveControl(this, () -> keys, profile);
    }

    void walkTo(BlockPos target) {
        walkTo(target, null, true);
    }

    void walkTo(BlockPos target, Roads roads, boolean allowGaps) {
        World world = new World(level(), profile);
        if (speed > 0) {
            world = world.running(speed);
        }
        asked = new Navigator.Request(world, World.bodyCell(world, getX(), getY(), getZ()), target, roads, allowGaps, false);
        way = null;
        outcome = null;
    }

    /** Another speed from now on, on the way as well. */
    void run(double speed) {
        this.speed = speed;
        if (way != null) {
            way.running(speed);
        }
    }

    public void follow(Navigator navigator) {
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
        // Asked for by the constructors above, before there is a profile.
        if (profile == null) {
            return super.getDefaultDimensions(pose);
        }
        float height = keys != null && keys.room() > 0 ? keys.room() : profile.height();
        return EntityDimensions.scalable(profile.width(), height).withEyeHeight(EYES * height);
    }

    @Override
    protected Vec3 maybeBackOffFromEdge(Vec3 motion, MoverType type) {
        return keys != null && keys.sneak() && onGround() ? Physics.backOffEdge(getBoundingBox(), motion, new World(level())) : motion;
    }

    @Override
    protected float getFlyingSpeed() {
        return keys == null ? profile.airSpeed(isSprinting()) : keys.airSpeed(profile);
    }

    @Override
    public LivingEntity entity() {
        return this;
    }

    @Override
    public void drive(Input keys) {
        this.keys = keys;
        if (profile.minHeight() < profile.height()) {
            refreshDimensions();
        }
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
