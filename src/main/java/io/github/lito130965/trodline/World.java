package io.github.lito130965.trodline;

import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * The blocks as the engine sees them for a body of one {@link MovementProfile}: where it can stand (ground under its
 * feet, room for its height over it) or hold on, what is solid, and what is dangerous to step into.
 */
public final class World implements Physics.Terrain {
    private final Level level;

    private final Map<BlockPos, BlockState> overrides;

    /** The blocks looked at so far, or null to look at the level each time. */
    private final Remembered memory;

    private final MovementProfile profile;
    /** The cells over one another a body needs to be somewhere at all. */
    private final int cells;
    /** The body's footprint standing in a cell's middle, in the cell's own coordinates. */
    private final double footFrom;
    private final double footTo;

    public World(Level level) {
        this(level, MovementProfile.PLAYER);
    }

    public World(Level level, MovementProfile profile) {
        this(level, profile, Map.of(), null);
    }

    private World(Level level, MovementProfile profile, Map<BlockPos, BlockState> overrides, Remembered memory) {
        this.profile = profile;
        cells = profile.cells();
        footFrom = 0.5 - profile.halfWidth();
        footTo = 0.5 + profile.halfWidth();
        this.overrides = overrides;
        this.level = level;
        this.memory = memory;
    }

    /**
     * The same world for one search or forecast, which looks at each block once: hundreds of jumps are tried among the
     * same few blocks. What changes meanwhile it does not see, so a way found is still gone over on the world anew.
     */
    World remembering() {
        return overrides.isEmpty() ? new World(level, profile, overrides, new Remembered(level)) : this;
    }

    /** The same world with some blocks otherwise. */
    World with(Map<BlockPos, BlockState> changes) {
        return new World(level, profile, changes, null);
    }

    /** The same body in the same world at another speed, for the walks to come ({@link Navigator#running} for the one under way). */
    public World running(double speed) {
        return new World(level, profile.running(speed));
    }

    public MovementProfile profile() {
        return profile;
    }

    /** The body standing still at a place. */
    Physics.State standing(double x, double y, double z) {
        return Physics.State.standing(profile, x, y, z);
    }

    /** Standing still in the middle of a cell. */
    Physics.State standing(BlockPos feet) {
        return standing(feet.getX() + 0.5, floor(feet), feet.getZ() + 0.5);
    }

    BlockState block(BlockPos pos) {
        return state(pos);
    }

    private BlockState state(BlockPos pos) {
        return memory == null ? level.getBlockState(pos) : memory.cell(pos).state();
    }

    private FluidState fluid(BlockPos pos) {
        return memory == null ? level.getFluidState(pos) : memory.cell(pos).state().getFluidState();
    }

    public Level level() {
        return level;
    }

