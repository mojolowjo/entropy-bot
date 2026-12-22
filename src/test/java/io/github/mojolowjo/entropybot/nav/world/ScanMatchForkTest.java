package io.github.mojolowjo.entropybot.nav.world;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import io.github.mojolowjo.entropybot.sim.Scenario;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Off Baritone 9a: our {@link BlockScan} finds the cells the fork's FasterWorldScanner found, in its order (its photo:
 * {@link ForkPhoto}). The worlds: every 4th saved game cube of the sim as chunk sections, and four made ones whose sections
 * hold 1, 2, 20 and 400 states (the game keeps each of these another way). Each is asked for several block sets, with the
 * game's settings (32 rings, 64 cells), near ones only, and with no limit.
 */
public class ScanMatchForkTest {

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    /** One side's scan. */
    public interface Side { List<int[]> find(SectionWorld w, int[] feet, Set<Block> blocks, int rings, int max) throws Exception; }

    static Map<String, Set<Block>> sets() {
        Set<Block> logs = new LinkedHashSet<>();
        for (Block b : BuiltInRegistries.BLOCK) if (BuiltInRegistries.BLOCK.getKey(b).getPath().endsWith("_log")) logs.add(b);
        Map<String, Set<Block>> out = new LinkedHashMap<>();
        out.put("logs", logs);
        out.put("stone", Set.of(Blocks.STONE));
        out.put("coal", Set.of(Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE));
        out.put("iron", Set.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE));
        out.put("dirt or grass", Set.of(Blocks.DIRT, Blocks.GRASS_BLOCK));
        out.put("water", Set.of(Blocks.WATER));
        out.put("air", Set.of(Blocks.AIR));
        out.put("a table or furnace", Set.of(Blocks.CRAFTING_TABLE, Blocks.FURNACE));
        return out;
    }

    static SectionWorld cube(Scenario s) {
        SectionWorld w = new SectionWorld();
        SearchMatchForkTest.ScenarioView v = new SearchMatchForkTest.ScenarioView(s);
        for (int x = s.x0; x < s.x0 + s.sx; x++) for (int z = s.z0; z < s.z0 + s.sz; z++) for (int y = Math.max(s.y0, -64); y < s.y0 + s.sy; y++) w.set(x, y, z, v.get0(x, y, z));
        return w;
    }

    /** 3 by 3 chunks; every other section mixes {@code kinds} states, the rest are one state throughout. */
    static SectionWorld made(int kinds) {
        Random r = new Random(kinds);
        List<BlockState> p = new ArrayList<>(List.of(Blocks.STONE.defaultBlockState(), Blocks.WATER.defaultBlockState()));
        for (BlockState s : Block.BLOCK_STATE_REGISTRY) if (p.size() < kinds && r.nextInt(40) == 0) p.add(s);
        SectionWorld w = new SectionWorld();
        for (int cx = -1; cx <= 1; cx++) for (int cz = -1; cz <= 1; cz++) for (int i = 0; i < SectionWorld.SECTIONS; i++) {
            if (kinds == 1 || (i + cx + cz & 1) == 0) {
                w.load(cx, cz)[i] = SectionWorld.section(i % 3 == 0 ? Blocks.STONE.defaultBlockState() : i % 3 == 1 ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState());
                continue;
            }
            for (int c = 0; c < 4096; c++) w.set(cx * 16 + (c & 15), SectionWorld.MIN_Y + i * 16 + (c >> 8), cz * 16 + (c >> 4 & 15), p.get(r.nextInt(p.size())));
        }
        return w;
    }

    private static final int[][] ASKS = {{32, 64}, {2, 64}, {32, -1}};           // rings, most cells

    public static ForkPhoto.Names names() { return new ForkPhoto.Names(i -> ASKS[i][0] + " rings, at most " + ASKS[i][1]); }

    private static String text(List<int[]> cells, boolean whole) {
        StringBuilder b = new StringBuilder();
        for (int[] c : cells) b.append(c[0]).append(' ').append(c[1]).append(' ').append(c[2]).append(',');
        if (whole) return b.toString();
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();                     // no limit: too many to write down
        crc.update(b.toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        return cells.size() + " cells, sum " + Long.toHexString(crc.getValue());
    }

    private static void ask(Side side, String name, SectionWorld w, int[] feet, ForkPhoto.Rows out) throws Exception {
        for (Map.Entry<String, Set<Block>> e : sets().entrySet()) {
            List<String> answers = new ArrayList<>();
            for (int[] a : ASKS) answers.add(text(side.find(w, feet, e.getValue(), a[0], a[1]), a[1] >= 0));
            out.row(name + ": " + e.getKey(), answers);
        }
    }

    public static void ask(Side side, ForkPhoto.Rows out) throws Exception {
        for (java.nio.file.Path f : SearchMatchForkTest.worlds()) {
            Scenario s = Scenario.read(f);
            ask(side, f.getFileName().toString(), cube(s), s.feet, out);
        }
        for (int kinds : new int[]{1, 2, 20, 400}) ask(side, "made of " + kinds, made(kinds), new int[]{5, 70, -3}, out);
    }

    @Test
    void ourScanFindsTheForksCellsInItsOrder() throws Exception {
        int[] found = {0};
        ForkPhoto.compare("scan", names(), out -> ask(BlockScan::find, (key, answers) -> {
            if (!answers.get(0).isEmpty()) found[0]++;
            out.row(key, answers);
        }));
        assertTrue(found[0] > 100, "only " + found[0] + " scans found a block");
    }
}
