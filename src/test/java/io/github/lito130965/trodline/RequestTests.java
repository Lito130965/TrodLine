package io.github.lito130965.trodline;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** The world changes while a way is still being worked out. Beside the engine's own classes, for it deals the work out by hand. */
@GameTestHolder(TrodLine.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RequestTests {
    private static final String YARD = "yard_28";
    private static final int GROUND = 5;
    private static final int LENGTH = 17;
    private static final int WIDTH = 13;
    private static final int WALL = 3;
    /** Walls across the floor, each open at the other side than the one before. */
    private static final int[] WALLS = {3, 6, 9, 12, 15};
    /** The floor taken out under a passage: what is left of it there is too wide to walk and can be jumped. */
    private static final List<BlockPos> HOLE = List.of(new BlockPos(5, GROUND - 1, WIDTH), new BlockPos(6, GROUND - 1, WIDTH), new BlockPos(7, GROUND - 1, WIDTH));
    private static final int NODES = 24;
    private static final int MOST_SLICES = 4000;

    private RequestTests() {
    }

    @GameTest(template = YARD)
    public static void aFloorThatGoesMeanwhileIsNoRefusal(GameTestHelper h) {
        for (int x = 1; x <= LENGTH; x++) {
            for (int z = 1; z <= WIDTH; z++) {
                h.setBlock(new BlockPos(x, GROUND - 1, z), Blocks.STONE);
            }
        }
        for (int i = 0; i < WALLS.length; i++) {
            int open = i % 2 == 0 ? 1 : WIDTH;
            for (int z = 1; z <= WIDTH; z++) {
                for (int y = 0; y < WALL && z != open; y++) {
                    h.setBlock(new BlockPos(WALLS[i], GROUND + y, z), Blocks.STONE);
                }
            }
        }
        int whole = slices(h, -1);
        h.assertTrue(whole > 1, "it was worked out at once, nothing can go meanwhile");
        int step = Math.max(1, whole / 12);
        for (int at = 0; at < whole; at += step) {
            slices(h, at);
        }
        h.succeed();
    }

    /** How many slices the way takes with the floor gone after so many of them. */
    private static int slices(GameTestHelper h, int gone) {
        put(h, Blocks.STONE);
        Navigator.Request request = new Navigator.Request(new World(h.getLevel()), h.absolutePos(new BlockPos(1, GROUND, 7)),
                h.absolutePos(new BlockPos(LENGTH, GROUND, 7)), null, true, false);
        for (int slice = 0; slice < MOST_SLICES; slice++) {
            if (slice == gone) {
                put(h, Blocks.AIR);
            }
            Navigator.Start start = request.advance(new Planner.Budget(NODES, Long.MAX_VALUE / 2));
            if (start != null) {
                h.assertTrue(start.refused() == null, "the floor went after " + gone + " slices and it refused: " + start.refused());
                return slice + 1;
            }
        }
        h.fail("no answer after " + MOST_SLICES + " slices");
        return 0;
    }

    private static void put(GameTestHelper h, Block block) {
        HOLE.forEach(pos -> h.setBlock(pos, block));
    }
}
