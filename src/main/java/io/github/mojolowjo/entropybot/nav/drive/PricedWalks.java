package io.github.mojolowjo.entropybot.nav.drive;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * todo 2, the disagreement counter: which cells the planner was last told a complete walk price for, and how often our nav's
 * trip to such a cell then ended "no route". The target is none. Kept whichever pricer is on ({@code nav.price}), so the two
 * can be compared. Pure (JUnit: PricedWalksTest). Loader notes: none. Game thread.
 */
public final class PricedWalks {
    /** structural: cells remembered, far above the walks one order prices */
    private static final int MAX = 1024;

    private record Priced(long tick, double seconds) {}

    private final Map<String, Priced> priced = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Priced> e) { return size() > MAX; }
    };
    private int noRoutes, onPriced;

    private static String key(int x, int y, int z) { return x + " " + y + " " + z; }

    /** The planner was answered for the walk to x y z: {@code seconds}, or NaN for "no path" (no longer a priced walk). */
    public void answered(int x, int y, int z, double seconds, long tick) {
        if (Double.isNaN(seconds)) priced.remove(key(x, y, z));
        else priced.put(key(x, y, z), new Priced(tick, seconds));
    }

    /** A trip to x y z ended "no route": the line to log when the walk was priced, else null. */
    String noRoute(int x, int y, int z, long tick) {
        noRoutes++;
        Priced p = priced.remove(key(x, y, z));
        if (p == null) return null;
        onPriced++;
        return "no route on a priced walk (" + onPriced + " so far): to " + key(x, y, z) + ", priced " + Math.round(p.seconds()) + " s, "
                + Math.max(0, tick - p.tick()) + " ticks ago";
    }

    /** "no route 3, on a priced walk 1". */
    public String status() { return "no route " + noRoutes + ", on a priced walk " + onPriced; }

    void clear() { priced.clear(); }
}
