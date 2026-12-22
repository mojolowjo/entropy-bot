package io.github.mojolowjo.entropybot.nav.search;

import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.WaterFluid;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Off-baritone step 3: where a head breathes and what a route asks of one breath. The search ({@link AStarPathFinder})
 * counts with these, a kept path is checked with them before it is walked again, and the pilot fills up with them before a
 * dive. A stretch is the part of a route from one breath to the next; the bot may wait in any cell with its head in air until it is full,
 * so only a stretch longer than one full breath, or a first one longer than the air left, is no route.
 *
 * <p>Pure (JUnit: AirRouteTest). Loader notes: FluidTags.WATER and the bubble column block, as the game's own breathing check.
 */
public final class Breath {
    private Breath() {}

    /** The cells a flood for the nearest air looks at before it gives up (then: not known, no way out counted). */
    static final int FLOOD_CELLS = 40_000;                                     // structural: about a full breath's swim each way in open water

    /** The head of a body with its feet in x y z is under water; a bubble column is air to the game. */
    public static boolean under(BlockView v, int x, int y, int z) {
        return water(v.get0(x, y + 1, z));
    }

    /** The game takes air from a head in this block. */
    public static boolean water(BlockState s) {
        FluidState in = s.getFluidState();
        return !in.isEmpty() && (in.getType() instanceof WaterFluid || in.is(FluidTags.WATER)) && !s.is(Blocks.BUBBLE_COLUMN);
    }

    /** Swim ticks from the feet cell to the nearest cell with the head in air, through cells the body passes; infinity: none within {@code limit}. */
    public static double toAir(SearchContext c, int x, int y, int z, double limit) {
        if (!under(c.bsi, x, y, z)) return 0;
        LongOpenHashSet seen = new LongOpenHashSet();
        ArrayDeque<int[]> q = new ArrayDeque<>();
        q.add(new int[]{x, y, z, 0});
        seen.add(BetterBlockPos.longHash(x, y, z));
        while (!q.isEmpty() && seen.size() < FLOOD_CELLS) {
            int[] p = q.poll();
            double t = (p[3] + 1) * c.waterWalkSpeed;
            if (t > limit) return Double.POSITIVE_INFINITY;
            for (int[] d : SIDES) {
                int nx = p[0] + d[0], ny = p[1] + d[1], nz = p[2] + d[2];
                if (!seen.add(BetterBlockPos.longHash(nx, ny, nz)) || !c.isLoaded(nx, nz)) continue;
                if (!c.rules.canWalkThrough(c.bsi, nx, ny, nz) || !c.rules.canWalkThrough(c.bsi, nx, ny + 1, nz)) continue;
                if (!under(c.bsi, nx, ny, nz)) return t;
                q.add(new int[]{nx, ny, nz, p[3] + 1});
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    private static final int[][] SIDES = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};   // structural: up first

    /**
     * The breath a route starts with at x y z. A body already under water may always go to the nearest air, whatever is left:
     * a route that starts with a breath of air is better than no route, and nothing else can be done for it.
     */
    public static double atStart(SearchContext c, int x, int y, int z) {
        double have = c.air.now();
        if (!under(c.bsi, x, y, z)) return have;
        double out = toAir(c, x, y, z, c.air.full());
        return Double.isInfinite(out) ? have : Math.max(have, out * SLACK);
    }

    /** A real route up is a little dearer than the flood's straight cells. */
    private static final double SLACK = 1.5;                                   // structural: a diagonal's length over a cell's

    /** The breath a move of this price takes under water: never less than swimming one cell. */
    static double ticks(SearchContext c, double cost) { return Math.max(cost, c.waterWalkSpeed); }

    /**
     * Ticks under water from the move at {@code from} until the head is next in air, the move out of the water in it; a path
     * that ends under water adds {@code work} ticks there and the way back to air. 0: the next cell has air.
     */
    public static double stretch(SearchContext c, Path p, int from, double work) {
        List<Step> steps = p.steps();
        double t = 0;
        for (int i = from; i < steps.size(); i++) {
            Step s = steps.get(i);
            boolean src = under(c.bsi, s.src().x, s.src().y, s.src().z), dest = under(c.bsi, s.dest().x, s.dest().y, s.dest().z);
            if (!src && !dest) return t;
            t += ticks(c, s.cost());
            if (!dest) return t;
        }
        BetterBlockPos end = p.getDest();
        return under(c.bsi, end.x, end.y, end.z) ? t + work + Math.min(t, toAir(c, end.x, end.y, end.z, c.air.full())) : t;
    }

    /** Null when the path fits the breath of now and a full one at every later stretch; else the stretch that does not, in words. */
    public static String unfit(SearchContext c, Path p, double work) {
        if (c.air == null) return null;
        BetterBlockPos s0 = p.getSrc();
        boolean first = under(c.bsi, s0.x, s0.y, s0.z);
        for (int i = 0; i < p.steps().size(); i++) {
            Step s = p.steps().get(i);
            boolean start = i == 0 && first;
            if (!start && (under(c.bsi, s.src().x, s.src().y, s.src().z) || !under(c.bsi, s.dest().x, s.dest().y, s.dest().z))) continue;
            double need = stretch(c, p, i, work), have = start ? atStart(c, s0.x, s0.y, s0.z) : c.air.full();
            if (need > have) return "a stretch of " + AirBudget.s(need) + " under water from " + s.src() + ", budget " + AirBudget.s(have);
        }
        return null;
    }

    /**
     * A path that stops short of its goal ends at its last cell with the head in air, so a half-found way never leaves the
     * bot under water with nothing known ahead; null: it has no such cell past its start.
     */
    static Path backToAir(SearchContext c, Path p) {
        for (int i = p.length() - 1; i > 0; i--) {
            BetterBlockPos q = p.positions().get(i);
            if (!under(c.bsi, q.x, q.y, q.z)) return i == p.length() - 1 ? p : p.cutoff(i);
        }
        return null;
    }
}
