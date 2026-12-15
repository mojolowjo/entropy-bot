package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Judgment step 5 (plans/judgment.md build order 5: "get a new pickaxe before it breaks mid-job"): the pickaxe in the
 * forecast, the food forecast's twin. The running order's wear (pickaxe uses per second, measured while it runs) against
 * the uses left of every pickaxe in the bag, with the same spare share ({@code judge.foodSpare}) and look-ahead
 * ({@code judge.foodLookS}).
 *
 * <ul>
 * <li>{@link Call#NEW_TOOL}: the next stretch would use up what is left: make a new one now, at this step end.</li>
 * <li>{@link Call#SHORT}: enough for the next stretch, not for the whole order: said once; the new one is made when the
 *     next stretch would break it (not earlier: the old one's uses are not thrown away).</li>
 * </ul>
 *
 * <p>Pure (JUnit: ToolForecastTest). Loader notes: none (the adapter counts uses left from ItemStack damage).
 */
public final class ToolForecast {
    private ToolForecast() {}

    public enum Call { NONE, NEW_TOOL, SHORT }

    public record Verdict(Call call, String why) {
        static final Verdict NONE = new Verdict(Call.NONE, null);
    }

    /** Review: new-pickaxe helpers tried per order before the shortfall is only said. */
    public static int tries() { return Tuning.i("judge.toolTries"); }

    public static Verdict at(JudgeFacts f) {
        double w = f.wearPerS();
        if (Double.isNaN(w) || w <= 0 || f.toolLeft() < 0) return Verdict.NONE;
        double k = 1 + Math.max(0, FoodForecast.spare());
        double soon = w * FoodForecast.lookS() * k;
        if (f.toolLeft() <= soon)
            return new Verdict(Call.NEW_TOOL, "pickaxe uses left " + f.toolLeft() + ", the next " + Math.round(FoodForecast.lookS())
                    + " s use about " + Math.round(soon) + ": making a new one first");
        if (!Double.isNaN(f.workLeftS()) && f.toolLeft() < w * Math.max(0, f.workLeftS()) * k)
            return new Verdict(Call.SHORT, "pickaxe uses left " + f.toolLeft() + ", the rest needs about "
                    + Math.round(w * f.workLeftS() * k) + ": I will make a new one when it is nearly worn out");
        return Verdict.NONE;
    }

    /** Uses per second from two readings while one order ran; NaN when too short to tell or a new pickaxe came in. */
    public static double wear(int leftAtStart, int leftNow, double seconds) {
        if (leftAtStart < 0 || leftNow < 0 || seconds < Tuning.get("judge.wearMinS") || leftNow > leftAtStart) return Double.NaN;
        return (leftAtStart - leftNow) / seconds;
    }
}
