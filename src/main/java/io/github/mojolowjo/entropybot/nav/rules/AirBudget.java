package io.github.mojolowjo.entropybot.nav.rules;

import java.util.Locale;

/**
 * Off-baritone step 3 (m0j 2026-12-16, to-do 10): the body's breath as a search counts it. The brain side reads the numbers
 * from the live player each time a route is planned (commands/AirLive); no budget at all (null) means air is not counted:
 * water breathing, conduit power, or {@code nav.airBudget} 0.
 *
 * <p>All results are game ticks a head can stay under water, with the reserve taken off, so a route spends them one for one.
 *
 * @param air     the air left now, in the game's air units (0 or less: drowning)
 * @param max     the most the body holds
 * @param loss    air units lost a tick under water, as expected (a respiration level skips some)
 * @param refill  air units gained a tick in air
 * @param reserve air units a route never spends
 *
 * Pure (JUnit: AirBudgetTest). Loader notes: none.
 */
public record AirBudget(int air, int max, double loss, int refill, int reserve) {
    public AirBudget {
        if (max <= 0 || !(loss > 0) || refill <= 0 || reserve < 0) throw new IllegalArgumentException("air budget " + max + " " + loss + " " + refill + " " + reserve);
    }

    /**
     * The game's rules (1.21.1, LivingEntity.decreaseAirSupply / increaseAirSupply): one unit a tick, skipped with chance
     * 1 - 1/(bonus + 1) for the oxygen bonus attribute (respiration, or any item that carries it); four back a tick in air.
     */
    public static AirBudget of(int air, int max, double oxygenBonus, double reserveS) {
        return new AirBudget(air, max, 1 / (1 + Math.max(0, oxygenBonus)), 4, (int) Math.round(reserveS * TPS));   // game fact: 4 air units a tick in air
    }

    static final int TPS = 20;                                                 // game fact: 20 ticks a second

    /** Ticks under water with the air of now, down to the reserve; never under 0. */
    public double now() { return Math.max(0, (air - reserve) / loss); }

    /** Ticks under water with a full breath, down to the reserve. */
    public double full() { return Math.max(0, (max - reserve) / loss); }

    /** Ticks under water until no air is left at all: the reserve spent too. */
    public double toNone() { return Math.max(0, air / loss); }

    /** Ticks in air to gain this many ticks of breath. */
    public double fillTicks(double breath) { return Math.max(0, breath) * loss / refill; }

    /** Breath gained by this many ticks in air. */
    public double gained(double ticks) { return ticks * refill / loss; }

    public boolean isFull() { return air >= max; }

    /** The parts that do not change while the bot swims: a kept price is dropped when they do. */
    public String fixed() { return "max " + max + ", loss " + loss + ", reserve " + reserve; }

    /** "12.0 s". */
    public static String s(double ticks) { return String.format(Locale.ROOT, "%.1f s", ticks / TPS); }
}
