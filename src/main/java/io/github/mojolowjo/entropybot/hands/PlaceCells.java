/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Entropy Bot 2026-11-27: the fork's GoalReachBlock (fork-only class, written from the 1.11.3-entropy jar)
 * Entropy Bot 2026-12-22 (off-baritone step 5): the fork's LegRules cell picking (fork-only class, written from the
 * 1.11.3-entropy jar), as one picker for stations and plain blocks, with a cell to clear for stations too.
 */

package io.github.mojolowjo.entropybot.hands;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Which cell a table, a furnace, a chest or a plain block goes into when no cell was named (rules set 6). First the free cells
 * with room, nearest first: empty with an empty cell above, solid ground under it, dry, allowed, nobody in it, never the bot's
 * own column, and two dry sides to stand on (the bot's own spot counts), so the block is not walled in. When there is none, a
 * block to clear, the quickest to break first. When that fails too, the end counts the cells by what is wrong with them.
 *
 * <p>A table or a furnace the bot uses from where it stands and takes back through the same side needs only that one side
 * ({@link Ask#oneSide}); in a one-wide shaft that is the wall at foot or head height (four of the start photo's failures: feet
 * 27 49 34, 27 58 34, -18 22 -59). Pure (JUnit: PlaceCellsTest). Loader notes: BlockPos and Direction only.
 */
public final class PlaceCells {
    private PlaceCells() {}

    /** No surface known in a column (not loaded, or nothing solid). */
    public static final int NO_SURFACE = Integer.MIN_VALUE;

    /** What the picker reads of the world. */
    public interface World {
        /** Nothing solid in it and no fluid: air, grass, a thin layer of snow. */
        boolean empty(BlockPos p);
        /** Its top carries a block. */
        boolean solidTop(BlockPos p);
        boolean wet(BlockPos p);
        /** Sand, gravel: comes down when the block under it goes. */
        boolean falls(BlockPos p);
        /** Ticks to break it with the best tool in the bag; infinite: not breakable, or not to be broken (a block with contents). */
        double breakTicks(BlockPos p);
        /** The bot or a creature stands in it. */
        boolean obstructed(BlockPos p);
        /** The cell over the highest solid block that is no leaf, or {@link #NO_SURFACE}. */
        int surfaceY(int x, int z);
    }

    /**
     * What is asked.
     *
     * @param feet    where the bot stands
     * @param center  what the cells are near
     * @param radius  how far from it
     * @param surface only on the open ground, first
     * @param oneSide a single side to stand on will do when that is where the bot is
     */
    public record Ask(BlockPos feet, BlockPos center, int radius, boolean surface, boolean oneSide) {}

    /**
     * A cell to place into.
     *
     * @param clear a block there is broken first
     * @param tight only the bot's own side is open
     */
    public record Cell(BlockPos at, boolean clear, boolean tight) {}

    /** The cells, best first; none: {@code why} counts them by reason. */
    public record Pick(List<Cell> cells, String why) {}

    private static final Comparator<BlockPos> X_Y_Z = Comparator.<BlockPos>comparingInt(BlockPos::getX).thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getZ);

    /** {@code place} and {@code dig}: why a block may not go into the cell, or not be broken there; null: it may. */
    public static Pick pick(Ask a, World w, Function<BlockPos, String> place, Function<BlockPos, String> dig) {
        Count n = new Count();
        List<Cell> out = new ArrayList<>();
        if (a.surface()) {
            free(surfaceCells(a, w, n), a.center(), a, w, place, n, out);
            if (!out.isEmpty()) return new Pick(out, null);
        }
        List<BlockPos> near = around(a.feet(), a.radius());
        n.free = n.refused = n.blocked = n.noRoom = 0;                         // the end tells of the cells round the feet
        free(near, a.surface() ? a.feet() : a.center(), a, w, place, n, out);
        if (out.isEmpty()) clear(near, a, w, place, dig, n, out);
        return new Pick(out, out.isEmpty() ? n.text(a) : null);
    }

    private static List<BlockPos> surfaceCells(Ask a, World w, Count n) {
        List<BlockPos> l = new ArrayList<>();
        int r = a.radius();
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            if (dx * dx + dz * dz > r * r) continue;
            int x = a.center().getX() + dx, z = a.center().getZ() + dz, y = w.surfaceY(x, z);
            if (y == NO_SURFACE) n.unknown++;
            else l.add(new BlockPos(x, y, z));
        }
        return l;
    }

    /** The cells within {@code r} of {@code c}, from one under it to one over it. */
    private static List<BlockPos> around(BlockPos c, int r) {
        List<BlockPos> l = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
            if (dx * dx + dz * dz > r * r) continue;
            for (int dy = -1; dy <= 1; dy++) l.add(c.offset(dx, dy, dz));
        }
        return l;
    }

    private static void free(List<BlockPos> cells, BlockPos center, Ask a, World w, Function<BlockPos, String> place, Count n, List<Cell> out) {
        List<Cell> tight = new ArrayList<>();
        List<BlockPos> l = new ArrayList<>(cells);
        l.sort(Comparator.<BlockPos>comparingDouble(p -> p.distSqr(center)).thenComparing(X_Y_Z));
        for (BlockPos p : l) {
            if (ownColumn(a.feet(), p) || !w.empty(p) || !w.empty(p.above()) || !w.solidTop(p.below())) continue;
            String no = place.apply(p);
            if (no != null) { n.refused(no); continue; }
            if (w.obstructed(p)) { n.blocked++; continue; }
            n.free++;
            if (sides(a.feet(), p, null, w) >= 2) out.add(new Cell(p, false, false));
            else if (a.oneSide() && mySide(a.feet(), p)) tight.add(new Cell(p, false, true));
            else n.noRoom++;
        }
        out.addAll(tight);
    }

    private static void clear(List<BlockPos> cells, Ask a, World w, Function<BlockPos, String> place, Function<BlockPos, String> dig, Count n, List<Cell> out) {
        record Cost(Cell cell, double ticks) {}
        List<Cost> l = new ArrayList<>();
        for (BlockPos p : cells) {
            if (ownColumn(a.feet(), p) || w.empty(p) || w.wet(p)) continue;
            double t = w.breakTicks(p);
            if (Double.isInfinite(t) || !w.solidTop(p.below())) { n.noClear++; continue; }
            if (w.falls(p.above())) { n.sand++; continue; }
            if (wetAround(p, w)) { n.water++; continue; }
            boolean mine = mySide(a.feet(), p);
            int s = sides(a.feet(), p, p, w);
            if (s == 0 && !(a.oneSide() && mine)) continue;                    // out of the bot's reach from beside it
            if (s < 2 && !(a.oneSide() && mine)) { n.niche++; continue; }
            if (!a.oneSide() && !w.empty(p.above())) { n.lid++; continue; }    // a chest under a full block does not open
            String no = dig.apply(p);
            if (no == null) no = place.apply(p);
            if (no != null) { n.refused(no); continue; }
            l.add(new Cost(new Cell(p, true, s < 2), t));
        }
        l.sort(Comparator.comparingDouble(Cost::ticks).thenComparingDouble(c -> c.cell().at().distSqr(a.feet())).thenComparing(c -> c.cell().at(), X_Y_Z));
        for (Cost c : l) out.add(c.cell());
    }

    /** The bot's feet, its head, and what it stands on. */
    private static boolean ownColumn(BlockPos feet, BlockPos p) {
        int dy = p.getY() - feet.getY();
        return p.getX() == feet.getX() && p.getZ() == feet.getZ() && dy >= -1 && dy <= 1;
    }

    /** Next to the bot's feet or its head. */
    private static boolean mySide(BlockPos feet, BlockPos p) {
        int dy = p.getY() - feet.getY();
        return Math.abs(p.getX() - feet.getX()) + Math.abs(p.getZ() - feet.getZ()) == 1 && (dy == 0 || dy == 1);
    }

    /** The dry sides one can stand on beside {@code p}; {@code gone}: a cell counted as cleared. */
    private static int sides(BlockPos feet, BlockPos p, BlockPos gone, World w) {
        int n = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos s = p.relative(d);
            boolean stand = s.equals(feet) || w.empty(s) && w.empty(s.above()) && w.solidTop(s.below()) && !s.below().equals(gone);
            if (stand && !w.wet(s) && !w.wet(s.above())) n++;
        }
        return n;
    }

    private static boolean wetAround(BlockPos p, World w) {
        if (w.wet(p.above()) || w.wet(p.below())) return true;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) if (w.wet(p.offset(dx, 0, dz))) return true;
        return false;
    }

    /** What was wrong with the cells. */
    private static final class Count {
        int free, noRoom, blocked, refused, unknown, noClear, sand, water, niche, lid;
        String firstNo;

        void refused(String why) {
            refused++;
            if (firstNo == null) firstNo = why;
        }

        String text(Ask a) {
            StringBuilder b = new StringBuilder("no cell with room within ").append(a.radius()).append(" blocks of ").append(a.feet().toShortString().replace(",", ""))
                    .append(" (").append(free).append(" free, ").append(noRoom).append(" of them walled in");
            add(b, blocked, "with someone in it");
            add(b, refused, "refused: " + firstNo);
            add(b, unknown, "columns not loaded");
            b.append("; none to clear: ").append(noClear).append(" not breakable or on no ground");
            add(b, sand, "under sand or gravel");
            add(b, water, "beside water");
            add(b, niche, "in a niche");
            add(b, lid, "under a block");
            return b.append(")").toString();
        }

        private static void add(StringBuilder b, int n, String what) { if (n > 0) b.append(", ").append(n).append(' ').append(what); }
    }
}
