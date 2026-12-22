package io.github.mojolowjo.entropybot.nav.world;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.List;
import java.util.Set;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Off Baritone 9a: the scan of the loaded chunks: which cells, in which order, and when it stops. */
class BlockScanTest {
    static BlockState log, stone;
    static Set<Block> logs;

    @BeforeAll
    static void boot() {
        GameBoot.boot();
        log = Blocks.OAK_LOG.defaultBlockState();
        stone = Blocks.STONE.defaultBlockState();
        logs = Set.of(Blocks.OAK_LOG);
    }

    static final int[] FEET = {8, 64, 8};

    static String text(List<int[]> cells) {
        StringBuilder b = new StringBuilder();
        for (int[] c : cells) b.append(c[0]).append(' ').append(c[1]).append(' ').append(c[2]).append("; ");
        return b.toString();
    }

    @Test void nearestRingFirstThenTheBotsSectionUpAndDown() {
        SectionWorld w = new SectionWorld();
        w.set(40, 64, 8, log).set(-1, 64, 8, log).set(3, 90, 3, log).set(3, 60, 3, log).set(3, 70, 3, log).set(3, -64, 3, log);
        assertEquals("3 70 3; 3 60 3; 3 90 3; 3 -64 3; -1 64 8; 40 64 8; ", text(BlockScan.find(w, FEET, logs, 32, 64)));
    }

    @Test void theRingsAreChunksAndTheFirstIsTheBotsOwn() {
        SectionWorld w = new SectionWorld().set(3, 64, 3, log).set(20, 64, 3, log).set(40, 64, 3, log);
        assertEquals(1, BlockScan.find(w, FEET, logs, 0, 64).size());
        assertEquals(1, BlockScan.find(w, FEET, logs, 1, 64).size());
        assertEquals(2, BlockScan.find(w, FEET, logs, 2, 64).size());
        assertEquals(3, BlockScan.find(w, FEET, logs, 3, 64).size());
        assertEquals(63 * 63, BlockScan.rings(0, 0, 32).stream().map(c -> c[0] + " " + c[1]).distinct().count(), "every chunk once");
        assertEquals(63 * 63, BlockScan.rings(0, 0, 32).size());
    }

    @Test void theFeetAreTheCellStoodInAsTheForkCountsIt() {
        java.util.function.Function<net.minecraft.core.BlockPos, BlockState> air = p -> Blocks.AIR.defaultBlockState();
        assertArrayEquals(new int[]{-1, 64, 2}, BlockScan.feet(-0.5, 64, 2.5, air));
        assertArrayEquals(new int[]{0, 64, 0}, BlockScan.feet(0.5, 63.9375, 0.5, air), "on farmland or a path");
        assertArrayEquals(new int[]{0, 64, 0}, BlockScan.feet(0.5, 63.875, 0.5, air), "on soul sand");
        assertArrayEquals(new int[]{0, 63, 0}, BlockScan.feet(0.5, 63.5, 0.5, air));
        assertArrayEquals(new int[]{0, 64, 0}, BlockScan.feet(0.5, 63.5, 0.5, p -> Blocks.STONE_SLAB.defaultBlockState()), "on a slab");
        BlockState snow = Blocks.SNOW.defaultBlockState();
        assertArrayEquals(new int[]{0, 64, 0}, BlockScan.feet(0.5, 63.5, 0.5, p -> snow.setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 5)));
        assertArrayEquals(new int[]{0, 63, 0}, BlockScan.feet(0.5, 63.375, 0.5, p -> snow.setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, 4)));
    }

    @Test void stopsAtTheMost() {
        SectionWorld w = new SectionWorld();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) w.set(x, 64, z, log);
        assertEquals(64, BlockScan.find(w, FEET, logs, 32, 64).size());
        assertEquals(256, BlockScan.find(w, FEET, logs, 32, -1).size(), "below 0: no limit");
        assertEquals(0, BlockScan.find(w, FEET, logs, 32, 0).size());
    }

    @Test void aSectionOfOneStateIsRead() {
        SectionWorld w = new SectionWorld();
        w.load(0, 0)[2] = SectionWorld.section(stone);
        List<int[]> all = BlockScan.find(w, FEET, Set.of(Blocks.STONE), 1, -1);
        assertEquals(4096, all.size());
        assertTrue(all.stream().allMatch(c -> c[1] >= -32 && c[1] < -16), "the third section from the bottom");
        assertEquals("0 -32 0; 0 -32 1; ", text(BlockScan.find(w, FEET, Set.of(Blocks.STONE), 1, 2)));
    }

    @Test void nothingAskedNothingFoundAndNoSectionReadsAsNone() {
        SectionWorld w = new SectionWorld().set(3, 64, 3, log);
        w.load(0, 0)[0] = null;
        assertEquals(0, BlockScan.find(w, FEET, Set.of(), 32, 64).size());
        assertEquals(0, BlockScan.find(w, FEET, Set.of(Blocks.DIAMOND_ORE), 32, 64).size());
        assertEquals(1, BlockScan.find(w, FEET, logs, 32, 64).size());
        assertEquals(0, BlockScan.find(new SectionWorld(), FEET, logs, 32, 64).size(), "nothing loaded");
    }

    @Test void theBotAboveOrBelowTheWorldStillScansIt() {
        SectionWorld w = new SectionWorld().set(3, 64, 3, log).set(3, -64, 3, log);
        assertEquals("3 64 3; 3 -64 3; ", text(BlockScan.find(w, new int[]{8, 400, 8}, logs, 1, 64)));
        assertEquals("3 -64 3; 3 64 3; ", text(BlockScan.find(w, new int[]{8, -90, 8}, logs, 1, 64)));
        assertArrayEquals(new int[]{2, 1, 0}, BlockScan.sectionOrder(30, 3));
        assertArrayEquals(new int[]{0, 1, 2}, BlockScan.sectionOrder(-4, 3));
        assertArrayEquals(new int[]{1, 0, 2}, BlockScan.sectionOrder(1, 3));
    }
}
