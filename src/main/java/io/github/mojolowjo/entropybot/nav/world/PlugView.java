package io.github.mojolowjo.entropybot.nav.world;

import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Water plugging (m0j 2026-11-29): the planner's view of the world as it would be with the water's holes plugged. A
 * flowing or falling water cell fed by 1 to {@code maxSources} sources that can be plugged ({@link Plugs}) reads as
 * air; every such cell and its sources are kept ({@link #dried}), so the route can say which holes it needs plugged.
 * Sources, still water and every other block read as they are.
 *
 * <p>Pure (JUnit: PlugsTest through a fake view). Loader notes: vanilla {@code FluidState.getAmount/isSource},
 * {@code FlowingFluid.FALLING} read through {@code BlockState.getFluidState}; {@code LiquidBlock}.
 */
public final class PlugView extends BlockView {
    private final BlockView inner;
    private final int maxSources, maxCells;
    private final Map<BetterBlockPos, Plugs.Result> asked = new HashMap<>();
    private final Map<BetterBlockPos, List<BetterBlockPos>> dried = new HashMap<>();

    public PlugView(BlockView inner, int maxSources, int maxCells) {
        super(inner.worldBorder, inner.minBuildHeight(), inner.height());
        this.inner = inner;
        this.maxSources = maxSources;
        this.maxCells = maxCells;
    }

    /** The water as levels, read from the view as it is. */
    public static int level(BlockState st) {
        FluidState f = st.getFluidState();
        if (f.isEmpty() || !BlockRules.isWater(st)) return Plugs.NONE;
        if (f.isSource()) return Plugs.SOURCE;
        if (f.getValue(net.minecraft.world.level.material.FlowingFluid.FALLING)) return Plugs.FALLING;
        return f.getAmount();
    }

    private final Plugs.Water water = new Plugs.Water() {
        @Override public int level(int x, int y, int z) { return PlugView.level(inner.get0(x, y, z)); }
        @Override public boolean support(int x, int y, int z) { return BlockRules.canPlaceAgainst(inner, x, y, z); }
    };

    @Override
    public BlockState get0(int x, int y, int z) {
        BlockState st = inner.get0(x, y, z);
        if (!(st.getBlock() instanceof LiquidBlock)) return st;                // a waterlogged block or a bubble column stays as it is
        int l = level(st);
        if (l == Plugs.NONE || l == Plugs.SOURCE) return st;
        BetterBlockPos c = new BetterBlockPos(x, y, z);
        Plugs.Result r = asked.computeIfAbsent(c, k -> Plugs.find(water, x, y, z, maxSources, maxCells));
        if (!r.ok()) return st;
        dried.put(c, r.sources());
        return Blocks.AIR.defaultBlockState();
    }

    /** The water cells the planner read as dry, each with the sources to plug for it. */
    public Map<BetterBlockPos, List<BetterBlockPos>> dried() { return dried; }

    @Override
    public boolean isLoaded(int x, int z) { return inner.isLoaded(x, z); }

    @Override
    public boolean worldContainsLoadedChunk(int x, int z) { return inner.worldContainsLoadedChunk(x, z); }
}
