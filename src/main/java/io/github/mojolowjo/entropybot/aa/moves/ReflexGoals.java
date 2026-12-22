package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;

/**
 * The climb's numbers round its goal ({@code GoalUnderSky}: the feet under open sky, out of any hole; the search picks the
 * cell): a dug level's price, the depth for its done test and its end. Pure (JUnit: Z77ClimbDigUpTest, ClimbFromShaftTest).
 * Loader notes: none.
 */
public final class ReflexGoals {

    /**
     * structural: a staircase level (Baritone's MovementAscend) breaks at most three cells - the step's feet and head cells
     * and the cell over the bot's own head; a pillar level breaks one and places one.
     */
    static final int STAIR_CELLS = 3; // structural: Baritone's ascend geometry

    /**
     * 0.39.z77 climb (pure): the ticks of one level dug up through cells that cost at most {@code dearestCellTicks} each as
     * Baritone prices a break (its mining ticks + blockBreakAdditionalPenalty, times the cost hook's multiplier): a staircase
     * level's walk and jump plus {@link #STAIR_CELLS} such cells - at least what any one level up costs Baritone there, so a
     * node a level higher always beats the start at Baritone's first coefficient (1.5). 0 or less: no solid cell over the
     * feet (Baritone's walk and jump only).
     */
    public static double digLevelTicks(double dearestCellTicks) {
        return ActionCosts.JUMP_ONE_BLOCK_COST + ActionCosts.WALK_ONE_BLOCK_COST
                + STAIR_CELLS * Math.max(0, dearestCellTicks);
    }

    /**
     * 0.39.z77 shape review 1 (rule 15): the climb's end from the feet's {@code depth} under ground (-1: the surface over the
     * column not known) and whether Baritone's goal still runs: null - climbing on; "ok: ..." - out (a KNOWN surface, 0
     * over the feet); else the failure (Baritone's goal ended under ground, or where the surface is not known - never "out").
     */
    /**
     * 0.39.z78 J6b EH review: the climb's depth for its done test - below the surface (Jobs.belowSurface, the one reader: a
     * sky-open shaft counts), or -1 when the surface over the column is not known ({@code rockKnown} -1). Its goal stays
     * "the head under open sky". Pure.
     */
    public static int climbDepth(int rockKnown, int belowSurface) { return rockKnown < 0 ? -1 : Math.max(0, belowSurface); }

    public static String climbEnd(int depth, boolean active, String at) {
        if (depth == 0) return "ok: on the surface at " + at + " (under open sky)";
        if (active) return null;
        return depth < 0 ? "Baritone's climb goal ended at " + at + " where the surface is not known (rule 15: not known is never out)"
                : "Baritone's climb goal ended at " + at + " with " + depth + " blocks over the feet";
    }

    private ReflexGoals() { }
}
