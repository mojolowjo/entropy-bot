package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.goals.Goal;

/**
 * One trip asked of our nav (off-baritone step 1c): any goal, not only a cell.
 *
 * @param goal   where the trip ends
 * @param stand  the goal it is searched with first when that is another one (a station is priced to stand by its block, and
 *               the trip ends at the first cell in reach of what was asked); null: the goal itself
 * @param breaks the route may break blocks
 * @param places the route may place blocks
 * @param to     the cell asked for, for the lines; null: the goal has none (a level, the open sky)
 * @param near   within this many blocks of it (0: the cell)
 * @param name   the label, or null
 *
 * Pure (JUnit: FrontDoorTest). Loader notes: none.
 */
public record TripAsk(Goal goal, Goal stand, boolean breaks, boolean places, int[] to, int near, String name, double airWork) {
    public TripAsk(Goal goal, Goal stand, boolean breaks, boolean places, int[] to, int near, String name) { this(goal, stand, breaks, places, to, near, name, 0); }

    /** "deposit: route to 10 64 0 near 2", "dig down: route to level y 16". */
    String label() {
        return (name != null ? name + ": " : "") + "route to " + (to == null ? String.valueOf(goal) : to[0] + " " + to[1] + " " + to[2]) + (near > 0 ? " near " + near : "");
    }

    /** Its search has the hands the pricing's searches have ({@code nav.hands}): only then is one's route the other's. */
    boolean pricedWith(boolean hands) { return breaks == hands && places == hands; }

    /** The goal searched and priced first. */
    Goal first() { return stand == null ? goal : stand; }
}
