package io.github.mojolowjo.entropybot.take;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Off-baritone step 4: the cells a job could not take, with the reason, for every step and for the planner: the same cell is
 * not tried again until a block near it changes or the bag gets another kind of tool. Any thread.
 *
 * <p>Pure (JUnit: TakePlanTest). Loader notes: none.
 */
public final class TakeFails {
    public static final TakeFails LIVE = new TakeFails();
    private static final int NEAR = 2;                                         // structural: a change this many blocks away may open a way

    private record Cell(String dim, int x, int y, int z) {}

    private final Map<Cell, String> cells = new ConcurrentHashMap<>();
    private volatile String tools = "";

    public void put(String dim, int[] c, String why) { cells.put(new Cell(dim, c[0], c[1], c[2]), why); }

    /** Why the cell is not tried now, or null. */
    public String why(String dim, int x, int y, int z) { return cells.isEmpty() ? null : cells.get(new Cell(dim, x, y, z)); }

    /** A block changed. */
    public void changed(String dim, int x, int y, int z) {
        if (cells.isEmpty()) return;
        cells.keySet().removeIf(c -> c.dim.equals(dim) && Math.abs(c.x - x) <= NEAR && Math.abs(c.y - y) <= NEAR && Math.abs(c.z - z) <= NEAR);
    }

    /** The kinds of tools in the bag now: another set forgets every cell. */
    public void tools(String now) {
        if (!now.equals(tools)) { tools = now; cells.clear(); }
    }

    public int size() { return cells.size(); }

    /** The owner asks for this cell itself: it is tried again. */
    public void forget(String dim, int[] c) { cells.remove(new Cell(dim, c[0], c[1], c[2])); }

    public void clear() { cells.clear(); }
}
