package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Judgment step 3 (m0j 2026-12-05, plans/judgment.md questions 3 and 4): "can I still finish?" for food. Asked only
 * between two steps of the running order (or before it starts), never in the middle of one, so a meal never cuts a
 * step. In game units: energy = food + saturation (saturation goes first), the work's drain per second (FoodModel's
 * measured rate), a spare share on top of every need (the overshoot; learned later, a Tuning start value now) and a
 * floor the bar is never planned under ({@code judge.foodFloor} 7: at 6 and under the bot cannot sprint).
 *
 * <ul>
 * <li>{@link Call#EAT}: the next stretch ({@code judge.foodLookS}) would take the bar under the floor, there is food in
 *     the bag and a meal has room (the bar at {@code judge.eatBelow} or under, so nothing spills).</li>
 * <li>{@link Call#GET_FOOD}: the same, but the bag holds no food: a helper gets some (the food need's own ways: cook,
 *     hunt, farm); when it cannot (no source known) the caller says {@link Call#SHORT} once and carries on.</li>
 * <li>{@link Call#SHORT}: what the bot holds (bar + bag, less the floor) does not cover the rest of the order: say so
 *     once (m0j: "definitely should say something to me") and carry on.</li>
 * </ul>
 *
 * <p>Exact per-move hunger from the route (question 3) replaces the measured rate once nav hands over its move list.
 *
 * <p>Pure (JUnit: FoodForecastTest, JudgeScenariosTest). Loader notes: none.
 */
public final class FoodForecast {
    private FoodForecast() {}

    public enum Call { NONE, EAT, GET_FOOD, SHORT }

    public record Verdict(Call call, String why) {
        static final Verdict NONE = new Verdict(Call.NONE, null);
    }

    public static double floor() { return Tuning.get("judge.foodFloor"); }
    public static double spare() { return Tuning.get("judge.foodSpare"); }
    public static double lookS() { return Tuning.get("judge.foodLookS"); }
    public static double eatBelow() { return Tuning.get("judge.eatBelow"); }

    /** The call for these facts; {@link Verdict#NONE} when hunger does not drain or the drain is not known. */
    public static Verdict at(JudgeFacts f) {
        double d = f.drainPerS();
        if (Double.isNaN(d) || d <= 0) return Verdict.NONE;
        double k = 1 + Math.max(0, spare());
        double soon = d * lookS() * k;
        double barAfter = f.food() - Math.max(0, soon - f.saturation());
        if (barAfter < floor()) {
            String why = "food " + f.food() + " (+" + Math.round(f.saturation()) + " saturation), the next " + Math.round(lookS())
                    + " s use " + round1(soon) + ": under the floor " + Math.round(floor());
            if (f.foodCarried() > 0) return f.food() <= eatBelow() ? new Verdict(Call.EAT, why) : Verdict.NONE;
            return new Verdict(Call.GET_FOOD, why + ", no food in the bag");
        }
        double left = Double.isNaN(f.workLeftS()) ? soon : d * Math.max(0, f.workLeftS()) * k;
        double have = f.food() + f.saturation() + f.foodCarried() - floor();
        if (have < left)
            return new Verdict(Call.SHORT, "not enough food to finish: the rest needs about " + round1(left) + ", I hold "
                    + round1(Math.max(0, have)) + " above the floor " + Math.round(floor()));
        return Verdict.NONE;
    }

    private static String round1(double v) { return String.valueOf(Math.round(v * 10) / 10.0); }  // structural: one decimal
}
