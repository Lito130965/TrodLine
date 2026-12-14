package dev.aiassist.nav;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The roads the avatar has gone and how far each piece can be trusted, kept with the world. A road is the moves of a
 * way that worked; each move keeps what the blocks it passes through were and how often it went as foreseen. A new
 * way may join a road partway (from the nearest of its cells, not only its start) and leave it near the goal, when
 * that is quicker than a way of its own; a piece whose blocks changed is tried in the model again before it is
 * trusted, and a piece that fails more than it works is no longer taken.
 */
public final class Roads extends SavedData {
    private static final String KEY = "aiassist_roads";
    private static final int MOST = 200;
    /** Roads shorter than this are not worth keeping. */
    private static final int SHORTEST = 4;
    /** A piece that failed this often, and more often than it worked, is not taken. */
    private static final int DISTRUSTED = 3;
    /** How far from a road a way may start to join it. */
    private static final double JOIN = 12;

    /** One kept move and what is known of it. */
    public static final class Piece {
        public final BlockPos from;
        public final Planner.Step step;
        long signature;
        public int worked;
        public int failed;

        Piece(BlockPos from, Planner.Step step, long signature, int worked, int failed) {
            this.from = from;
            this.step = step;
            this.signature = signature;
            this.worked = worked;
            this.failed = failed;
        }

        boolean distrusted() {
            return failed >= DISTRUSTED && failed > worked;
        }

        /** Ticks as foreseen, made dearer by failures so other ways are preferred. */
        double cost() {
            return step.ticks() * (1 + 2.0 * failed / (worked + failed + 1));
        }
    }

    public static final class Road {
        final String dimension;
        final List<Piece> pieces;

        Road(String dimension, List<Piece> pieces) {
            this.dimension = dimension;
            this.pieces = pieces;
        }
    }

    /** A way along part of a road: which road, from which piece to which. */
    public record Stretch(Road road, int first, int last) {
    }

    private final List<Road> roads = new ArrayList<>();

    private static final SavedData.Factory<Roads> FACTORY = new SavedData.Factory<>(Roads::new, Roads::load, null);

