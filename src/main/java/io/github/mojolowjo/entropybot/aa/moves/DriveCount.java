package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.aa.brain.GameTimes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Off Baritone, step 0 (plan off-baritone.md, m0j 2026-12-22: "a good way to see how the problems differ between this point
 * and then when everything's in"): the game ticks each kind of step ran with our own nav driving, with Baritone driving
 * (its search, its path or one of its processes in control), and with neither (a craft, a stand). Baritone's seconds are
 * the plan's score: they must reach 0. Counted only, nothing reads it to decide. Client thread only.
 * Pure (JUnit: DriveCountTest). Loader notes: none (StepRun reads who drives).
 */
public final class DriveCount {
    public enum By { OURS, BARITONE, NEITHER }

    /** The kind ticks are counted under when no step runs but something drives (an owner's verb, a job). */
    public static final String NO_STEP = "no step";

    private final Map<String, long[]> ticks = new TreeMap<>();

    /** The kind of a step: its record's name ("ToBand", "Cave"); null: no step. */
    public static String kind(Step s) { return s == null ? NO_STEP : s.getClass().getSimpleName(); }

    /** One game tick of {@code s} (null: no step runs - counted only while something drives). */
    public void tick(Step s, By by) {
        if (s == null && by == By.NEITHER) return;
        ticks.computeIfAbsent(kind(s), k -> new long[By.values().length])[by.ordinal()]++;
    }

    public void clear() { ticks.clear(); }

    /** The seconds {@code by} drove in all kinds together. */
    public double seconds(By by) {
        long n = 0;
        for (long[] t : ticks.values()) n += t[by.ordinal()];
        return n / (double) GameTimes.TPS;
    }

    /** "ours 12 s, Baritone 300 s, neither 40 s | ToBand 0/120/3, Walk 12/0/0": per kind ours/Baritone/neither, most Baritone first. */
    public String words() {
        List<Map.Entry<String, long[]>> all = new ArrayList<>(ticks.entrySet());
        all.sort((a, b) -> Long.compare(b.getValue()[By.BARITONE.ordinal()], a.getValue()[By.BARITONE.ordinal()]));
        List<String> parts = new ArrayList<>();
        for (var e : all) parts.add(e.getKey() + " " + String.join("/", Arrays.stream(e.getValue()).mapToObj(n -> String.valueOf(Math.round(n / (double) GameTimes.TPS))).toList()));
        return String.format(Locale.ROOT, "ours %d s, Baritone %d s, neither %d s", Math.round(seconds(By.OURS)), Math.round(seconds(By.BARITONE)), Math.round(seconds(By.NEITHER)))
                + (parts.isEmpty() ? "" : " | " + String.join(", ", parts));
    }
}
