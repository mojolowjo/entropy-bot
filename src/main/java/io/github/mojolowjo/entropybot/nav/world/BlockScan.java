package io.github.mojolowjo.entropybot.nav.world;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Off Baritone, step 9a (plans/off-baritone/step-9-drop-the-jar.md): our own search of the loaded chunks for blocks of a set,
 * in place of Baritone's world scanner ({@code IWorldScanner.scanChunkRadius}, the fork's FasterWorldScanner). It gives the
 * same cells in the same order, so the {@code max} first ones are the same too:
 * <ul>
 * <li>chunks in rings round the bot's chunk, the nearest ring first; a chunk that is not loaded is passed over;</li>
 * <li>in a chunk the bot's own section first, then one up, one down, and so on;</li>
 * <li>in a section by y, then z, then x; a section of one single block state by x, then y, then z (Baritone's order).</li>
 * </ul>
 * A section whose palette holds none of the blocks is never read. The scan stops at {@code max} cells. It only reads: what
 * the bot may KNOW of the cells found (exposed, seen, fair play) is judged by the caller ({@code aa.Nearby}), as before.
 *
 * <p>Call it on the game thread: it reads the sections the game changes there. (JUnit: BlockScanTest, ScanMatchForkTest.)
 * Loader notes: vanilla only ({@code LevelChunkSection.hasOnlyAir/maybeHas/getBlockState/getStates},
 * {@code PalettedContainer.getSerializedSize}); Fabric the same.
 */
public final class BlockScan {
    private BlockScan() {}

    /** The loaded chunks' sections, bottom up. */
    public interface Chunks {
        /** The chunk's sections, the lowest first; null: the chunk is not loaded. */
        LevelChunkSection[] sections(int chunkX, int chunkZ);
        /** The y of the lowest section's lowest cell. */
        int minY();
    }

    /** What one scan looked at, for the slow-scan line. */
    public static final class Seen {
        /** Loaded chunks looked at. */
        public int chunks;
        /** Sections read cell by cell: their palette names a wanted block. */
        public int sections;
    }

    private static final int SIDE = LevelChunkSection.SECTION_WIDTH;

    /**
     * Up to {@code max} cells holding a block of {@code blocks}, as {x, y, z}.
     *
     * @param feet   the bot's feet ({@link #feet}): the rings start at its chunk, the sections at its section
     * @param rings  how many rings of CHUNKS, the bot's own chunk counted as the first (0 and 1: that chunk only)
     * @param max    the most cells; below 0: no limit
     */
    public static List<int[]> find(Chunks chunks, int[] feet, Set<Block> blocks, int rings, int max) {
        return find(chunks, feet, blocks, rings, max, new Seen());
    }

    /** As above; {@code seen} is filled with what was looked at. */
    public static List<int[]> find(Chunks chunks, int[] feet, Set<Block> blocks, int rings, int max, Seen seen) {
        List<int[]> out = new ArrayList<>();
        if (blocks.isEmpty() || max == 0) return out;
        Predicate<BlockState> wanted = s -> blocks.contains(s.getBlock());
        int section = Math.floorDiv(feet[1] - chunks.minY(), SIDE);
        for (int[] c : rings(Math.floorDiv(feet[0], SIDE), Math.floorDiv(feet[2], SIDE), rings)) {
            LevelChunkSection[] ss = chunks.sections(c[0], c[1]);
            if (ss == null) continue;
            seen.chunks++;
            for (int i : sectionOrder(section, ss.length)) {
                if (read(ss[i], wanted, c[0] * SIDE, chunks.minY() + i * SIDE, c[1] * SIDE, max, out, seen)) return out;
            }
        }
        return out;
    }

    /**
     * The cell the scan starts from, as Baritone's playerFeet: the feet lifted 0.1251, so farmland, a path or soul sand counts
     * as stood on and not in; one cell up from a slab, or from snow of 5 or more layers. {@code at}: the block at a cell.
     */
    public static int[] feet(double x, double y, double z, Function<BlockPos, BlockState> at) {
        BlockPos p = BlockPos.containing(x, y + 0.1251, z);                    // structural: the fork's lift
        BlockState s = at.apply(p);
        boolean up = s.getBlock() instanceof SlabBlock || s.getBlock() instanceof SnowLayerBlock && s.getValue(SnowLayerBlock.LAYERS) >= 5;   // structural: snow the body stands above
        return new int[]{p.getX(), up ? p.getY() + 1 : p.getY(), p.getZ()};
    }

    /** The chunks {x, z} of the rings round (cx, cz), the nearest ring first; in a ring the middles of its sides before its corners. */
    static List<int[]> rings(int cx, int cz, int rings) {
        List<int[]> out = new ArrayList<>();
        out.add(new int[]{cx, cz});
        for (int i = 1; i < rings; i++) {
            for (int j = 0; j <= i; j++) {
                out.add(new int[]{cx - j, cz - i});
                if (j != 0) {
                    out.add(new int[]{cx + j, cz - i});
                    out.add(new int[]{cx - j, cz + i});
                }
                out.add(new int[]{cx + j, cz + i});
                if (j != i) {
                    out.add(new int[]{cx - i, cz - j});
                    out.add(new int[]{cx + i, cz - j});
                    if (j != 0) {
                        out.add(new int[]{cx - i, cz + j});
                        out.add(new int[]{cx + i, cz + j});
                    }
                }
            }
        }
        return out;
    }

    /** Section indices: {@code from}, one below, one above, two below, ...; only those of 0..n-1 (the bot may be above or below the world). */
    static int[] sectionOrder(int from, int n) {
        int[] out = new int[n];
        int k = 0;
        for (int up = from, down = from - 1; up < n || down >= 0; up++, down--) {
            if (up >= 0 && up < n) out[k++] = up;
            if (down >= 0 && down < n) out[k++] = down;
        }
        return out;
    }

    /** Adds the section's cells; true: {@code max} is reached. */
    private static boolean read(LevelChunkSection s, Predicate<BlockState> wanted, int x0, int y0, int z0, int max, List<int[]> out, Seen seen) {
        if (s == null || s.hasOnlyAir() || !s.maybeHas(wanted)) return false;
        seen.sections++;
        if (oneState(s.getStates())) {
            for (int x = 0; x < SIDE; x++) for (int y = 0; y < SIDE; y++) for (int z = 0; z < SIDE; z++) {
                out.add(new int[]{x0 + x, y0 + y, z0 + z});
                if (out.size() == max) return true;
            }
            return false;
        }
        for (int y = 0; y < SIDE; y++) for (int z = 0; z < SIDE; z++) for (int x = 0; x < SIDE; x++) {
            if (!wanted.test(s.getBlockState(x, y, z))) continue;
            out.add(new int[]{x0 + x, y0 + y, z0 + z});
            if (out.size() == max) return true;
        }
        return false;
    }

    /** The section keeps one state for all its cells: it has no cell storage, so its packet is a few bytes and not over 2,000. */
    private static boolean oneState(PalettedContainer<BlockState> c) {
        return c.getSerializedSize() < LevelChunkSection.SECTION_SIZE / 2;      // structural: the smallest cell storage is 4 bits a cell
    }
}
