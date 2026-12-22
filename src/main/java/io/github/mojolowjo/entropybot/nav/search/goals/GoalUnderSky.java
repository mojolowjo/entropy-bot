package io.github.mojolowjo.entropybot.nav.search.goals;

/**
 * 0.39.z77 round fix (run BI 15:51 / 22:41: the climb ran deleted owner verbs, "goto" and "dig"; rule 2): the climb's one
 * goal - the feet under open sky, anywhere; the heuristic pulls up toward {@code upTo}, so the search digs and pillars up
 * first. Baritone picks the cells, the digs and the placements.
 *
 * <p>0.39.z77 climb (run CM 17:36-17:43, "Baritone's climb goal ended at -45 -9 -46 with 59 blocks over the feet" 0.5 s
 * after the goal was set, five times): the heuristic was Baritone's Y-level cost, 3.17 ticks a level, while a dug level
 * costs ~300-450 here (deepslate 24.5 ticks a cell x the policy's travel 6, two or three cells a stair level). A* keeps a
 * partial path only for a node whose heuristic + cost / coefficient (1.5..10) beats the start's, so no node ever did and
 * the search ended with no path. Now each level is priced at {@code levelTicks} (ReflexGoals.digLevelTicks: the column's own
 * dearest dug level), so a level dug up is progress and Baritone's partial paths go up segment by segment.
 * Pure (JUnit: Z77ClimbDigUpTest, ClimbFromShaftTest). Loader notes: the search asks {@link Cells} from its own thread, so the
 * reader only reads the client level's blocks and light.
 */
public final class GoalUnderSky implements Goal {
    /** The world as the climb's goal sees it: a cell with no collision and no fluid, and the sky seen from a cell. */
    public interface Cells {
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
    public static boolean underSky(Cells c, int x, int y, int z) {
        return c.open(x, y, z) && c.open(x, y + 1, z) && c.sky(x, y + 1, z) && !c.hole(x, y, z);
    }

    private final Cells cells;
    private final int upTo;
    private final double levelTicks;

    /** {@code levelTicks}: the ticks of one dug level up here (ReflexGoals.digLevelTicks); never below Baritone's own jump. */
    public GoalUnderSky(Cells cells, int upTo, double levelTicks) {
        this.cells = cells;
        this.upTo = upTo;
        this.levelTicks = Math.max(GoalYLevel.calculate(1, 0), levelTicks);
    }

    @Override public boolean isInGoal(int x, int y, int z) { return underSky(cells, x, y, z); }

    @Override public double heuristic(int x, int y, int z) { return y >= upTo ? 0 : (upTo - y) * levelTicks; }

    public double levelTicks() { return levelTicks; }

    @Override public String toString() { return "UnderSky (feet under open sky, pull up to y " + upTo + ", " + Math.round(levelTicks) + " ticks a level)"; }

    @Override public boolean equals(Object o) { return o instanceof GoalUnderSky g && g.cells == cells && g.upTo == upTo && g.levelTicks == levelTicks; }

    @Override public int hashCode() { return 31 * upTo + Double.hashCode(levelTicks); }
}
