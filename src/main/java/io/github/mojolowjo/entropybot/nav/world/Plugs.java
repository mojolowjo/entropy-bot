package io.github.mojolowjo.entropybot.nav.world;

import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Water plugging (m0j 2026-11-29: "sometimes water is only coming from a singular block hole. you can fill that block
 * hole with a block which stops the water, allowing you to pass without the water moving you"): the source blocks a
 * flowing or falling water cell is fed by. It walks the water upstream (a falling cell is fed from above; a flowing
 * cell from above or from a side cell with as much water or more, so a second way round counts too) until the sources, at most {@code maxCells} cells. The cell
 * can be plugged when 1 to {@code maxSources} sources feed it and each has a block next to it to place against.
 * Every "no" has its reason ({@link Result#why}).
 *
 * <p>Pure (JUnit: PlugsTest). Loader notes: none; the levels come from the view's FluidState (PlugView).
 */
public final class Plugs {
    private Plugs() {}

    /** Not water; a flowing cell's amount is 1..7 (7 next to its source). */
    public static final int NONE = 0, SOURCE = 8, FALLING = 9;                // structural: FluidState.getAmount, plus falling

    /** The water as levels, and the cells a block can be placed against. */
    public interface Water {
        /** {@link #NONE}, 1..7 flowing, {@link #SOURCE}, or {@link #FALLING}. */
        int level(int x, int y, int z);

        /** A block a placed block can be put against (BlockRules.canPlaceAgainst). */
        boolean support(int x, int y, int z);
    }

    /** The sources to plug, or null with the reason. */
    public record Result(List<BetterBlockPos> sources, String why) {
        public boolean ok() { return sources != null; }
    }

    private static final int[][] SIDES = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};   // structural: the four sides
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};   // structural: the six faces

    /** The sources feeding the flowing or falling water at (x, y, z). */
    public static Result find(Water w, int x, int y, int z, int maxSources, int maxCells) {
        int l0 = w.level(x, y, z);
        if (l0 == NONE) return new Result(null, "not water");
        if (l0 == SOURCE) return new Result(null, "a source itself");
        List<BetterBlockPos> sources = new ArrayList<>();
        Set<BetterBlockPos> seen = new HashSet<>();
        ArrayDeque<BetterBlockPos> todo = new ArrayDeque<>();
        BetterBlockPos start = new BetterBlockPos(x, y, z);
        todo.add(start);
        seen.add(start);
        while (!todo.isEmpty()) {
            if (seen.size() > maxCells) return new Result(null, "more than " + maxCells + " water cells upstream (a river)");
            BetterBlockPos c = todo.poll();
            int l = w.level(c.x, c.y, c.z);
            if (l == SOURCE) {
                sources.add(c);
                if (sources.size() > maxSources) return new Result(null, "fed by more than " + maxSources + " sources (a river)");
                continue;
            }
            // from above: a falling cell always, a flowing one when water sits on it
            BetterBlockPos up = new BetterBlockPos(c.x, c.y + 1, c.z);
            if (w.level(up.x, up.y, up.z) != NONE && seen.add(up)) todo.add(up);
            if (l == FALLING) {
                if (w.level(up.x, up.y, up.z) == NONE) return new Result(null, "falling water with nothing above it at " + c);
                continue;                                                      // a falling column is fed only from above
            }
            for (int[] d : SIDES) {
                BetterBlockPos n = new BetterBlockPos(c.x + d[0], c.y, c.z + d[2]);
                int ln = w.level(n.x, n.y, n.z);
                boolean feeds = ln == SOURCE || ln == FALLING || (ln != NONE && ln >= l);   // level too: water beside it fed another way keeps it wet
                if (feeds && seen.add(n)) todo.add(n);
            }
        }
        if (sources.isEmpty()) return new Result(null, "no source found upstream");
        for (BetterBlockPos s : sources) {
            boolean face = false;
            for (int[] d : FACES) face |= w.support(s.x + d[0], s.y + d[1], s.z + d[2]);
            if (!face) return new Result(null, "the source at " + s + " has no block next to it to place against");
        }
        return new Result(List.copyOf(sources), null);
    }
}
