package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * 0.39.s6 review (RULES row 3, one unit from the game): what one lava cell of a reflex's wade costs, in seconds, then in
 * Baritone ticks for the fork's {@code lavaCellCost}. Seconds in the cell (Baritone's own water crossing time, the
 * nearest game number for a fluid cell: {@code ActionCosts.WALK_ONE_IN_WATER_COST} ticks) x the game's lava damage
 * ({@code game.lavaHpPerS}: 4 hp a hit, a hit every 10 ticks) x the seconds a health point is worth at this health
 * (the hp curve {@link #hpS}, kept from the old danger desire's price, m0j 2026-12-16). Pure (JUnit: LavaPriceTest). Loader notes: none.
 */
public final class LavaPrice {
    private LavaPrice() { }

    /** Ticks one cell takes to wade (Baritone's in-fluid walk cost). */
    static final double CELL_TICKS = baritone.api.pathing.movement.ActionCosts.WALK_ONE_IN_WATER_COST; // game fact: Baritone ActionCosts.WALK_ONE_IN_WATER_COST ticks per cell

    /** Seconds of loss one lava cell costs at this health. */
    public static double cellS(double health, double maxHealth) {
        double inCellS = CELL_TICKS / 20.0;  // game fact: 20 game ticks per second
        return inCellS * Tuning.get("game.lavaHpPerS") * hpS(health, maxHealth);
    }

    /** The same in Baritone ticks (its cost unit), for {@code Settings.lavaCellCost}. */
    public static double cellTicks(double health, double maxHealth) {
        return 20 * cellS(health, maxHealth);  // game fact: 20 game ticks per second
    }

    /**
     * The seconds one health point is worth at this health: {@code danger.hpS} at full health, rising to the death cost
     * {@code danger.deathS} at one heart (curve {@code danger.hpCurve}). Moved here from DangerOptions (m0j 2026-12-16:
     * the old danger desire is thrown out; the lava wade's price keeps its curve).
     */
    public static double hpS(double health, double maxHealth) {
        double base = Tuning.get("danger.hpS"), death = Tuning.get("danger.deathS"), max = Math.max(2, maxHealth);  // structural: a body has at least 2 hp
        double h = Math.max(1, Math.min(max, health));
        return base + Math.max(0, death - base) * Math.pow((max - h) / (max - 1), Tuning.get("danger.hpCurve"));
    }
}
