package io.github.lito130965.trodline;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Moves along walls and ceilings, for a body whose profile holds on to them: over one surface in eight directions, from
 * one to the next in a cell, and round an outer edge. The ground is one of the surfaces only as a place to come from and
 * to get to; along it the body walks.
 */
final class Surfaces {
    /** A surface is taken when the ground is not worth it: so many times dearer than running. */
    private static final double CLIMBING = 1.7;
    /** The shortest change of surface, in blocks, still costs something. */
    private static final double LEAST = 0.25;
    /** Ticks a run loses when it ends at a wall to take hold of it: a low ledge is jumped onto, not climbed. */
    private static final double GRAB = 4;
    private static final double TOUCH = 1.0E-4;

    private Surfaces() {
    }

    /** Works out {@link World#hold}. */
    static Vec3 hold(World world, Spot spot) {
        BlockPos cell = spot.pos();
        Direction side = spot.support();
        MovementProfile body = world.profile();
        if (side == Direction.DOWN || !(side == Direction.UP ? body.ceiling() : body.walls())) {
            return null;
        }
        BlockPos support = cell.relative(side);
        if (!world.loaded(cell) || !world.loaded(support)
                || !world.block(support).isFaceSturdy(world.level(), support, side.getOpposite()) || !world.harmless(cell)) {
            return null;
        }
        Vec3 feet = Vec3.atBottomCenterOf(cell);
        if (side == Direction.UP) {
            feet = feet.add(0, 1 - body.lowest(), 0);
        } else {
            double layer = world.top(cell.getX(), cell.getY(), cell.getZ());
            feet = feet.add(0, layer <= 1 - body.lowest() ? layer : 0, 0).relative(side, 0.5 - body.halfWidth() - rungs(world, cell, side));
        }
        return clear(world, feet, feet) ? feet : null;
    }

    /** How far a ladder stands out from the wall it hangs on. */
    private static double rungs(World world, BlockPos cell, Direction side) {
        var state = world.block(cell);
        var shape = state.is(BlockTags.CLIMBABLE) ? state.getCollisionShape(world.level(), cell) : null;
        if (shape == null || shape.isEmpty()) {
            return 0;
        }
        return side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 - shape.min(side.getAxis()) : shape.max(side.getAxis());
    }

    static boolean anywhere(World world, BlockPos cell) {
        for (Direction side : Direction.values()) {
            if (world.hold(new Spot(cell.immutable(), side)) != null) {
                return true;
            }
        }
        return false;
    }

    /** Where the feet are in a spot, or null when there is nothing to hold them up any more. */
    static Vec3 feet(World world, Spot spot) {
        if (!spot.onGround()) {
            return world.hold(spot);
        }
        return world.standable(spot.pos()) ? Vec3.atBottomCenterOf(spot.pos()).with(Direction.Axis.Y, world.floor(spot.pos())) : null;
    }

    /**
     * The point a move goes by, null for a straight one. From one face of a block to the next it is where the body has just
     * passed the edge. Beside a ladder, which stands out from its wall, the body first leaves the rungs along the wall and
     * then draws near to it, or the other way round.
     */
    static Vec3 edge(World world, Vec3 from, Spot at, Vec3 end, Spot to) {
        if (at.support() != to.support() && at.pos().relative(at.support()).equals(to.pos().relative(to.support())) && !at.pos().equals(to.pos())) {
            return from.relative(to.support().getOpposite(), 1);
        }
        Direction.Axis off = (at.onGround() ? to : at).support().getAxis();
        if (off.isVertical() || !world.block(at.pos()).is(BlockTags.CLIMBABLE) && !world.block(to.pos()).is(BlockTags.CLIMBABLE) || clear(world, from, end)) {
            return null;
        }
        for (Vec3 by : new Vec3[]{end.with(off, from.get(off)), from.with(off, end.get(off))}) {
            if (clear(world, from, by) && clear(world, by, end)) {
                return by;
            }
        }
        return null;
    }

    static void moves(World world, Spot at, List<Planner.Step> moves) {
        MovementProfile body = world.profile();
        if (!body.walls() && !body.ceiling()) {
            return;
        }
        Vec3 from = feet(world, at);
        if (from == null) {
            return;
        }
        for (Direction side : Direction.values()) {
            if (side != at.support()) {
                offer(world, at, from, new Spot(at.pos(), side), moves);
            }
        }
        for (Direction d : Direction.values()) {
            if (d.getAxis() == at.support().getAxis()) {
                // Off the wall onto the floor behind.
                if (d == at.support().getOpposite() && d.getAxis().isHorizontal()) {
                    offer(world, at, from, Spot.ground(at.pos().relative(d)), moves);
                }
                continue;
            }
            BlockPos next = at.pos().relative(d);
            // Round the edge onto the next face of the same block.
            offer(world, at, from, new Spot(next.relative(at.support()), d.getOpposite()), moves);
            if (at.onGround()) {
                // A ladder fills a part of its cell, so no body stands there first. It may hang on a wall to the side.
                if (world.block(next).is(BlockTags.CLIMBABLE)) {
                    for (Direction side : Direction.Plane.HORIZONTAL) {
                        offer(world, at, from, new Spot(next, side), moves);
                    }
                }
                continue;
            }
            if (d.getAxis().isHorizontal()) {
                offer(world, at, from, Spot.ground(next), moves);
            }
            offer(world, at, from, new Spot(next, at.support()), moves);
            Direction turned = d.getClockWise(at.support().getAxis());
            offer(world, at, from, new Spot(next.relative(turned), at.support()), moves);
        }
    }

    private static void offer(World world, Spot at, Vec3 from, Spot to, List<Planner.Step> moves) {
        Vec3 end = feet(world, to);
        if (end == null) {
            return;
        }
        Vec3 edge = edge(world, from, at, end, to);
        if (edge == null ? !clear(world, from, end) : !clear(world, from, edge) || !clear(world, edge, end)) {
            return;
        }
        double length = edge == null ? from.distanceTo(end) : from.distanceTo(edge) + edge.distanceTo(end);
        moves.add(new Planner.Step(to.pos(), Planner.Kind.CLING,
                Math.max(LEAST, length) * world.profile().block() * (at.onGround() && to.onGround() ? 1 : (to.onGround() ? 1 : CLIMBING) / world.profile().climbing()) + (at.onGround() && !to.onGround() ? GRAB : 0),
                to.support()));
    }

    /** Nothing in the way of the body at its lowest. */
    private static boolean clear(World world, Vec3 from, Vec3 to) {
        double half = world.profile().halfWidth();
        AABB box = new AABB(from.x - half, from.y, from.z - half, from.x + half, from.y + world.profile().lowest(), from.z + half);
        return !world.colliders(box.expandTowards(to.subtract(from)).deflate(TOUCH)).iterator().hasNext();
    }
}
