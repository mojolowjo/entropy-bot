package io.github.mojolowjo.entropybot.nav.search.goals;

/**
 * Off-baritone step 3 (m0j 2026-12-21: nothing moves the bot that is not planned and pathed): the feet anywhere the head is in
 * air. No pull towards any side, so the search finds the nearest one by its own move prices. It is searched without the
 * air budget: with too little left the nearest air is still the best there is.
 *
 * <p>Pure (JUnit: AirRouteTest). Loader notes: none ({@link Cells} is the adapter's).
 */
public final class GoalAir implements Goal {
    /** The world read for this goal. */
    public interface Cells {
        /** A head in this cell is under water, as the game takes air for it. */
        boolean under(int x, int y, int z);
    }

    private final Cells cells;

    public GoalAir(Cells cells) { this.cells = cells; }

    @Override public boolean isInGoal(int x, int y, int z) { return !cells.under(x, y + 1, z); }

    @Override public double heuristic(int x, int y, int z) { return 0; }

    @Override public String toString() { return "the nearest air"; }

    @Override public boolean equals(Object o) { return o instanceof GoalAir a && a.cells == cells; }

    @Override public int hashCode() { return System.identityHashCode(cells); }
}
