package io.github.mojolowjo.entropybot.nav.world;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Off Baritone 9a: what a scan of a full world costs, 25 by 25 loaded chunks with every section full of mixed stone. The times
 * are printed, not judged (they are the machine's); what is judged is how much each scan had to read, which decides the time.
 */
class BlockScanTimeTest {
    static final int CHUNKS = 25, ALL = CHUNKS * CHUNKS, SECTIONS = ALL * SectionWorld.SECTIONS;
    static final int[] FEET = {8, 64, 8};
    static SectionWorld world;

    @BeforeAll
    static void build() {
        GameBoot.boot();
        world = new SectionWorld();
        BlockState[] mix = {Blocks.STONE.defaultBlockState(), Blocks.DEEPSLATE.defaultBlockState(), Blocks.ANDESITE.defaultBlockState(), Blocks.DIORITE.defaultBlockState(), Blocks.GRAVEL.defaultBlockState()};
        Random r = new Random(20261216);
        for (int cx = -CHUNKS / 2; cx <= CHUNKS / 2; cx++) for (int cz = -CHUNKS / 2; cz <= CHUNKS / 2; cz++) {
            for (LevelChunkSection s : world.load(cx, cz)) {
                for (int i = 0; i < LevelChunkSection.SECTION_SIZE; i++) s.setBlockState(i & 15, i >> 8, i >> 4 & 15, mix[r.nextInt(mix.length)], false);
                s.setBlockState(5, 5, 5, Blocks.COAL_ORE.defaultBlockState(), false);          // one cell of it in every section
                s.setBlockState(6, 6, 6, Blocks.IRON_ORE.defaultBlockState(), false);          // dug away again: the palette keeps the name
                s.setBlockState(6, 6, 6, mix[0], false);
            }
        }
    }

    /** The scan's cells and what it read; prints the median and the worst of the runs after a warm-up. */
    static BlockScan.Seen time(String what, Block block, int max, int runs, int cells) {
        BlockScan.Seen seen = null;
        long[] ns = new long[runs];
        for (int i = -runs; i < runs; i++) {
            seen = new BlockScan.Seen();
            long t = System.nanoTime();
            List<int[]> out = BlockScan.find(world, FEET, Set.of(block), 32, max, seen);
            t = System.nanoTime() - t;
            assertEquals(cells, out.size(), what);
            if (i >= 0) ns[i] = t;
        }
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT, "scan time, %s: median %.2f ms, worst %.2f ms of %d (%d chunks, %d sections read, %d cells)%n",
                what, ns[runs / 2] / 1e6, ns[runs - 1] / 1e6, runs, seen.chunks, seen.sections, cells);
        return seen;
    }

    @Test void aBlockInNoPaletteReadsNoSection() {
        BlockScan.Seen s = time("in no palette", Blocks.DIAMOND_ORE, 64, 100, 0);
        assertEquals(ALL, s.chunks);
        assertEquals(0, s.sections);
    }

    @Test void aBlockInEveryPaletteStopsAtTheMost() {
        BlockScan.Seen s = time("in every palette, one cell a section, at most 64", Blocks.COAL_ORE, 64, 100, 64);
        assertEquals(3, s.chunks);
        assertEquals(64, s.sections);
    }

    @Test void aBlockInEveryPaletteButInNoCellReadsTheWholeWorld() {
        BlockScan.Seen s = time("in every palette, in no cell", Blocks.IRON_ORE, 64, 10, 0);
        assertEquals(ALL, s.chunks);
        assertEquals(SECTIONS, s.sections);
    }
}