    @Override
    public Iterable<VoxelShape> colliders(AABB box) {
        if (memory != null) {
            return memory.colliders(box);
        }
        if (overrides.isEmpty() || overrides.keySet().stream().noneMatch(pos -> new AABB(pos).inflate(1).intersects(box))) {
            return level.getBlockCollisions(null, box);
        }
        var shapes = new java.util.ArrayList<VoxelShape>();
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.minX - 1, box.minY - 1, box.minZ - 1),
                BlockPos.containing(box.maxX + 1, box.maxY + 1, box.maxZ + 1))) {
            BlockState state = overrides.getOrDefault(pos, level.getBlockState(pos));
            VoxelShape shape = state.getCollisionShape(level, pos);
            if (!shape.isEmpty()) {
                shapes.add(shape.move(pos.getX(), pos.getY(), pos.getZ()));
            }
        }
        return shapes;
    }

    /**
     * The block that acts on a body standing here, half a block down as the game looks for it. A body whose middle is out
     * over an edge is still held by a block beside, and that block's ice or soul sand is what it stands on.
     */
    private BlockPos under(double x, double y, double z) {
        BlockPos below = BlockPos.containing(x, y - HALF_DOWN, z);
        if (full(below)) {
            return below;
        }
        BlockPos nearest = holder(x, y, z);
        return nearest == null ? below : nearest.atY(below.getY());
    }

    @Override
    public boolean holds(double x, double y, double z) {
        return full(BlockPos.containing(x, y - HALF_DOWN, z)) || holder(x, y, z) != null;
    }

    /** Of the blocks the soles touch, the one nearest to the body's middle. */
    private BlockPos holder(double x, double y, double z) {
        double half = profile().halfWidth();
        AABB soles = new AABB(x - half, y - SOLE, z - half, x + half, y, z + half);
        BlockPos nearest = null;
        double least = Double.MAX_VALUE;
        // A fence reaches up out of the layer under the one the soles touch.
        for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(soles.minX, soles.minY - 1, soles.minZ), BlockPos.containing(soles.maxX, soles.minY, soles.maxZ))) {
            double far = pos.distToCenterSqr(x, y, z);
            if (far < least && holds(pos, soles)) {
                least = far;
                nearest = pos.immutable();
            }
        }
        return nearest;
    }

    private static final double HALF_DOWN = 0.500001;
    private static final double SOLE = 1.0E-6;

    private boolean holds(BlockPos pos, AABB soles) {
        VoxelShape shape = state(pos).getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return false;
        }
        for (AABB box : shape.toAabbs()) {
            if (box.move(pos).intersects(soles)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public float friction(double x, double y, double z) {
        BlockPos pos = under(x, y, z);
        return state(pos).getFriction(level, pos, null);
    }

    @Override
    public float speedFactor(double x, double y, double z) {
        BlockState here = state(BlockPos.containing(x, y, z));
        return slowsByItself(here) ? here.getBlock().getSpeedFactor() : state(under(x, y, z)).getBlock().getSpeedFactor();
    }

    @Override
    public float speedFactorInAir(double x, double y, double z) {
        BlockState here = state(BlockPos.containing(x, y, z));
        return slowsByItself(here) ? here.getBlock().getSpeedFactor() : state(BlockPos.containing(x, y - HALF_DOWN, z)).getBlock().getSpeedFactor();
    }

    /** Water, or a block that slows: then what is under it does not matter. */
    private static boolean slowsByItself(BlockState here) {
        return here.getBlock().getSpeedFactor() != 1.0F || here.is(net.minecraft.world.level.block.Blocks.WATER) || here.is(net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN);
    }

    @Override
    public boolean springy(double x, double y, double z) {
        return state(under(x, y, z)).getBlock() instanceof net.minecraft.world.level.block.SlimeBlock;
    }

    @Override
    public float jumpFactor(double x, double y, double z) {
        float f = state(BlockPos.containing(x, y, z)).getBlock().getJumpFactor();
        return f == 1.0F ? state(under(x, y, z)).getBlock().getJumpFactor() : f;
    }

    @Override
    public boolean ladder(double x, double y, double z) {
        return state(BlockPos.containing(x, y, z)).is(net.minecraft.tags.BlockTags.CLIMBABLE);
    }

    public boolean solid(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        return !state(pos).getCollisionShape(level, pos).isEmpty();
    }

    /** A whole cube, with no lower part a body could step up by. */
    boolean full(BlockPos pos) {
        return state(pos).isCollisionShapeFullBlock(level, pos);
    }

    /** Room for a body part: no collision and no lava or fire to burn in. */
    public boolean open(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = state(pos);
        return clear(pos, state) && !dangerous(pos, state);
    }

    private boolean clear(BlockPos pos, BlockState state) {
        VoxelShape shape = state.getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return true;
        }
        // A shut door at the cell boundary still blocks passage to the next cell.
        return Passages.panel(state) && state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)
                && shape.toAabbs().stream().noneMatch(box -> box.maxX > footFrom && box.minX < footTo
                        && box.maxZ > footFrom && box.minZ < footTo);
    }

    /** A closed door is a possible walking step, never a landing or a teleport destination. */
    boolean doorway(BlockPos feet) {
        for (int dy = 0; dy < Math.max(DOOR, cells); dy++) {
            BlockPos pos = feet.above(dy);
            BlockState state = state(pos);
            if (dangerous(pos, state) || (!clear(pos, state) && !Passages.canOpen(state, profile) && !swungOpen(state))) {
                return false;
            }
        }
        if (lane(feet) == null) {
            return false;
        }
        double below = top(feet.getX(), feet.getY() - 1, feet.getZ());
        return below >= 0.5 && below <= 1 && !water(feet)
                && !state(feet.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK);
    }

    private static final int DOOR = 2;

    /** A place on the ground to be sent to: any to stand in, and a doorway whose door is open already. */
    boolean stop(BlockPos feet) {
        return standable(feet) || (swungOpen(state(feet)) || swungOpen(state(feet.above()))) && doorway(feet);
    }

    private static boolean swungOpen(BlockState state) {
        return Passages.panel(state) && state.getValue(net.minecraft.world.level.block.DoorBlock.OPEN);
    }

    /**
     * How far off the middle of a doorway the body goes through it: an open panel takes up a part of the cell, and a
     * wider body has to keep to the middle of what is left. Zero where it does not touch the panel, null where there is
     * too little left for it.
     */
    net.minecraft.world.phys.Vec3 lane(BlockPos feet) {
        double minX = 0;
        double maxX = 1;
        double minZ = 0;
        double maxZ = 1;
        for (int dy = 0; dy < Math.max(DOOR, cells); dy++) {
            BlockPos pos = feet.above(dy);
            BlockState state = state(pos);
            if (!Passages.panel(state)) {
                continue;
            }
            BlockState open = state.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true);
            for (net.minecraft.world.phys.AABB box : open.getCollisionShape(level, pos).toAabbs()) {
                if (box.maxX <= footFrom || box.minX >= footTo || box.maxZ <= footFrom || box.minZ >= footTo) {
                    continue;
                }
                if (box.maxX <= 0.5) {
                    minX = Math.max(minX, box.maxX);
                } else if (box.minX >= 0.5) {
                    maxX = Math.min(maxX, box.minX);
                } else if (box.maxZ <= 0.5) {
                    minZ = Math.max(minZ, box.maxZ);
                } else if (box.minZ >= 0.5) {
                    maxZ = Math.min(maxZ, box.minZ);
                } else {
                    return null;
                }
            }
        }
        double needed = footTo - footFrom + LANE_SLACK;
        if (maxX - minX < needed || maxZ - minZ < needed) {
            return null;
        }
        return new net.minecraft.world.phys.Vec3((minX + maxX - 1) / 2, 0, (minZ + maxZ - 1) / 2);
    }

    /** What a body needs beside its own width to be steered past a panel. */
    private static final double LANE_SLACK = 0.004;

    private boolean dangerous(BlockPos pos, BlockState state) {
        return state.getFluidState().is(FluidTags.LAVA) || state.isBurning(level, pos)
                || state.getBlock() instanceof net.minecraft.world.level.block.SweetBerryBushBlock;
    }

    /** Shape collisions alone cannot detect fire, liquids or a missing chunk along an arc. */
    boolean safeInFlight(Physics.State body) {
        var box = body.box().deflate(1.0E-6);
        BlockPos min = BlockPos.containing(box.minX, box.minY, box.minZ);
        BlockPos max = BlockPos.containing(box.maxX, box.maxY, box.maxZ);
        for (BlockPos pos : BlockPos.betweenClosed(min, max)) {
            if (!loaded(pos)) {
                return false;
            }
            BlockState state = state(pos);
            if (dangerous(pos, state) || state.getFluidState().is(FluidTags.WATER)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The top of what in this cell holds up a body standing in its middle: the cell's collision boxes under the body's
     * footprint, 0 when none (a fence's or wall's is 1.5; an open trapdoor's panel at the cell's side holds nobody up,
     * the body drops past it).
     */
    public double top(int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        net.minecraft.world.phys.shapes.VoxelShape shape = state(pos).getCollisionShape(level, pos);
        if (shape.isEmpty()) {
            return 0;
        }
        double top = 0;
        for (net.minecraft.world.phys.AABB box : shape.toAabbs()) {
            if (box.maxX > footFrom && box.minX < footTo && box.maxZ > footFrom && box.minZ < footTo) {
                top = Math.max(top, box.maxY);
            }
        }
        return top;
    }

    /** A cell with only a thin layer in it (a carpet, a snow layer): a body stands in it, on the layer. */
    private boolean thin(int x, int y, int z) {
        double t = top(x, y, z);
        if (t <= 0 || t > THIN) {
            return false;
        }
        // The bottom of a barrel fits under the feet but the rim blocks every way in.
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = state(pos);
        return !dangerous(pos, state) && state.getCollisionShape(level, pos).max(net.minecraft.core.Direction.Axis.Y) <= THIN;
    }

    private static final double THIN = 0.2;

    /**
     * Whether a body can stand in this cell: on the block under it when that block's top is between a half and a
     * whole block (a full block, a slab, farmland, a path; not a fence or wall, which a body cannot get onto) or on a
     * thin layer in the cell itself; with room for the body over it and nothing that burns or hurts.
     */
    public boolean standable(BlockPos feet) {
        return memory == null ? stands(feet) : memory.standable(feet, this::stands);
    }

    private boolean stands(BlockPos feet) {
        int x = feet.getX();
        int y = feet.getY();
        int z = feet.getZ();
        double below = top(x, y - 1, z);
        boolean onBelow = below >= 0.5 && below <= 1.0 && open(x, y, z);
        boolean onLayer = thin(x, y, z) && openOrThin(x, y - 1, z) == false;
        return (onBelow || onLayer) && open(feet, 1, cells - 1)
                && !state(feet.below()).is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)
                && !fluid(feet).is(FluidTags.WATER);
    }

    /** Room for the body in the cells from so far over this one to so far. */
    boolean open(BlockPos pos, int from, int to) {
        for (int dy = from; dy <= to; dy++) {
            if (!open(pos.getX(), pos.getY() + dy, pos.getZ())) {
                return false;
            }
        }
        return true;
    }

    /** Room for the body in this column at the least height it can take. */
    boolean room(BlockPos feet) {
        return open(feet, 0, cells - 1);
    }

    /** The first cell over the body at its lowest. */
    boolean openOver(BlockPos feet) {
        return open(feet, cells, cells);
    }

    /** Room to stand upright. */
    boolean upright(BlockPos feet) {
        return !profile.bends() || open(feet, cells, profile.uprightCells() - 1);
    }

    /** How high the body can stand here, in whole cells, up to its own height. */
    double height(BlockPos feet) {
        for (int up = cells; up < profile.uprightCells(); up++) {
            if (!open(feet, up, up)) {
                return up;
            }
        }
        return profile.height();
    }

    /** A fence is a narrow jump target, never a full walking surface. */
    boolean fenceTop(BlockPos feet) {
        if (!state(feet.below()).is(net.minecraft.tags.BlockTags.FENCES)) {
            return false;
        }
        int x = feet.getX(), y = feet.getY(), z = feet.getZ();
        return top(x, y - 1, z) == 1.5 && open(feet, 0, cells) && !water(feet);
    }

    boolean canLand(BlockPos feet) {
        return standable(feet) || fenceTop(feet);
    }

    private boolean openOrThin(int x, int y, int z) {
        return open(x, y, z) || thin(x, y, z);
    }

    /** The height a body standing in this cell stands at: the top of what it stands on. */
    public double floor(BlockPos feet) {
        double below = top(feet.getX(), feet.getY() - 1, feet.getZ());
        if (below >= 0.5 && (below <= 1.0 || fenceTop(feet)) && open(feet.getX(), feet.getY(), feet.getZ())) {
            return feet.getY() - 1 + below;
        }
        return feet.getY() + top(feet.getX(), feet.getY(), feet.getZ());
    }

    /** The cell a body standing at this height is in: half a block up, so a slab or farmland under it counts as ground. */
    public static BlockPos cellOf(double x, double y, double z) {
        return BlockPos.containing(x, y + 0.5, z);
    }

    /** A cell a body can swim in: water at the feet, nothing solid. */
    public boolean swimmable(BlockPos feet) {
        return afloat(feet) && safeCurrent(feet);
    }

    /** Water a body can be in with its head out, wherever it runs: no place to go into, but one to get out of. */
    boolean afloat(BlockPos feet) {
        return water(feet) && state(feet).getCollisionShape(level, feet).isEmpty()
                && open(feet.getX(), feet.getY() + 1, feet.getZ());
    }

    /** Follow the downstream branches as far as a water source can spread. A waterfall or
     * a missing bank is unsafe even if the crossing itself is only one cell wide. */
    private boolean safeCurrent(BlockPos feet) {
        final int spread = 8;
        var queue = new java.util.ArrayDeque<BlockPos>();
        var seen = new java.util.HashSet<BlockPos>();
        queue.add(feet);
        while (!queue.isEmpty()) {
            BlockPos pos = queue.removeFirst();
            if (!seen.add(pos)) {
                continue;
            }
            var fluid = fluid(pos);
            Vec3 flow = fluid.getFlow(level, pos);
            // The top of a waterfall may itself have zero horizontal flow. Check the column below it.
            var below = fluid(pos.below());
            var falling = net.minecraft.world.level.material.FlowingFluid.FALLING;
            if (flow.y < 0 || fluid.getOptionalValue(falling).orElse(false)
                    || !fluid.isSource() && (below.getOptionalValue(falling).orElse(false)
                    || below.isEmpty() && state(pos.below()).getCollisionShape(level, pos.below()).isEmpty())) {
                return false;
            }
            for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                if (flow.x * side.getStepX() + flow.z * side.getStepZ() <= 0) {
                    continue;
                }
                BlockPos next = pos.relative(side);
                if (!loaded(next) || feet.distManhattan(next) > spread) {
                    return false;
                }
                if (water(next)) {
                    queue.add(next);
                } else if (state(next).getCollisionShape(level, next).isEmpty()
                        && top(next.getX(), next.getY() - 1, next.getZ()) == 0) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Water touching the body, including a current touching only one side of it. */
    Physics.Water immersion(Physics.State s) {
        AABB box = s.box().deflate(0.001);
        double depth = 0;
        boolean touched = false;
        Vec3 flow = Vec3.ZERO;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // In the game's own order: water that is still shallow so far pushes by its depth.
        for (int x = Mth.floor(box.minX); x < Mth.ceil(box.maxX); x++) {
            for (int y = Mth.floor(box.minY); y < Mth.ceil(box.maxY); y++) {
                for (int z = Mth.floor(box.minZ); z < Mth.ceil(box.maxZ); z++) {
                    var fluid = fluid(pos.set(x, y, z));
                    double amount = fluid.is(FluidTags.WATER) ? y + fluid.getHeight(level, pos) - box.minY : -1;
                    if (amount >= 0) {
                        depth = Math.max(depth, amount);
                        touched = true;
                        Vec3 current = fluid.getFlow(level, pos);
                        flow = flow.add(depth < Physics.SHALLOW ? current.scale(depth) : current);
                    }
                }
            }
        }
        return touched ? new Physics.Water(depth, flow.normalize()) : null;
    }

    /** The cell the body is in: the water cell it swims in, or the cell it stands in. */
    public static BlockPos bodyCell(World world, double x, double y, double z) {
        BlockPos feet = BlockPos.containing(x, y, z);
        if (world.afloat(feet) || world.fenceTop(feet)) {
            return feet;
        }
        BlockPos cell = cellOf(x, y, z);
        if (world.standable(cell)) {
            return cell;
        }
        // At an edge the middle of the body may be over nothing while a foot is on the next block: that is where it stands.
        // On the low step of a stair under a wall there is no such block, and the ground beside the step is where it goes.
        BlockPos best = world.standable(cell.below()) ? cell.below() : cell;
        double nearest = Double.MAX_VALUE;
        double foot = world.profile.halfWidth() - FOOT_INSET;
        for (double dx : new double[] {-foot, foot}) {
            for (double dz : new double[] {-foot, foot}) {
                BlockPos c = cellOf(x + dx, y, z + dz);
                double d = Math.pow(c.getX() + 0.5 - x, 2) + Math.pow(c.getZ() + 0.5 - z, 2);
                if (!c.equals(cell) && d < nearest && world.standable(c)) {
                    best = c;
                    nearest = d;
                }
            }
        }
        return best;
    }

    /** A foot reaches from the body's middle to half its width, less this. */
    private static final double FOOT_INSET = 0.01;

    /**
     * The nearest cell to this one, itself or beside it, where the body can stand or hold on, null when there is none: a
     * place for one body, such as the top of a ladder, may be none for another.
     */
    public BlockPos foothold(BlockPos place) {
        BlockPos best = null;
        double nearest = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(place.offset(-1, -1, -1), place.offset(1, 1, 1))) {
            boolean ground = canLand(pos) || stop(pos);
            double far = pos.distSqr(place) + (ground ? 0 : OFF_GROUND);
            if (far < nearest && loaded(pos) && (ground || Surfaces.anywhere(this, pos))) {
                best = pos.immutable();
                nearest = far;
            }
        }
        return best;
    }

    /** Of places equally near the ground is better. */
    private static final double OFF_GROUND = 0.5;

    /** Where the feet are of a body that holds on in this spot, or null when it cannot. */
    Vec3 hold(Spot spot) {
        return memory == null ? Surfaces.hold(this, spot) : memory.hold(spot, s -> Surfaces.hold(this, s));
    }

    /** Nothing here burns, hurts or washes away. */
    boolean harmless(BlockPos pos) {
        BlockState state = state(pos);
        return !dangerous(pos, state) && !state.getFluidState().is(FluidTags.WATER);
    }

    public boolean water(BlockPos pos) {
        return fluid(pos).is(FluidTags.WATER);
    }

    /** Prove small closed rooms unreachable without looking over everything else. Partial shapes and
     * unloaded blocks count as possible exits. Running out of probe space means "unknown". */
    boolean enclosed(BlockPos goal, BlockPos start) {
        final int probeLimit = 48;
        var seen = new java.util.HashSet<BlockPos>();
        var queue = new java.util.ArrayDeque<BlockPos>();
        queue.add(goal);
        seen.add(goal);
        while (!queue.isEmpty()) {
            BlockPos at = queue.removeFirst();
            if (at.equals(start) || start.distSqr(at) <= 1 || seen.size() > probeLimit) {
                return false;
            }
            for (var side : net.minecraft.core.Direction.values()) {
                BlockPos next = at.relative(side);
                if (!loaded(next)) {
                    return false;
                }
                if (!seen.contains(next) && !state(next).isCollisionShapeFullBlock(level, next)) {
                    queue.add(next);
                    seen.add(next);
                }
            }
        }
        return true;
    }

    public boolean loaded(BlockPos pos) {
        return level.isLoaded(pos);
    }
}
