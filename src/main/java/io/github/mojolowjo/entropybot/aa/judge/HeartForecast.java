package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Judgment step 5 (plans/judgment.md build order 5, m0j 2026-12-05 questions 4 and 5: "the lower the HP, the more likely
 * the next hit kills"): hearts in the forecast. Asked where the food forecast is, at a step end of the running order:
 * with health under {@code judge.healBelow} the bot heals before the next stretch, up to {@code judge.healTo}.
 *
 * <ul>
 * <li>{@link Call#WAIT}: the bar is at 18 or more, so the game heals on its own: wait (one half heart every 4 s at the
 *     slowest, the game's natural regeneration; capped at {@code judge.healMaxS}).</li>
 * <li>{@link Call#EAT_WAIT}: the bar is under 18 and the bag's food brings it to 18: eat until it is, then wait.</li>
 * <li>{@link Call#LOW}: under 18 with no food: it cannot heal; say so once and carry on (the death line still guards).</li>
 * </ul>
 * In peaceful (hunger does not drain) the game heals fast on its own: never a call.
 *
 * <p>Pure (JUnit: HeartForecastTest). Loader notes: none.
 */
public final class HeartForecast {
    private HeartForecast() {}

    public enum Call { NONE, WAIT, EAT_WAIT, LOW }

    public record Verdict(Call call, double waitS, String why) {
        static final Verdict NONE = new Verdict(Call.NONE, 0, null);
    }

    /** The bar at which the game regenerates health, and the slowest regeneration: half a heart per 80 ticks. */
    public static final int REGEN_FOOD = 18;    // game fact: natural regeneration needs a food bar of 18
    public static final double REGEN_S = 4;     // game fact: 1 health per 80 ticks (4 s) at the slowest

    public static double healBelow() { return Tuning.get("judge.healBelow"); }
    public static double healTo() { return Tuning.get("judge.healTo"); }
    public static double healMaxS() { return Tuning.get("judge.healMaxS"); }

    /** Seconds to heal from {@code health} to {@code judge.healTo} at the slowest rate, capped. */
    public static double waitS(float health) {
        return Math.min(healMaxS(), Math.max(0, healTo() - health) * REGEN_S);
    }

    public static Verdict at(JudgeFacts f) {
        if (!f.hungerDrains()) return Verdict.NONE;          // peaceful: the game heals it (review: the game's fact, not a measured drain)
        if (f.health() >= healBelow()) return Verdict.NONE;
        String hp = "health " + Math.round(f.health()) + " under " + Math.round(healBelow());
        double w = waitS(f.health());
        if (f.food() >= REGEN_FOOD) return new Verdict(Call.WAIT, w, hp + ": healing to " + Math.round(healTo()) + " first (about " + Math.round(w) + " s)");
        // review: eating must bring the bar to 18 or the wait heals nothing
        if (f.foodCarried() > 0 && f.food() + f.foodCarried() >= REGEN_FOOD) return new Verdict(Call.EAT_WAIT, w, hp + ", food " + f.food() + ": eating and healing to " + Math.round(healTo()) + " first");
        return new Verdict(Call.LOW, 0, hp + " and food " + f.food() + (f.foodCarried() > 0 ? " with too little food in the bag to reach "
                + REGEN_FOOD : " with no food in the bag") + ": I cannot heal");
    }
}
