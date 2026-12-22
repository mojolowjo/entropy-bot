package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.aa.brain.GameTimes;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Off Baritone, step 0 (plan off-baritone.md, m0j 2026-12-22: "a good way to see how the problems differ between this point
 * and then when everything's in"): the game ticks each kind of step ran with our own nav driving, with Baritone driving
 * (its search, its path or one of its processes in control), and with neither (our clicks in a craft, a stand, an order on hold). Baritone's seconds are
 * the plan's score: they must reach 0. Counted only, nothing reads it to decide. Client thread only.
 * Pure (JUnit: DriveCountTest). Loader notes: none (StepRun reads who drives).
 */
public final class DriveCount {
    /** Who drives: our nav, Baritone, our own clicks at a station or in a screen (no walk), nobody (a stand), or no step at all while an order waits (held, parked, between runs). */
    public enum By { NAV, BARITONE, HANDS, NONE, HOLD }

    /** The kind ticks are counted under when no step runs but something drives (an owner's verb, a job). */
    public static final String NO_STEP = "no-step";

    private final Map<String, long[]> ticks = new TreeMap<>();

    /** The kind of a step: its record's name ("ToBand", "Cave"); null: no step. */
    public static String kind(Step s) { return s == null ? NO_STEP : s.getClass().getSimpleName(); }

    /** The steps our own code works with clicks alone: with nobody driving they are the hands' seconds, not idle ones. */
    static boolean hands(Step s) {
        return s instanceof Step.Craft || s instanceof Step.Smelt || s instanceof Step.Cook || s instanceof Step.Fetch
                || s instanceof Step.PlaceNear || s instanceof Step.TakeNear || s instanceof Step.TakeStation;
    }

    /**
     * One game tick of {@code s} (null: no step runs); NONE in a hands' step is HANDS; no step and nobody driving is HOLD
     * while an order is open ({@code order}) and not counted without one - so the numbers add up to the orders' time.
     */
    public void tick(Step s, By by, boolean order) {
        if (s == null && by == By.NONE && !order) return;
        By b = by != By.NONE ? by : s == null ? By.HOLD : hands(s) ? By.HANDS : by;
        ticks.computeIfAbsent(kind(s), k -> new long[By.values().length])[b.ordinal()]++;
    }

    public void clear() { ticks.clear(); }

    /** The whole seconds {@code by} drove in all kinds together. */
    public long seconds(By by) {
        long n = 0;
        for (long[] t : ticks.values()) n += t[by.ordinal()];
        return Math.round(n / (double) GameTimes.TPS);
    }

    /**
     * "driver seconds: nav 12, baritone 300, hands 9, none 40, hold 0 | ToBand nav 0 baritone 120 | ...", most Baritone first; a kind
     * neither drove is left out. The exact form is read by /mnt/project-files/tools/problem-count/count.py
     * (plans/off-baritone-baseline.md): change both together.
     */
    public String words() {
        List<Map.Entry<String, long[]>> all = new ArrayList<>(ticks.entrySet());
        all.sort((a, b) -> Long.compare(b.getValue()[By.BARITONE.ordinal()], a.getValue()[By.BARITONE.ordinal()]));
        StringBuilder out = new StringBuilder("driver seconds: nav " + seconds(By.NAV) + ", baritone " + seconds(By.BARITONE) + ", hands " + seconds(By.HANDS) + ", none " + seconds(By.NONE) + ", hold " + seconds(By.HOLD));
        for (var e : all) {
            long[] t = e.getValue();
            if (t[By.NAV.ordinal()] + t[By.BARITONE.ordinal()] == 0) continue;
            out.append(" | ").append(e.getKey()).append(" nav ").append(Math.round(t[By.NAV.ordinal()] / (double) GameTimes.TPS))
                    .append(" baritone ").append(Math.round(t[By.BARITONE.ordinal()] / (double) GameTimes.TPS));
        }
        return out.toString();
    }
}