    public static Roads of(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, KEY);
    }

    /** What the blocks a move passes through are: the box from its start to its end, from the ground to over the head. */
    static long signature(Level level, BlockPos from, BlockPos to) {
        long h = 17;
        int x0 = Math.min(from.getX(), to.getX());
        int x1 = Math.max(from.getX(), to.getX());
        int z0 = Math.min(from.getZ(), to.getZ());
        int z1 = Math.max(from.getZ(), to.getZ());
        int y0 = Math.min(from.getY(), to.getY()) - 1;
        int y1 = Math.max(from.getY(), to.getY()) + 2;
        for (BlockPos p : BlockPos.betweenClosed(x0, y0, z0, x1, y1, z1)) {
            h = h * 1_000_003L + Block.getId(level.getBlockState(p));
        }
        return h;
    }

    public List<Road> all() {
        return List.copyOf(roads);
    }

    /** Keeps the way just gone as a road, in place of one going about the same way. */
    public void remember(Level level, BlockPos from, List<Planner.Step> steps) {
        if (steps.size() < SHORTEST) {
            return;
        }
        String dimension = level.dimension().location().toString();
        BlockPos end = steps.get(steps.size() - 1).to();
        roads.removeIf(r -> r.dimension.equals(dimension) && r.pieces.get(0).from.closerThan(from, 2)
                && r.pieces.get(r.pieces.size() - 1).step.to().closerThan(end, 2));
        List<Piece> pieces = new ArrayList<>();
        BlockPos at = from;
        for (Planner.Step step : steps) {
            pieces.add(new Piece(at, step, signature(level, at, step.to()), 1, 0));
            at = step.to();
        }
        roads.add(new Road(dimension, pieces));
        while (roads.size() > MOST) {
            roads.remove(0);
        }
        setDirty();
    }

    /**
     * The best stretch of a road toward the goal: joined at its piece nearest to the start, left at the one nearest
     * to the goal, cut short where a piece is not trusted or its blocks changed so that the move no longer stands.
     */
    public Optional<Stretch> toward(World world, BlockPos start, BlockPos goal, Planner planner) {
        String dimension = world.level().dimension().location().toString();
        Stretch best = null;
        double bestGain = 0;
        for (Road road : roads) {
            if (!road.dimension.equals(dimension)) {
                continue;
            }
            int first = -1;
            double near = JOIN;
            for (int i = 0; i < road.pieces.size(); i++) {
                double d = Math.sqrt(road.pieces.get(i).from.distSqr(start));
                if (d < near) {
                    near = d;
                    first = i;
                }
            }
            if (first < 0) {
                continue;
            }
            int last = -1;
            double closest = Double.MAX_VALUE;
            for (int i = first; i < road.pieces.size(); i++) {
                Piece piece = road.pieces.get(i);
                if (piece.distrusted() || !stands(world, piece, planner)) {
                    break;
                }
                double d = Math.sqrt(piece.step.to().distSqr(goal));
                if (d < closest) {
                    closest = d;
                    last = i;
                }
            }
            if (last < 0) {
                continue;
            }
            // Worth it when the road takes the way much nearer the goal than the start is.
            double gain = Math.sqrt(start.distSqr(goal)) - closest - near;
            if (gain > bestGain) {
                bestGain = gain;
                best = new Stretch(road, first, last);
            }
        }
        return Optional.ofNullable(best);
    }

    /** Whether a piece's move still stands: its blocks are as kept, or the model finds the move good on the blocks now. */
    private static boolean stands(World world, Piece piece, Planner planner) {
        if (signature(world.level(), piece.from, piece.step.to()) == piece.signature) {
            return true;
        }
        return planner.moves(piece.from).stream().anyMatch(m -> m.to().equals(piece.step.to()) && m.kind() == piece.step.kind());
    }

    /** How a piece went when run: its trust grows or falls, and its blocks are kept as they are now when it worked. */
    public void ran(Level level, Piece piece, boolean ok) {
        if (ok) {
            piece.worked++;
            piece.signature = signature(level, piece.from, piece.step.to());
        } else {
            piece.failed++;
        }
        setDirty();
    }

    public static double cost(Stretch s) {
        double c = 0;
        for (int i = s.first; i <= s.last; i++) {
            c += s.road.pieces.get(i).cost();
        }
        return c;
    }

    public static List<Piece> pieces(Stretch s) {
        return s.road.pieces.subList(s.first, s.last + 1);
    }

    private static Roads load(CompoundTag tag, HolderLookup.Provider registries) {
        Roads data = new Roads();
        for (Tag t : tag.getList("roads", Tag.TAG_COMPOUND)) {
            CompoundTag r = (CompoundTag) t;
            long[] from = r.getLongArray("from");
            long[] to = r.getLongArray("to");
            int[] kinds = r.getIntArray("kinds");
            int[] ticks = r.getIntArray("ticks");
            long[] signatures = r.getLongArray("signatures");
            int[] worked = r.getIntArray("worked");
            int[] failed = r.getIntArray("failed");
            List<Piece> pieces = new ArrayList<>();
            for (int i = 0; i < from.length; i++) {
                pieces.add(new Piece(BlockPos.of(from[i]), new Planner.Step(BlockPos.of(to[i]), Planner.Kind.values()[kinds[i]], ticks[i] / 100.0),
                        signatures[i], worked[i], failed[i]));
            }
            if (!pieces.isEmpty()) {
                data.roads.add(new Road(r.getString("dimension"), pieces));
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        ListTag list = new ListTag();
        for (Road road : roads) {
            CompoundTag r = new CompoundTag();
            r.putString("dimension", road.dimension);
            int n = road.pieces.size();
            long[] from = new long[n];
            long[] to = new long[n];
            int[] kinds = new int[n];
            int[] ticks = new int[n];
            long[] signatures = new long[n];
            int[] worked = new int[n];
            int[] failed = new int[n];
            for (int i = 0; i < n; i++) {
                Piece p = road.pieces.get(i);
                from[i] = p.from.asLong();
                to[i] = p.step.to().asLong();
                kinds[i] = p.step.kind().ordinal();
                ticks[i] = (int) Math.round(p.step.ticks() * 100);
                signatures[i] = p.signature;
                worked[i] = p.worked;
                failed[i] = p.failed;
            }
            r.put("from", new LongArrayTag(from));
            r.put("to", new LongArrayTag(to));
            r.put("kinds", new IntArrayTag(kinds));
            r.put("ticks", new IntArrayTag(ticks));
            r.put("signatures", new LongArrayTag(signatures));
            r.put("worked", new IntArrayTag(worked));
            r.put("failed", new IntArrayTag(failed));
            list.add(r);
        }
        tag.put("roads", list);
        return tag;
    }

    static String id(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }
}
