package io.github.lito130965.trodline.test;

import static io.github.lito130965.trodline.test.Course.FLOOR;
import static io.github.lito130965.trodline.test.Course.TEMPLATE;

import io.github.lito130965.trodline.TrodLine;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Boats and carts seat any creature that touches them. The body gets out as a player does and goes on. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SeatTests {
    private static final int WALK_TICKS = 400;
    private static final BlockPos END = new BlockPos(14, FLOOR + 1, 3);

    private static Entity put(GameTestHelper helper, EntityType<?> type, double x, float yaw) {
        Entity entity = type.create(helper.getLevel());
        Vec3 at = Vec3.atLowerCornerOf(helper.absolutePos(BlockPos.ZERO)).add(x, FLOOR + 1, 3.5);
        entity.moveTo(at.x, at.y, at.z, yaw, 0);
        helper.getLevel().addFreshEntity(entity);
        return entity;
    }

    /** A path one block wide over nothing. */
    private static void plank(GameTestHelper helper) {
        for (int x = 1; x <= 15; x++) {
            helper.setBlock(new BlockPos(x, FLOOR, 3), Blocks.STONE);
        }
    }

    private static void goesOn(GameTestHelper helper, TestBody body, Entity seat) {
        boolean[] seated = {false};
        helper.onEachTick(() -> seated[0] |= body.isPassenger());
        Course.arrives(helper, body, END, done -> {
            helper.assertTrue(seated[0], "it was never taken in, the test proves nothing");
            seat.discard();
        });
    }

    /** The boat lies within reach of the start and takes the body in before it is told where to go. */
    @GameTest(template = TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void getsOutOfABoatItWasTakenIntoBeforeTheWalk(GameTestHelper helper) {
        plank(helper);
        Entity boat = put(helper, EntityType.BOAT, 3.05, 36F);
        goesOn(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), boat);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void getsOutOfABoatThatLiesAcrossTheWay(GameTestHelper helper) {
        plank(helper);
        Entity boat = put(helper, EntityType.BOAT, 8.5, 0F);
        goesOn(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), boat);
    }

    /** The boat's stern is to the way ahead and holds the body to its bow side: it gets out where there is ground at all. */
    @GameTest(template = TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void getsOutOfABoatThatFacesBack(GameTestHelper helper) {
        plank(helper);
        Entity boat = put(helper, EntityType.BOAT, 8.5, 90F);
        goesOn(helper, Course.at(helper, 2.5, FLOOR + 1, 3.5), boat);
    }

    @GameTest(template = TEMPLATE, timeoutTicks = WALK_TICKS)
    public static void getsOutOfACartThatTookItInMidway(GameTestHelper helper) {
        Course.floor(helper, 1, 15, FLOOR);
        Entity cart = put(helper, EntityType.MINECART, 7.5, 0F);
        TestBody body = Course.at(helper, 2.5, FLOOR + 1, 3.5);
        helper.onEachTick(() -> {
            if (body.keys() != null && !body.isPassenger() && body.getVehicle() == null && helper.getTick() == 20) {
                body.startRiding(cart, true);
            }
        });
        goesOn(helper, body, cart);
    }
}
