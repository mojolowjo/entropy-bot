package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.HasGoalPos;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * todo 2, the disagreement counter: which goals the planner was last told a complete walk price for, and how often our nav's
 * trip to such a cell then ended "no route". The target is none. Kept whichever pricer is on ({@code nav.price}), so the two
 * can be compared. Pure (JUnit: PricedWalksTest). Loader notes: none. Game thread.
 */
public final class PricedWalks {
    /** structural: cells remembered, far above the walks one order prices */
    private static final int MAX = 1024;

    private record Priced(long tick, double seconds) {}

    private final Map<Goal, Priced> priced = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Goal, Priced> e) { return size() > MAX; }
    };
    private int noRoutes, onPriced;

    /** The planner was answered for the walk to {@code goal}: {@code seconds}, or NaN for "no path" (no longer a priced walk). */
    public void answered(Goal goal, double seconds, long tick) {
        if (Double.isNaN(seconds)) priced.remove(goal);
        else priced.put(goal, new Priced(tick, seconds));
    }

    /** A trip to {@code goal} ended "no route": the line to log when the walk was priced, else null. */
    String noRoute(Goal goal, long tick) {
        noRoutes++;
        Priced p = priced.remove(goal);
        if (p == null) return null;
        onPriced++;
        return "no route on a priced walk (" + onPriced + " so far): to " + words(goal) + ", priced " + Math.round(p.seconds()) + " s, "
                + Math.max(0, tick - p.tick()) + " ticks ago";
    }

    private static String words(Goal g) {
        return g instanceof HasGoalPos c ? c.getGoalPos().getX() + " " + c.getGoalPos().getY() + " " + c.getGoalPos().getZ() : String.valueOf(g);
    }

    /** "no route 3, on a priced walk 1". */
    public String status() { return "no route " + noRoutes + ", on a priced walk " + onPriced; }

    void clear() { priced.clear(); }
}
