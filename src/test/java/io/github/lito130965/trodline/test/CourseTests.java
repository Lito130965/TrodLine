package io.github.lito130965.trodline.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lito130965.trodline.Navigator;
import io.github.lito130965.trodline.TrodLine;
import io.github.lito130965.trodline.World;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Walks routes over the blocks of a real place, which stays outside the project: a folder named by
 * {@code -Dtrodline.course} holds {@code blocks.txt} (lines {@code x y z state}) and {@code routes.txt} (lines
 * {@code name x y z x y z yes|no}, whether the way must be found). {@code entities.txt}, if there, holds the boats and
 * carts of the place (lines {@code type x y z yaw}), put back before every route. Several folders are parted by commas.
 * Without one there is nothing to test.
 */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class CourseTests {
    private static final String FOLDERS = System.getProperty("trodline.course", "");
    /** Where the first place is put, away from the other tests, and high enough that a fall ends the route. */
    private static final BlockPos OFFSET = new BlockPos(4000, 120, 0);
    private static final int BETWEEN_PLACES = 2000;
    private static final int DEEPEST_FALL = 40;
    private static final int SETTLE = 12;
    private static final int PAUSE = 2;
    /** Standing against a block is no overlap. */
    private static final double TOUCH = 1.0E-3;
    private static final int LONGEST = 20_000;
    private static final int PLANNED = 5;
    /** A search this long is measured once: over a whole island it takes seconds. */
    private static final double LONG_SEARCH_MS = 500;
    /** Neighbours are not told: signs and torches must not drop while the place is laid block by block. */
    private static final int QUIET = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private record Route(String name, Vec3 start, BlockPos to, boolean passable) {
        BlockPos from(World world) {
            return World.bodyCell(world, start.x, start.y, start.z);
        }
    }

    private final Path folder;
    private final BlockPos offset;

    private CourseTests(Path folder, BlockPos offset) {
        this.folder = folder;
        this.offset = offset;
    }

    @GameTestGenerator
    public static Collection<TestFunction> courses() {
        if (FOLDERS.isEmpty()) {
            return List.of();
        }
        List<TestFunction> places = new ArrayList<>();
        for (String name : FOLDERS.split(",")) {
            CourseTests place = new CourseTests(Path.of(name), OFFSET.south(places.size() * BETWEEN_PLACES));
            // A batch each: they are walked one after another, and the times of searching are not each other's.
            String batch = "course" + places.size();
            places.add(new TestFunction(batch, "coursetests." + place.folder.getFileName().toString().toLowerCase(Locale.ROOT),
                    TrodLine.MOD_ID + ":" + Course.TEMPLATE, Rotation.NONE, LONGEST * 20, 0, true, place::walk));
        }
        return places;
    }

    /** Whole numbers name the cell to stand in, others the exact place, which may be off the middle or in the air. */
    private Route route(ServerLevel level, String[] words) {
        Vec3 start;
        if (words[1].contains(".")) {
            start = new Vec3(Double.parseDouble(words[1]), Double.parseDouble(words[2]), Double.parseDouble(words[3]))
                    .add(Vec3.atLowerCornerOf(offset));
        } else {
            BlockPos cell = at(words, 1);
            start = new Vec3(cell.getX() + 0.5, new World(level).floor(cell), cell.getZ() + 0.5);
        }
        return new Route(words[0], start, at(words, 4), words.length < 8 || words[7].equals("yes"));
    }

    private BlockPos at(String[] words, int first) {
        return new BlockPos(Integer.parseInt(words[first]), Integer.parseInt(words[first + 1]), Integer.parseInt(words[first + 2])).offset(offset);
    }

    private List<String[]> lines(String file) {
        try {
            return Files.readAllLines(folder.resolve(file)).stream().filter(line -> !line.isBlank() && !line.startsWith("#"))
                    .map(line -> line.split(" ")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void lay(ServerLevel level) {
        // Nothing grows, dries up or falls off while the routes are walked.
        level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, level.getServer());
        try {
            for (String[] words : lines("blocks.txt")) {
                BlockPos pos = at(words, 0);
                level.setChunkForced(pos.getX() >> 4, pos.getZ() >> 4, true);
                BlockState state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), words[3], false).blockState();
                level.setBlock(pos, state, QUIET);
            }
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(e);
        }
    }

    /** The same boats at the same places for every route, whatever the one before did to them. */
    private List<Entity> furnish(ServerLevel level) {
        if (!Files.exists(folder.resolve("entities.txt"))) {
            return List.of();
        }
        List<Entity> out = new ArrayList<>();
        for (String[] words : lines("entities.txt")) {
            Entity entity = BuiltInRegistries.ENTITY_TYPE.get(ResourceLocation.parse(words[0])).create(level);
            entity.moveTo(Double.parseDouble(words[1]) + offset.getX(), Double.parseDouble(words[2]) + offset.getY(),
                    Double.parseDouble(words[3]) + offset.getZ(), Float.parseFloat(words[4]), 0);
            level.addFreshEntity(entity);
            out.add(entity);
        }
        return out;
    }

    /** The time of the whole search without slices, the quickest of a few so that a busy machine counts less. */
    private static double plan(ServerLevel level, Route route) {
        double best = Double.MAX_VALUE;
        for (int i = 0; i < PLANNED && (i == 0 || best < LONG_SEARCH_MS); i++) {
            long started = System.nanoTime();
            World world = new World(level);
            Navigator.start(world, route.from(world), route.to);
            best = Math.min(best, (System.nanoTime() - started) / 1e6);
        }
        return best;
    }

    private static BlockPos standsAt(ServerLevel level, TestBody body) {
        return World.bodyCell(new World(level), body.getX(), body.getY(), body.getZ());
    }

    private void walk(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        lay(level);
        List<Route> routes = lines("routes.txt").stream().map(words -> route(level, words)).toList();
        List<String> wrong = new ArrayList<>();
        int[] index = {0};
        int[] tick = {0};
        double[] planned = {0};
        // What it lost before it was told to go is not the walk's doing.
        float[] health = {0};
        boolean[] inside = {false};
        TestBody[] body = {null};
        List<Entity> furniture = new ArrayList<>();
        helper.onEachTick(() -> {
            if (index[0] >= routes.size()) {
                if (wrong.isEmpty()) {
                    helper.succeed();
                } else {
                    helper.fail("not as expected: " + wrong);
                }
                return;
            }
            Route route = routes.get(index[0]);
            int now = tick[0]++;
            if (now < PAUSE) {
                return;
            }
            if (body[0] == null) {
                planned[0] = plan(level, route);
                furniture.addAll(furnish(level));
                body[0] = new TestBody(level, route.start);
                // Laid from another hour than the route: the body is hurt and pushed about before its first step.
                inside[0] = level.getBlockCollisions(body[0], body[0].getBoundingBox().deflate(TOUCH)).iterator().hasNext();
                return;
            }
            if (now == PAUSE + SETTLE) {
                health[0] = body[0].getHealth();
                body[0].walkTo(route.to);
            }
            Navigator.Outcome end = body[0].outcome;
            if (end == null && body[0].getY() < Math.min(route.start.y, route.to.getY()) - DEEPEST_FALL) {
                end = new Navigator.Outcome(Navigator.Reason.STUCK, "fell at " + body[0].position().subtract(Vec3.atLowerCornerOf(offset)));
            }
            if (end == null && now < LONGEST) {
                return;
            }
            boolean ok = end != null && end.ok() && standsAt(level, body[0]).equals(route.to) && body[0].getHealth() >= health[0]
                    && body[0].keys() == null;
            TrodLine.LOGGER.info(String.format(Locale.ROOT, "[course] %s/%s %s plan %.1f ms, %d hp: %s", folder.getFileName(), route.name, ok ? "PASSED" : "refused",
                    planned[0], Math.round(body[0].getHealth()), (end == null ? "still walking" : end.message())
                    + (inside[0] ? "; it began inside a block of the place" : "")));
            if (ok != route.passable) {
                wrong.add(route.name);
            }
            body[0].discard();
            furniture.forEach(Entity::discard);
            furniture.clear();
            body[0] = null;
            tick[0] = 0;
            index[0]++;
        });
    }
}
