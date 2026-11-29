package io.github.mojolowjo.entropybot.engine;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.Set;

/**
 * The body rules without Minecraft types, so JUnit can pin them (docs/BOT_PLAN.md 5.8, the owner's answers of
 * 2026-10-01): when a meal is worth it, which food, how far monsters count, reach. The reflexes that used them went
 * (m0j 2026-11-28); the asked-for attack and eat, the threat facts and AA's food need still read them. Pure (JUnit:
 * ReflexRulesTest, FoodAndSwordTest). Loader notes: none.
 */
public final class ReflexRules {
    private ReflexRules() {}

    /** Never eaten: they poison, cause hunger or teleport (the game's FOOD effects and the teleporting item class: ItemWorth.junkFood). Foods with a good effect (golden apples) are only eaten below 6 hearts (ItemWorth.effectFood). */

    public static int eatFood() { return Tuning.i("reflexRules.eatFood"); }  // eat at this food level or below
    public static final int EAT_FOOD_HURT = 18; // game fact: natural regeneration needs food level 18  // ... or below this while hurt (natural healing needs 18)
    public static float goldenBelow() { return (float) Tuning.get("reflexRules.goldenBelow"); }  // health under 6 hearts
    public static int look() { return Tuning.i("reflexRules.look"); }  // monsters within this many blocks count
    public static int lookHurt() { return Tuning.i("reflexRules.lookHurt"); }  // ... or this many after a hit
    public static int hurtTicks() { return Tuning.i("reflexRules.hurtTicks"); }  // "after a hit" lasts this long
    public static double reach() { return Tuning.get("reflexRules.reach"); }  // attack from this close
    public static double urgent() { return Tuning.get("reflexRules.urgent"); }  // a monster this close stops a bridge job (as the bridge did)

    /** Worth eating now: food 14 or less, or below 18 while hurt. */
    public static boolean wantsMeal(int food, float health) {
        return food <= eatFood() || (food < EAT_FOOD_HURT && health < EAT_FOOD_HURT);
    }

    /** aa-food: at or below this the bar is urgent: eat whatever the bag has. */
    public static int eatUrgent() { return Tuning.i("reflexRules.eatUrgent"); }

    /**
     * aa-food (owner): no waste. With food in the bag ({@code bestNutrition} > 0, the best food's nutrition): eat once the
     * bar is down by at least what it restores, at {@link #EAT_URGENT} or under, or below 18 while hurt (healing needs
     * 18). Without food the old rule (14) stands, so the food run still starts in time.
     */
    public static boolean wantsMeal(int food, float health, int bestNutrition) {
        if (bestNutrition <= 0) return wantsMeal(food, health);
        return healEat(food, health, bestNutrition) || food <= eatUrgent() || 20 - food >= bestNutrition || (food < EAT_FOOD_HURT && health < EAT_FOOD_HURT);  // game fact: the food bar is 20 points
    }

    /**
     * How good a food is to eat now; -1 = never. harmful: it has a harmful effect (poison, hunger,
     * nausea...), which also catches modded foods the blacklist doesn't name.
     */
    public static int foodScore(String id, int nutrition, float saturation, boolean harmful, float health) {
        if (id == null || io.github.mojolowjo.entropybot.aa.brain.ItemWorth.junkFood(id) || harmful) return -1;
        if (io.github.mojolowjo.entropybot.aa.brain.ItemWorth.effectFood(id) && health >= goldenBelow()) return -1;
        if (nutrition <= 0) return -1;
        // 0.39.z37 (NEEDS_RULING 2): a raw food (the input of a cooking recipe in the game's recipe data, not itself a cooking
        // result) is needs.rawPenalty behind every other food, so it is eaten only when nothing else is in the bag. A score
        // under 0 means "never", so the penalty is kept as the same gap: the other foods sit that far above the raw ones.
        int rest = raw(id) ? 0 : (int) Math.round(Tuning.get("needs.rawPenalty"));
        return nutrition * 10 + Math.round(saturation * 10) + rest;  // structural: ranking: nutrition and saturation in tenths
    }

    /** 0.39.z37: the item is the input of a cooking recipe (smelting, smoking, campfire) in the game's recipe data and not itself a cooking result. */
    public static boolean raw(String id) {
        if (id == null) return false;
        String full = id.indexOf(':') < 0 ? "minecraft:" + id : id;
        java.util.Map<String, String> cooks = io.github.mojolowjo.entropybot.aa.brain.ItemWorth.cooks();
        return cooks.containsKey(full) && !cooks.containsValue(full);
    }

    /**
     * needs-ruling 0.39.z32 (NEEDS_RULING 2): healing is a trigger: under Tuning {@code needs.healEatHp} health with a
     * food in the bag ({@code bestNutrition} > 0) the bot eats whenever the bar is not full (the reflex pauses the step).
     */
    public static boolean healEat(int food, float health, int bestNutrition) {
        return bestNutrition > 0 && food < 20 && health < Tuning.get("needs.healEatHp");  // game fact: the food bar is 20 points (full: the game refuses a bite)
    }

    /** How far monsters count: 8 blocks, 24 right after a hit. */
    public static int lookRadius(boolean recentlyHurt) {
        return recentlyHurt ? lookHurt() : look();
    }

    /**
     * A monster counts when it is within the radius and, unless the bot was just hurt, the bot can see it or
     * it is right here: one behind rock can't be fought and would pause the bot's work for ever.
     */
    public static boolean counts(double dist, boolean recentlyHurt, boolean seen) {
        if (dist > lookRadius(recentlyHurt)) return false;
        return recentlyHurt || dist <= Tuning.get("reflexRules.seenDist") || seen;
    }

}
