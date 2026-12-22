package io.github.mojolowjo.entropybot.hands;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Several blocks placed (a shelter's shell, a seal, one block), or one block into the best of some cells ({@link PlaceCells}). The
 * named cells go bottom up, the nearest first; one with nothing beside it to place against waits until a neighbour stands. All
 * that can be known at the start is checked at the start: the guard, what is in the way, the bag. Pure (JUnit: OwnHandTest).
 * Loader notes: none here.
 */
final class PlaceWork extends HandPart {
    private record Job(BlockPos cell, String item) {}

    private final List<Job> left = new ArrayList<>();
    private final boolean replace;
    /** The other cells one block may go into when this one fails; null: the cells are named. */
    private final List<PlaceCells.Cell> others;
    private final StringBuilder failed = new StringBuilder();
    private PlacePart part;
    private BlockPos last;
    private int placed;

    /** The named cells, each with its item. */
    PlaceWork(HandWorld w, List<BlockPos> cells, List<String> items, boolean replace) {
        super(w);
        this.replace = replace;
        this.others = null;
        for (int i = 0; i < cells.size(); i++) left.add(new Job(cells.get(i), items.get(i)));
    }

    /** One {@code item} into the first of the cells that works. */
    PlaceWork(HandWorld w, List<PlaceCells.Cell> cells, String item) {
        super(w);
        this.replace = false;
        this.others = new ArrayList<>(cells);
        left.add(new Job(cells.get(0).at(), item));
    }

    /** What keeps it from starting, or null. */
    End check() {
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Job j : left) {
            String no = w.notABlock(j.item());
            if (no != null) return end(Kind.NO_ITEM, "stage plan: " + no, j.cell());
            if (w.loaded(j.cell()) && w.holds(j.cell(), j.item())) continue;
            need.merge(j.item(), 1, Integer::sum);
            if (others != null || !w.loaded(j.cell())) continue;
            if (!w.soft(j.cell())) {
                if (!replace) return end(Kind.IN_WAY, "stage cells: " + at(j.cell()) + ": holds " + w.name(j.cell()) + ", which does not give way (the job did not ask to replace it)", j.cell());
                String b = w.breakNo(j.cell());
                if (b != null) return end(Kind.NOT_ALLOWED, "stage cells: " + at(j.cell()) + ": break refused: " + b, j.cell());
            }
            String g = w.placeNo(j.cell());
            if (g != null) return end(Kind.NOT_ALLOWED, "stage cells: " + at(j.cell()) + ": refused: " + g, j.cell());
        }
        for (var e : need.entrySet()) {
            int have = w.count(e.getKey());
            if (have < e.getValue()) return end(Kind.NO_ITEM, "stage items: need " + e.getValue() + " " + e.getKey().replaceFirst("^minecraft:", "") + ", the bag has " + have, left.get(0).cell());
        }
        return null;
    }

    @Override End tick(long now) {
        if (part == null) {
            Job j = next();
            if (j == null) return left.isEmpty() ? end(Kind.DONE, "placed " + placed + (placed == 1 ? " block" : " blocks") + (last == null ? "" : ", the last at " + at(last)), last)
                    : end(Kind.NO_CELL, "nothing beside " + at(left.get(0).cell()) + " to place against (" + placed + " placed, " + left.size() + " left)", left.get(0).cell());
            boolean clear = others == null ? replace : others.get(0).clear();
            if (others != null) w.say("place " + j.item().replaceFirst("^minecraft:", "") + ": into " + at(j.cell()) + (clear ? ", breaking " + w.name(j.cell()) + " there first" : "")
                    + (others.get(0).tight() ? " (room on my side only: used from here and taken back from here)" : ""));
            part = new PlacePart(w, j.cell(), j.item(), clear);
        }
        End e = part.tick(now);
        doing = part.doing + (left.size() > 1 ? " (" + left.size() + " left)" : "");
        if (e == null) return null;
        PlacePart was = part;
        part = null;
        if (e.ok()) {
            left.removeIf(j -> j.cell().equals(was.cell));
            last = was.cell;
            placed++;
            return others != null ? end(Kind.DONE, e.why(), was.cell) : null;
        }
        if (others == null || e.kind() == Kind.NO_ITEM || e.kind() == Kind.CALLED_OFF) return e;
        others.remove(0);
        failed.append(failed.isEmpty() ? "" : "; ").append(e.why());
        w.say("place " + was.item.replaceFirst("^minecraft:", "") + ": " + e.why() + "; " + others.size() + " more cell(s) to try");
        if (others.isEmpty()) return end(e.kind(), failed.toString(), was.cell);
        left.clear();
        left.add(new Job(others.get(0).at(), was.item));
        return null;
    }

    /** The lowest, then nearest cell that has something to place against. */
    private Job next() {
        if (others != null) return left.get(0);
        BlockPos f = w.feet();
        return left.stream().filter(j -> !w.loaded(j.cell()) || w.holds(j.cell(), j.item()) || w.supported(j.cell()))
                .min(Comparator.<Job>comparingInt(j -> j.cell().getY()).thenComparingDouble(j -> j.cell().distSqr(f))).orElse(null);
    }

    @Override void letGo(String why) {
        super.letGo(why);
        if (part != null) part.letGo(why);
    }
}
