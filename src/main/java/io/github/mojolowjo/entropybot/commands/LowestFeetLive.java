package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.cave.LowestFeet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * off-baritone step 1a: {@link LowestFeet} read from the 3 x 3 chunks around the feet, kept per chunk (the floor does not
 * change). No chunk of them loaded: null, not known, and nothing is held (said once a level). Client tick only.
 * Pure part: LowestFeet (JUnit: LowestFeetTest). Loader notes: vanilla Level#getMinBuildHeight, LevelChunk#getBlockState,
 * BlockBehaviour.BlockStateBase#getDestroySpeed (under 0: unbreakable).
 */
final class LowestFeetLive {
    private static final Logger LOG = LoggerFactory.getLogger("entropybot");
    private static final int CHUNK = 16;                 // structural: a chunk's width
    private static final int KEEP = 4096;                // structural: chunks kept before the map starts over
    private static WeakReference<Level> level = new WeakReference<>(null);
    private static final Map<Long, Integer> byChunk = new HashMap<>();
    private static boolean said;

    private LowestFeetLive() {}

    static Integer now() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return null;
        Level lv = mc.level;
        if (level.get() != lv) {
            level = new WeakReference<>(lv);
            byChunk.clear();
            said = false;
        }
        if (byChunk.size() > KEEP) byChunk.clear();
        ChunkPos at = mc.player.chunkPosition();
        Integer out = null;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Integer one = chunk(lv, at.x + dx, at.z + dz);
            if (one != null) out = out == null ? one : Math.max(out, one);
        }
        if (!said) {
            said = true;
            LOG.info("[entropybot] the lowest level the feet can be on here: {}", out == null ? "not known (no chunk loaded round the feet), digs are not held" : "y " + out);
        }
        return out;
    }

    private static Integer chunk(Level lv, int cx, int cz) {
        long key = ChunkPos.asLong(cx, cz);
        Integer kept = byChunk.get(key);
        if (kept != null) return kept;
        if (!lv.hasChunk(cx, cz)) return null;
        LevelChunk ch = lv.getChunk(cx, cz);
        if (ch.isEmpty()) return null;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        Integer y = LowestFeet.of(lv.getMinBuildHeight(), lv.getMaxBuildHeight(), layer -> {
            for (int x = 0; x < CHUNK; x++) for (int z = 0; z < CHUNK; z++) {
                BlockState st = ch.getBlockState(p.set((cx << 4) + x, layer, (cz << 4) + z));   // structural: chunk to block
                if (st.getDestroySpeed(lv, p) < 0) return true;
            }
            return false;
        });
        if (y != null) byChunk.put(key, y);
        return y;
    }
}
