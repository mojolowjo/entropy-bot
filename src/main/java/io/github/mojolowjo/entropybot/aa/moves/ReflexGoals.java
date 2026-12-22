package io.github.mojolowjo.entropybot.aa.moves;

import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalYLevel;

/**
 * The climb's goal: the feet under open sky, out of any hole; the search picks the cell.
 *
 * <p>Loader notes: Baritone API {@link Goal} only. Baritone calls a goal from its path thread, so the {@link SkyCells}
 * reader only reads the client level's blocks and light. Pure parts (JUnit: Z77ClimbDigUpTest, ClimbFromShaftTest):
 * {@link #underSky}, {@link #climbDepth}, {@link #climbEnd} and {@link #digLevelTicks} over Baritone's API
 * {@code ActionCosts}.
 */
public final class ReflexGoals {

    /** The world as the climb's goal sees it: a cell with no collision and no fluid, and the sky seen from a cell. */
    public interface SkyCells {
        boolean open(int x, int y, int z);

        boolean sky(int x, int y, int z);

        /**
         * shaft-goal: the feet at x y z stand in a hole - two or more below the ground on every side (SurfaceHeight.holeDepth
         * over the 8 columns round them: a sky-open shaft). The game side reads Jobs.holeDepth, the reader the step's done
         * test uses (Jobs.belowSurface), so the goal and the done test are one answer.
         */
        boolean hole(int x, int y, int z);
    }

    /**
     * 0.39.z77 round fix (run BI): the feet at y are out: feet and head open, the head under open sky.
     * <p>shaft-goal (runs JBK-T2 15:20:11, JBM-T2 21:43:51, JBP-T2 23:09:04: after a dig-down collect the climb "ended
     * (failed) after 0.1 s ... with 16 blocks over the feet", "no solid cell over the feet" - the bottom of the 1x1 shaft it
     * had dug is open to the sky, so this was true where it stood and Baritone's walk arrived in its first tick): and not
     * in a hole. A sky-open shaft's bottom is not out; its top, level with the ground, is.
     */
    public static boolean underSky(SkyCells c, int x, int y, int z) {
        return c.open(x, y, z) && c.open(x, y + 1, z) && c.sky(x, y + 1, z) && !c.hole(x, y, z);
    }

    /**
     * 0.39.z77 round fix (run BI 15:51 / 22:41: the climb ran deleted owner verbs, "goto" and "dig"; rule 2): the climb's one
     * goal - the feet under open sky, anywhere; the heuristic pulls up toward {@code upTo}, so the search digs and pillars up
     * first. Baritone picks the cells, the digs and the placements.
     *
     * <p>0.39.z77 climb (run CM 17:36-17:43, "Baritone's climb goal ended at -45 -9 -46 with 59 blocks over the feet" 0.5 s
     * after the goal was set, five times): the heuristic was Baritone's Y-level cost, 3.17 ticks a level, while a dug level
     * costs ~300-450 here (deepslate 24.5 ticks a cell x the policy's travel 6, two or three cells a stair level). A* keeps a
     * partial path only for a node whose heuristic + cost / coefficient (1.5..10) beats the start's, so no node ever did and
     * the search ended with no path. Now each level is priced at {@code levelTicks} ({@link #digLevelTicks}: the column's own
     * dearest dug level), so a level dug up is progress and Baritone's partial paths go up segment by segment.
     */
    public static final class UnderSky implements Goal {
        private final SkyCells cells;
        private final int upTo;
        private final double levelTicks;

        /** {@code levelTicks}: the ticks of one dug level up here ({@link #digLevelTicks}); never below Baritone's own jump. */
        public UnderSky(SkyCells cells, int upTo, double levelTicks) {
            this.cells = cells;
            this.upTo = upTo;
            this.levelTicks = Math.max(GoalYLevel.calculate(1, 0), levelTicks);
        }

        @Override public boolean isInGoal(int x, int y, int z) { return underSky(cells, x, y, z); }

        @Override public double heuristic(int x, int y, int z) { return y >= upTo ? 0 : (upTo - y) * levelTicks; }

        public double levelTicks() { return levelTicks; }

        @Override public String toString() { return "UnderSky (feet under open sky, pull up to y " + upTo + ", " + Math.round(levelTicks) + " ticks a level)"; }
    }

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
        return baritone.api.pathing.movement.ActionCosts.JUMP_ONE_BLOCK_COST + baritone.api.pathing.movement.ActionCosts.WALK_ONE_BLOCK_COST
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
