package io.github.mojolowjo.entropybot.take;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Off-baritone step 4: the cells one job breaks. The planner names the first one; the job adds only blocks of the same set
 * that touch it, and never looks for others somewhere else. A cell that cannot be taken is dropped with its reason and the
 * rest goes on.
 *
 * <p>Written from the rules of our own Baritone fork (ChopTree, VeinRules; LGPL-3, as is the mod), listed in the project's
 * off-baritone rules. Pure (JUnit: TakePlanTest). Loader notes: none ({@link World} is the adapter's).
 */
public final class TakePlan {
    /**
     * TREE: every log that touches, corners included; VEIN: the same ore by a face or an edge, never by a corner alone; PATCH:
     * stone, sand, plants: the nearest of the set around the named cell, as many as are needed; ONE, CELLS and TOP_DOWN:
     * the given cells, nothing added; TOP_DOWN takes the highest first.
     */
    public enum Mode {
        TREE(1, 3), VEIN(1, 2), PATCH(2, 6), ONE(0, 0), CELLS(0, 0), TOP_DOWN(0, 0);           // structural: how far a neighbour may be: a side, all three together

        final int side, sum;

        Mode(int side, int sum) { this.side = side; this.sum = sum; }
    }

    /** How a job ended; every end but DONE has a reason. */
    public enum End { DONE, SHORT_NONE_LEFT, NO_WAY, NOT_KNOWN, NOT_ALLOWED, NO_TOOL, BAG_FULL, NO_PROGRESS, STOPPED, WORLD_GONE, ERROR }

    /** The live answers about one cell. */
    @FunctionalInterface
    public interface World {
        /** A block of the set stands there and may be taken (seen, allowed, not given up before); null: not loaded. */
        Boolean wanted(int x, int y, int z);
    }

    /** A cell given up, and why. */
    public record Dropped(int[] cell, End kind, String why) {}

    private final Mode mode;
    private final World world;
    private final int[] first;
    private final int max;
    private final Map<Long, int[]> left = new LinkedHashMap<>();
    private final Map<Long, Dropped> dropped = new LinkedHashMap<>();
    private final Map<Long, int[]> known = new HashMap<>();
    private int taken;

    /** {@code max}: the most cells waiting at once (a tree's or a vein's bound, a patch's need). */
    public TakePlan(Mode mode, Collection<int[]> cells, World world, int max) {
        this.mode = mode;
        this.world = world;
        this.max = Math.max(max, cells.size());
        this.first = cells.isEmpty() ? null : cells.iterator().next().clone();   // none: a job that only picks up
        for (int[] c : cells) if (!Boolean.FALSE.equals(world.wanted(c[0], c[1], c[2]))) add(c);
        grow();
    }

    private void add(int[] c) {
        long k = key(c);
        if (known.putIfAbsent(k, c.clone()) == null) left.put(k, c.clone());
    }

    /** Adds what touches the known cells, nearest to the named one first, up to the bound. */
    private void grow() {
        if (first == null || mode.side == 0 || left.size() >= max) return;
        PriorityQueue<int[]> near = new PriorityQueue<>(Comparator.comparingDouble(c -> dist2(c, first)));
        Set<Long> asked = new HashSet<>();
        for (int[] c : new ArrayList<>(known.values())) touching(c, near, asked);
        while (!near.isEmpty() && left.size() < max) {
            int[] c = near.poll();
            add(c);
            touching(c, near, asked);
        }
    }

    private void touching(int[] c, PriorityQueue<int[]> near, Set<Long> asked) {
        int s = mode.side;
        for (int dx = -s; dx <= s; dx++) for (int dy = -s; dy <= s; dy++) for (int dz = -s; dz <= s; dz++) {
            if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > mode.sum) continue;
            int[] n = {c[0] + dx, c[1] + dy, c[2] + dz};
            long k = key(n);
            if (!known.containsKey(k) && asked.add(k) && Boolean.TRUE.equals(world.wanted(n[0], n[1], n[2]))) near.add(n);
        }
    }

    /** Reads the world again: cells that no longer hold a block of the set are off the list (taken here, by the walk or by someone else). Returns how many went. */
    public int refresh() {
        int gone = 0;
        for (var it = left.values().iterator(); it.hasNext(); ) {
            int[] c = it.next();
            if (Boolean.FALSE.equals(world.wanted(c[0], c[1], c[2]))) { it.remove(); gone++; }
        }
        taken += gone;
        if (gone > 0) grow();
        return gone;
    }

    /** Gives a cell up. */
    public void drop(int[] cell, End kind, String why) {
        int[] c = left.remove(key(cell));
        if (c != null) dropped.put(key(cell), new Dropped(c, kind, why));
    }

    /** The cells still to take, nearest to {@code from} first (TOP_DOWN: the highest before that). */
    public List<int[]> left(int[] from) {
        List<int[]> out = new ArrayList<>(left.values());
        Comparator<int[]> near = Comparator.comparingDouble(c -> dist2(c, from));
        out.sort(mode == Mode.TOP_DOWN ? Comparator.<int[]>comparingInt(c -> -c[1]).thenComparing(near) : near);
        return out;
    }

    public boolean has(int[] c) { return left.containsKey(key(c)); }
    public int leftCount() { return left.size(); }
    public int taken() { return taken; }
    public Mode mode() { return mode; }
    public List<Dropped> dropped() { return List.copyOf(dropped.values()); }

    /** How it ends with no cell left: all taken, or the reason of what was given up. */
    public End none() {
        if (dropped.isEmpty()) return mode == Mode.PATCH || taken == 0 ? End.SHORT_NONE_LEFT : End.DONE;
        End k = null;
        for (Dropped d : dropped.values()) k = k == null || k == d.kind() ? d.kind() : End.NO_WAY;
        return k;
    }

    /** "3 left behind: 1 64 2 no way (...); ..." or "" (at most four named). */
    public String droppedText() {
        if (dropped.isEmpty()) return "";
        List<String> s = new ArrayList<>();
        for (Dropped d : dropped.values()) {
            if (s.size() == 4) { s.add("..."); break; }                        // structural: a log line names at most 4
            s.add(d.cell()[0] + " " + d.cell()[1] + " " + d.cell()[2] + " " + words(d.kind()) + " (" + d.why() + ")");
        }
        return dropped.size() + " given up: " + String.join("; ", s);
    }

    public static String words(End e) { return e.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '); }

    static double dist2(int[] a, int[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return x * x + y * y + z * z;
    }

    /** The cell as one number. */
    public static long key(int[] c) {
        return ((long) (c[0] & 0x3FFFFFF) << 38) | ((long) (c[2] & 0x3FFFFFF) << 12) | (c[1] & 0xFFF);   // structural: BlockPos.asLong's packing
    }
}
