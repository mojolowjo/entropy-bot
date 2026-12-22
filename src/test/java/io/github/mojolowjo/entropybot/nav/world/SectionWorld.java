package io.github.mojolowjo.entropybot.nav.world;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

/** Test world for the scan: chunks of the game's own sections, set cell by cell; a chunk never touched is not loaded. Overworld height. */
public final class SectionWorld implements BlockScan.Chunks {
    public static final int MIN_Y = -64, SECTIONS = 24;
    private final Map<Long, LevelChunkSection[]> chunks = new HashMap<>();

    /** The chunk, loaded (all air when new). */
    public LevelChunkSection[] load(int cx, int cz) {
        return chunks.computeIfAbsent(key(cx, cz), k -> {
            LevelChunkSection[] out = new LevelChunkSection[SECTIONS];
            for (int i = 0; i < SECTIONS; i++) out[i] = section(Blocks.AIR.defaultBlockState());
            return out;
        });
    }

    /** A section of one state for all its cells. */
    public static LevelChunkSection section(BlockState all) {
        return new LevelChunkSection(new PalettedContainer<>(Block.BLOCK_STATE_REGISTRY, all, PalettedContainer.Strategy.SECTION_STATES), null);
    }

    public SectionWorld set(int x, int y, int z, BlockState s) {
        load(x >> 4, z >> 4)[(y - MIN_Y) >> 4].setBlockState(x & 15, y & 15, z & 15, s, false);
        return this;
    }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xffffffffL); }

    @Override public LevelChunkSection[] sections(int cx, int cz) { return chunks.get(key(cx, cz)); }
    @Override public int minY() { return MIN_Y; }
}
