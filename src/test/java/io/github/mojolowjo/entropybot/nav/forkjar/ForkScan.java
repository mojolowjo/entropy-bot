package io.github.mojolowjo.entropybot.nav.forkjar;

import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.BlockOptionalMetaLookup;
import baritone.api.utils.IPlayerContext;
import baritone.utils.accessor.IPalettedContainer;
import io.github.mojolowjo.entropybot.nav.world.SectionWorld;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.BitStorage;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.status.ChunkStatus;

/**
 * Off Baritone 9a: the fork's own scanner (FasterWorldScanner.scanChunkRadius, the call NearbyLive made) over a test world:
 * a client level, its chunk cache and its chunks allocated without a game, each answering only what the scanner asks. The
 * sections' cells stay in the game's own storage; Baritone's accessor to it (a mixin in the game) is a subclass here.
 */
final class ForkScan {
    private ForkScan() {}

    static final class Cells extends PalettedContainer<BlockState> implements IPalettedContainer<BlockState> {
        Cells(PalettedContainer<BlockState> of) throws Exception {
            super(Block.BLOCK_STATE_REGISTRY, Blocks.AIR.defaultBlockState(), Strategy.SECTION_STATES);
            Field f = PalettedContainer.class.getDeclaredField("data");
            f.setAccessible(true);
            f.set(this, f.get(of));
        }

        private Object part(String name) {
            try {
                Field f = PalettedContainer.class.getDeclaredField("data");
                f.setAccessible(true);
                Object data = f.get(this);
                Field p = data.getClass().getDeclaredField(name);
                p.setAccessible(true);
                return p.get(data);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }

        @SuppressWarnings("unchecked")
        @Override public Palette<BlockState> getPalette() { return (Palette<BlockState>) part("palette"); }
        @Override public BitStorage getStorage() { return (BitStorage) part("storage"); }
    }

    static final class Chunk extends LevelChunk {
        LevelChunkSection[] sections;

        Chunk() { super(null, null); }                                        // never run: allocated without a constructor

        @Override public LevelChunkSection[] getSections() { return sections; }
        @Override public int getMinBuildHeight() { return SectionWorld.MIN_Y; }
    }

    static final class Cache extends ClientChunkCache {
        SectionWorld world;
        java.util.concurrent.ConcurrentHashMap<LevelChunkSection[], Chunk> made;

        Cache() { super(null, 0); }                                           // never run

        @Override public boolean hasChunk(int x, int z) { return world.sections(x, z) != null; }
        @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean load) {
            LevelChunkSection[] s = world.sections(x, z);
            return s == null ? null : made.computeIfAbsent(s, k -> {
                try {
                    Chunk c = ForkMirror.allocate(Chunk.class);
                    c.sections = new LevelChunkSection[k.length];
                    for (int i = 0; i < k.length; i++) c.sections[i] = k[i] == null ? null : new LevelChunkSection(new Cells(k[i].getStates()), null);
                    return c;
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        }
    }

    static final class Level extends ClientLevel {
        Cache cache;

        Level() { super(null, null, null, null, 0, 0, null, null, false, 0); }   // never run

        @Override public ClientChunkCache getChunkSource() { return cache; }
        @Override public int getMinBuildHeight() { return SectionWorld.MIN_Y; }
    }

    private static SectionWorld last;
    private static Level level;

    static List<int[]> find(SectionWorld w, int[] feet, Set<Block> blocks, int rings, int max) throws Exception {
        if (w != last) {
            level = ForkMirror.allocate(Level.class);
            level.cache = ForkMirror.allocate(Cache.class);
            level.cache.world = w;
            level.cache.made = new java.util.concurrent.ConcurrentHashMap<>();
            last = w;
        }
        IPlayerContext ctx = (IPlayerContext) java.lang.reflect.Proxy.newProxyInstance(ForkScan.class.getClassLoader(), new Class<?>[]{IPlayerContext.class},
                (p, m, a) -> switch (m.getName()) {
                    case "world" -> level;
                    case "playerFeet" -> new BetterBlockPos(feet[0], feet[1], feet[2]);
                    default -> throw new UnsupportedOperationException("the scanner asks " + m.getName());
                });
        List<int[]> out = new ArrayList<>();
        for (BlockPos q : baritone.cache.FasterWorldScanner.INSTANCE.scanChunkRadius(ctx, new BlockOptionalMetaLookup(new ArrayList<>(blocks)), max, 10, rings)) {
            out.add(new int[]{q.getX(), q.getY(), q.getZ()});
        }
        return out;
    }
}
