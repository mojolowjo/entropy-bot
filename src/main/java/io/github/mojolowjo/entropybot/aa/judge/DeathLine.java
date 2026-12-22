package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Judgment step 4 (m0j 2026-12-05, plans/judgment.md question 5): the death line. The one thing that may cut the running
 * order in the middle of a step. Not a score: a yes/no rule asked every brain tick, cheap, on the body's facts only.
 * First build: falls, lava and fire, air (peaceful worlds still have them); mobs, "hits I can take" against what is near
 * and fast heart loss come with the later danger step.
 *
 * <ul>
 * <li>{@link Call#LAVA}: in lava. Always (lava burns 4 a hit, twice a second, and sets the bot on fire): get out.</li>
 * <li>{@link Call#FIRE}: standing in a fire block, or burning with fewer hearts than the burn can still take
 *     ({@code judge.burnS} seconds at 1 a second, the game's fire tick) plus the kept hearts ({@code judge.keepHp}).</li>
 * <li>{@link Call#AIR}: eyes under water and the air left (the game's 300 ticks, 20 a second) does not cover the swim up
 *     ({@link #SWIM_BPS}) plus the spare ({@code judge.airSpare}) and {@code judge.airMarginS}; with no air straight up, {@code judge.airBlindS};
 *     at 0 air (drowning: 2 a second) always.</li>
 * <li>{@link Call#FALL}: falling, and the landing (the game's fall damage, {@link #fallDamage}) takes every heart left.
 *     There is no hand to stop it yet (a water bucket), so the answer is to say it. Falls are checked before acting by
 *     {@link #maxDrop}: the route never plans a drop that would leave fewer than {@code judge.keepHp}.</li>
 * <li>{@link Call#HURT} (step 6a): hearts falling with no known cause ({@link HeartLoss}); asked only when none of the
 *     above holds.</li>
 * </ul>
 * Order when several hold: lava, fire, air, fall, hurt (the fastest heart loss first; the unknown last).
 *
 * <p>Pure (JUnit: DeathLineTest, JudgeScenariosTest). Loader notes: none (the adapter reads LocalPlayer air supply,
 * isInLava, isOnFire, fallDistance and the block column above the eyes).
 */
public final class DeathLine {
    private DeathLine() {}

    public enum Call { NONE, LAVA, FIRE, AIR, FALL, HURT }

    /** The way out the adapter looks for: up to air, out of the hot cell, back to a steady spot ({@link HeartLoss}), or none (say it). */
    public enum Move { NONE, UP_TO_AIR, OUT_OF_HEAT, BACK_TO_STEADY }

    /**
     * The body's facts. {@code air}/{@code maxAir}: the game's air supply in ticks; {@code waterAbove}: water cells from
     * the eyes up to the first air cell, -1 when the column ends in a solid block or is not known; {@code dropBelow}:
     * blocks of air under the feet to the ground while falling, -1 not known.
     */
    public record Body(float health, int air, int maxAir, boolean eyesInWater, int waterAbove, boolean inLava,
                       boolean inFireBlock, boolean onFire, boolean falling, double fallDistance, int dropBelow,
                       boolean landsInWater) {
        public static Body calm(float health) {
            return new Body(health, 300, 300, false, -1, false, false, false, false, 0, -1, false);  // game fact: 300 air ticks
        }
    }

    public record Verdict(Call call, Move move, String why) {
        public static final Verdict NONE = new Verdict(Call.NONE, Move.NONE, null);
        public boolean fires() { return call != Call.NONE; }
    }

    /** Swimming straight up, blocks per second (WaterWays.SWIM_BPS). */
    public static final double SWIM_BPS = 2.0; // game fact: swimming speed in blocks per second (about 2)
    /** Air ticks per second and the fire's damage per second. */
    static final double TICKS_PER_S = 20; // game fact: 20 ticks a second
    static final double BURN_PER_S = 1;   // game fact: burning does 1 a second

    public static double keepHp() { return Tuning.get("judge.keepHp"); }
    public static double airMarginS() { return Tuning.get("judge.airMarginS"); }
    public static double airBlindS() { return Tuning.get("judge.airBlindS"); }
    public static double burnS() { return Tuning.get("judge.burnS"); }
    public static double airSpare() { return Tuning.get("judge.airSpare"); }
    public static double safeRetryS() { return Tuning.get("judge.safeRetryS"); }
    public static double tellEveryS() { return Tuning.get("judge.tellEveryS"); }
    public static int safeTries() { return Tuning.i("judge.safeTries"); }

    /** The game's fall damage for a drop of {@code blocks}: the distance past 3, rounded up (no armor, no enchantment). */
    public static int fallDamage(double blocks) {
        return (int) Math.max(0, Math.ceil(blocks - 3));  // game fact: falls of 3 blocks and less do no damage
    }

    /**
     * The route's highest unprotected drop setting for this much health (the search allows a fall of setting + 1 blocks):
     * the landing leaves at least {@code judge.keepHp}. Never above {@code defaultMax}; never under 2 (a 3-block fall is
     * free).
     */
    public static int maxDrop(int defaultMax, float health) {
        int byHealth = (int) Math.floor(health - keepHp()) + 2;   // structural: fall = setting + 1, damage = fall - 3
        return Math.max(2, Math.min(defaultMax, byHealth));        // structural: setting 2 = a 3-block fall, no damage
    }

    /** The death line for these facts; {@link Verdict#NONE} when nothing known would kill soon. */
    public static Verdict at(Body b) {
        if (b == null) return Verdict.NONE;
        String hp = " (health " + round1(b.health()) + ")";
        if (b.inLava()) return new Verdict(Call.LAVA, Move.OUT_OF_HEAT, "in lava" + hp);
        if (b.inFireBlock()) return new Verdict(Call.FIRE, Move.OUT_OF_HEAT, "standing in fire" + hp);
        if (b.onFire() && !b.eyesInWater() && b.health() - burnS() * BURN_PER_S <= keepHp())
            return new Verdict(Call.FIRE, Move.NONE, "burning: " + Math.round(burnS()) + " s of fire would leave under "
                    + Math.round(keepHp()) + hp);
        if (b.eyesInWater()) {
            double airS = Math.max(0, b.air()) / TICKS_PER_S;
            if (b.air() <= 0) return new Verdict(Call.AIR, Move.UP_TO_AIR, "drowning: no air left" + hp);
            double need = b.waterAbove() < 0 ? airBlindS() : b.waterAbove() / SWIM_BPS * (1 + Math.max(0, airSpare())) + airMarginS();
            if (airS <= need)
                return new Verdict(Call.AIR, Move.UP_TO_AIR, "air " + round1(airS) + " s, the way up needs " + round1(need) + " s"
                        + (b.waterAbove() < 0 ? " (no air straight up)" : " (" + b.waterAbove() + " water above)") + hp);
        }
        if (b.falling() && !b.landsInWater() && b.dropBelow() >= 0) {
            int dmg = fallDamage(b.fallDistance() + b.dropBelow());
            if (dmg >= b.health())
                return new Verdict(Call.FALL, Move.NONE, "this fall (" + Math.round(b.fallDistance() + b.dropBelow()) + " blocks, "
                        + dmg + " damage) would kill me" + hp);
        }
        return Verdict.NONE;
    }

    private static String round1(double v) { return String.valueOf(Math.round(v * 10) / 10.0); }  // structural: one decimal
}
