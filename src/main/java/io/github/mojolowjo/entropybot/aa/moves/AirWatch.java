package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;

/**
 * Off-baritone step 3 (10-air.md, Addendum 2): the air of every step that no route of ours covers - a stand, a dig or a click
 * under water, a job Baritone still drives. While the head is under water it keeps an answer to "how far is the nearest
 * air" ready, and says when the bot must go there. Going is a step like any other ({@link Step.ToAir}: a planned route),
 * and it is done at a full breath, not at the first bubble. A walk of ours carries its own budget and is never cut.
 *
 * <p>Pure (JUnit: AirWatchTest). Loader notes: none (commands/AirLive reads the player).
 */
public final class AirWatch {
    public enum Act { FINE, ASK, GO }

    /**
     * One look. {@code ours}: a walk of our nav drives; {@code air}: the breath (null: not counted); {@code tick}: the game tick.
     */
    public record See(boolean under, boolean ours, AirBudget air, int[] feet, long tick) {}

    /** Ticks to the nearest air from {@link #from}; NaN: asked, no answer yet (or not known); infinity: every way seen, none. */
    private double toAir = Double.NaN;
    private int[] from;
    private boolean asked;
    /** The bot went up with no air known since its head was last out: once is enough, going again would only stop the step. */
    private boolean blind;

    /** Where a step was cut last for air, and when the bot was up and full again. */
    private int[] cutAt;
    private long upAt = -1;

    public static int checkTicks() { return Math.max(1, Tuning.i("air.checkTicks")); }

    public Act look(See s) {
        if (!s.under() || s.air() == null) { clear(); blind = false; return Act.FINE; }
        if (s.ours()) return Act.FINE;
        double left = s.air().toNone(), reserve = left - s.air().now();
        boolean known = asked && !Double.isNaN(toAir) && !Double.isInfinite(toAir);
        // going comes first: a bot that keeps moving (sinking, a leg of Baritone's) always has a newer question open
        if (known ? left <= toAir + Math.max(reserve, 0) + checkTicks() : !blind && left < half(s.air())) return Act.GO;
        return !asked || apart(from, s.feet()) >= Tuning.i("air.askBlocks") ? Act.ASK : Act.FINE;
    }

    private static double half(AirBudget a) { return a.max() / a.loss() * Tuning.get("air.blindShare"); }

    /** A search for the nearest air was started from here; the last answer stands until this one lands. */
    public void asked(int[] feet) { asked = true; from = feet; }

    /** Its answer: ticks to the nearest air, NaN: not known, infinity: none. */
    public void answered(double ticks) { toAir = ticks; }

    public double toAir() { return toAir; }

    private void clear() { asked = false; from = null; toAir = Double.NaN; }

    /**
     * The bot goes for air from here. True: it was up from this very place a moment ago, so the step itself takes the bot under
     * without the breath for it: that step fails, and the plan must find another way.
     */
    public boolean goes(int[] feet, long tick) {
        boolean loop = cutAt != null && upAt >= 0 && tick - upAt <= Tuning.get("air.loopS") * TPS && apart(cutAt, feet) <= Tuning.i("air.loopBlocks");
        blind = Double.isNaN(toAir) || Double.isInfinite(toAir);
        cutAt = feet;
        upAt = -1;
        clear();
        return loop;
    }

    /** Up, with a full breath. */
    public void up(long tick) { upAt = tick; }

    private static final int TPS = 20;                                         // game fact: 20 ticks a second

    private static int apart(int[] a, int[] b) {
        return a == null || b == null ? Integer.MAX_VALUE : Math.max(Math.max(Math.abs(a[0] - b[0]), Math.abs(a[1] - b[1])), Math.abs(a[2] - b[2]));
    }
}
