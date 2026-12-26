package io.github.lito130965.trodline;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
 * Directed moves a body has completed, kept as roads in the world and indexed by junction in memory.
 * The planner checks current terrain before using a move and accounts for previous failures in its cost.
 */
public final class Roads extends SavedData {
    private static final int MOST = 200;
    /** Roads shorter than this are not worth keeping. */
    private static final int SHORTEST = 4;
    /** A piece that failed this often, and more often than it worked, is not taken. */
    private static final int DISTRUSTED = 3;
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

        double penalty() {
            return 2.0 * failed / (worked + failed + 1);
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

    /** Directed junctions. Only match moves freshly generated from the current world. */
    static final class Graph {
        private final Map<BlockPos, List<Piece>> outgoing = new HashMap<>();

        Piece match(BlockPos from, Planner.Step step) {
            Piece best = null;
            for (Piece piece : outgoing.getOrDefault(from, List.of())) {
                if (piece.step.kind() == step.kind() && piece.step.to().equals(step.to())
                        && (best == null || piece.penalty() < best.penalty())) {
                    best = piece;
                }
            }
            return best;
        }

        boolean leaves(BlockPos from) {
            return outgoing.containsKey(from);
        }
    }

    private final Map<String, Graph> graphs = new HashMap<>();

    Graph graph(Level level) {
        return graphs.computeIfAbsent(level.dimension().location().toString(), dimension -> {
            Graph graph = new Graph();
            for (Road road : roads) {
                if (road.dimension.equals(dimension)) {
                    for (Piece piece : road.pieces) {
                        graph.outgoing.computeIfAbsent(piece.from, key -> new ArrayList<>()).add(piece);
                    }
                }
            }
            return graph;
        });
    }

    private final List<Road> roads = new ArrayList<>();

    private static final SavedData.Factory<Roads> FACTORY = new SavedData.Factory<>(Roads::new, Roads::load, null);

    /**
     * The roads kept in the world under a name of the caller's own: what one kind of body trusts, another need not.
     */
    public static Roads of(ServerLevel level, String name) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(FACTORY, name);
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
        Graph previous = graph(level);
        roads.removeIf(r -> r.dimension.equals(dimension) && r.pieces.get(0).from.closerThan(from, 2)
                && r.pieces.get(r.pieces.size() - 1).step.to().closerThan(end, 2));
        List<Piece> pieces = new ArrayList<>();
        BlockPos at = from;
        for (Planner.Step step : steps) {
            Piece known = previous.match(at, step);
            pieces.add(known == null ? new Piece(at, step, signature(level, at, step.to()), 1, 0) : known);
            at = step.to();
        }
        graphs.clear();
        roads.add(new Road(dimension, pieces));
        while (roads.size() > MOST) {
            roads.remove(0);
        }
        setDirty();
    }

    public void ran(Level level, Piece piece, boolean ok) {
        if (ok) {
            piece.worked++;
            piece.signature = signature(level, piece.from, piece.step.to());
        } else {
            piece.failed++;
        }
        setDirty();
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
