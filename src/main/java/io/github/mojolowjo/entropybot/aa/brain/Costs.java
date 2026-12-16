package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * aa-costs (owner's design rule 2026-10-19: AA reaches the best decision on its own): the hard-wired rules turned into
 * costs and values the scorer weighs. Each function is pure and returns (or notes) its terms, so {@code aa why} shows
 * how the number came about ({@link #note}, {@link #lines}). The danger reflexes and the safety floors (lava, player
 * builds, block entities) are not here and stay as they are. JUnit: CostsTest. Loader notes: none (plain numbers).
 */
public final class Costs {
    private Costs() {}

    // ---- the terms aa why shows ----

    public static final String TERMS_FACT = "aa.costTerms";

    /** Records the latest terms of one cost ("tools", "shelter", "coal", "sprint") for aa why. */
    @SuppressWarnings("unchecked")
    public static void note(Blackboard bb, String key, String terms) {
        if (bb == null) return;
        Map<String, String> m;
        if (bb.fact(TERMS_FACT) instanceof Map<?, ?> x) m = (Map<String, String>) x;
        else {
            m = new LinkedHashMap<>();
            bb.fact(TERMS_FACT, m);
        }
        m.put(key, terms);
    }

    /** "costs <key>: <terms>" per noted cost. */
    @SuppressWarnings("unchecked")
    public static java.util.List<String> lines(Blackboard bb) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (bb != null && bb.fact(TERMS_FACT) instanceof Map<?, ?> m)
            for (var e : ((Map<String, String>) m).entrySet()) out.add("costs " + e.getKey() + ": " + e.getValue());
        return out;
    }

    static String f1(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    // ---- 2: food urgency and the hunt's walk ----

    /** 0.05..1: how badly food is needed (the bar from 20 down to 6, or health from 20 down to 10). */
    public static double foodUrgency(int food, float health) {
        double u = Math.max((20 - food) / Tuning.get("costs.foodNeedSpan"), (20 - health) / Tuning.get("costs.healthNeedSpan"));
        return Math.max(0.05, Math.min(1, u));
    }

    /** The hunt's travel to the nearest animal (there and back, walk-blocks) divided by the urgency: far and not hungry is dear. */
    public static double huntTravel(double dist, int food, float health) {
        return 2 * Math.max(0, dist) / foodUrgency(food, health);
    }

    public static String huntTerms(double dist, int food, float health) {
        return "travel 2x" + Math.round(dist) + " / urgency " + f1(foodUrgency(food, health)) + " = " + Math.round(huntTravel(dist, food, health));
    }

    // ---- 4: sprinting vs hunger ----

    /** Minecraft: sprint 0.1 exhaustion per metre, 4 exhaustion = 1 food point; walk 4.317 m/s, sprint 5.612 m/s. */
    public static final double SPRINT_POINTS_PER_M = 0.1 / 4; // game fact: sprinting costs 0.1 exhaustion per block, 4 exhaustion = one food point
    public static final double SAVED_S_PER_M = 1 / 4.317 - 1 / 5.612; // game fact: seconds saved per block by sprinting: 1/4.317 walk minus 1/5.612 sprint speed
    /** Seconds of work one food point is worth when food is fully scarce (no source, an empty bag). */
    public static double pointS() { return Tuning.get("pointS"); }
    /** With a food source known, scarcity counts this much. */
    public static double sourceFactor() { return Tuning.get("sourceFactor"); }

    public record Sprint(boolean conserve, double savedS, double costS, double scarcity, String terms) {}

    /**
     * Sprint per metre saves {@link #SAVED_S_PER_M} and burns {@link #SPRINT_POINTS_PER_M} x the measured drain scale;
     * a point is worth {@link #POINT_S} x scarcity seconds (scarcity: the bag's shortfall of the target, x
     * {@link #SOURCE_FACTOR} with a source). Conserve when the burn is worth more than the time.
     * @param drainScale measured drain / hand drain of long walks (1 before anything is measured)
     */
    public static Sprint sprint(boolean drains, boolean noSource, double bagEnergy, double target, double drainScale) {
        double scarcity = target <= 0 ? 0 : Math.max(0, Math.min(1, 1 - bagEnergy / target)) * (noSource ? 1 : Tuning.get("sourceFactor"));
        double cost = drains ? SPRINT_POINTS_PER_M * Math.max(Tuning.get("sprint.drainFloor"), drainScale) * Tuning.get("pointS") * scarcity : 0;
        boolean conserve = drains && cost > SAVED_S_PER_M;
        String terms = String.format(Locale.ROOT, "sprint saves %.3f s/m, costs %.3f s/m (scarcity %.2f%s, drain x%.2f) -> %s",
                SAVED_S_PER_M, cost, scarcity, noSource ? " no source" : "", drainScale, conserve ? "walk" : "sprint");
        return new Sprint(conserve, SAVED_S_PER_M, cost, scarcity, terms);
    }

    // ---- 5: the pickaxe tier ----
    /**
     * Anti-flicker for the pickaxe count: a drop counts only once it held {@link #HOLD_MS} (a craft moves the tool
     * through the grid); a rise counts at once.
     */
    public static final class ToolSmoother {
        public static long holdMs() { return Tuning.l("costs.holdMs"); }
        private int shown = -1, low = -1;
        private long lowSince;

        public int update(int raw, long now) {
            if (shown < 0 || raw >= shown) { shown = raw; low = -1; return shown; }
            if (low != raw) { low = raw; lowSince = now; }
            if (now - lowSince >= holdMs()) { shown = raw; low = -1; }
            return shown;
        }
    }
}
