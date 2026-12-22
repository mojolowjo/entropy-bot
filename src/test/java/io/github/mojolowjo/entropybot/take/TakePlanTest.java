package io.github.mojolowjo.entropybot.take;

import io.github.mojolowjo.entropybot.nav.search.goals.GoalBesideBlock;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.mojolowjo.entropybot.take.TakePlan.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 4: which cells a job takes, and which it never does. */
class TakePlanTest {
    final Set<String> blocks = new HashSet<>();

    private void put(int... xyz) { for (int i = 0; i < xyz.length; i += 3) blocks.add(xyz[i] + " " + xyz[i + 1] + " " + xyz[i + 2]); }
    private void gone(int x, int y, int z) { blocks.remove(x + " " + y + " " + z); }
    private TakePlan plan(TakePlan.Mode m, int max, int... at) { return plan(m, max, new int[][]{at}); }
    private TakePlan plan(TakePlan.Mode m, int max, int[]... at) { return new TakePlan(m, List.of(at), (x, y, z) -> blocks.contains(x + " " + y + " " + z), max); }

    @Test void aTreeIsEveryLogThatTouchesCornersToo() {
        put(0, 64, 0, 0, 65, 0, 0, 66, 0, 1, 67, 1, 2, 68, 2, 5, 64, 0);
        TakePlan p = plan(TREE, 256, 0, 64, 0);
        assertEquals(5, p.leftCount(), "the branch by its corners, not the tree 5 away");
        assertFalse(p.has(new int[]{5, 64, 0}));
    }

    /** Known limit: two trees whose logs touch count as one, up to the bound. */
    @Test void twoTreesThatTouchAreOneUpToTheBound() {
        for (int y = 64; y < 74; y++) put(0, y, 0, 1, y, 1);
        assertEquals(20, plan(TREE, 256, 0, 64, 0).leftCount());
        assertEquals(12, plan(TREE, 12, 0, 64, 0).leftCount());
    }

    @Test void aVeinJoinsByAFaceOrAnEdgeNeverByACornerAlone() {
        put(0, 30, 0, 1, 31, 0, 2, 32, 1);
        TakePlan p = plan(VEIN, 256, 0, 30, 0);
        assertEquals(2, p.leftCount());
        assertFalse(p.has(new int[]{2, 32, 1}), "only its corner touches");
    }

    /** What shows up behind a block once it is gone belongs to the vein (a cell that was not seen before). */
    @Test void aVeinGrowsAsItIsDug() {
        put(0, 30, 0);
        TakePlan p = plan(VEIN, 256, 0, 30, 0);
        put(1, 30, 0);
        gone(0, 30, 0);
        assertEquals(1, p.refresh());
        assertEquals(1, p.taken());
        assertTrue(p.has(new int[]{1, 30, 0}));
        gone(1, 30, 0);                                                        // someone else took it: off the list all the same
        p.refresh();
        assertEquals(TakePlan.End.DONE, p.none());
    }

    /** A dig takes the highest cells first, whatever is nearest: nothing falls into a cell already dug. */
    @Test void aDigGoesFromTheTopDown() {
        put(0, 60, 0, 0, 61, 0, 0, 62, 0, 3, 62, 0);
        TakePlan p = plan(TOP_DOWN, 64, new int[]{0, 60, 0}, new int[]{0, 61, 0}, new int[]{0, 62, 0}, new int[]{3, 62, 0});
        assertEquals(List.of("0 62 0", "3 62 0", "0 61 0", "0 60 0"), p.left(new int[]{0, 60, 1}).stream().map(c -> c[0] + " " + c[1] + " " + c[2]).toList());
    }

    /** One coal vein was tried six times because the step monitor ended the step before the job knew which cell held it up. */
    @Test void theJobsClockRunsOutBeforeTheStepsOwn() {
        assertTrue(io.github.mojolowjo.entropybot.aa.brain.Tuning.get("take.stallS") < io.github.mojolowjo.entropybot.aa.brain.Tuning.get("monitor.stallS"));
    }

    /** Item 02, armor game: "collect oak planks" at -1 28 -40, others 40 away: Baritone went for those, six failed steps. */
    @Test void aPatchStaysAtItsSpot() {
        put(-1, 28, -40, 0, 28, -40, 1, 28, -40, 40, 28, -40, 41, 28, -40);
        TakePlan p = plan(PATCH, 11, -1, 28, -40);
        assertEquals(3, p.leftCount());
        gone(-1, 28, -40); gone(0, 28, -40); gone(1, 28, -40);
        p.refresh();
        assertEquals(TakePlan.End.SHORT_NONE_LEFT, p.none(), "short: the planner prices the next spot");
    }

    @Test void aPatchInAHillsideTakesTheNearestAndNoMoreThanItNeeds() {
        for (int x = -10; x <= 10; x++) for (int y = 50; y <= 60; y++) for (int z = -10; z <= 10; z++) put(x, y, z);
        TakePlan p = plan(PATCH, 8, 0, 60, 0);
        assertEquals(8, p.leftCount());
        for (int[] c : p.left(new int[]{0, 60, 0})) assertTrue(TakePlan.dist2(c, new int[]{0, 60, 0}) <= 4, "near its spot");
    }

    @Test void aCellGivenUpKeepsItsReasonAndTheRestGoesOn() {
        put(0, 30, 0, 1, 30, 0, 2, 30, 0);
        TakePlan p = plan(VEIN, 256, 0, 30, 0);
        p.drop(new int[]{1, 30, 0}, TakePlan.End.NO_WAY, "every way seen");
        assertEquals(2, p.leftCount());
        gone(0, 30, 0); gone(2, 30, 0);
        p.refresh();
        assertEquals(TakePlan.End.NO_WAY, p.none());
        assertEquals("1 given up: 1 30 0 no way (every way seen)", p.droppedText());
        assertFalse(p.has(new int[]{1, 30, 0}), "not grown back in");
    }

    @Test void theGivenCellsAndOneAddNothing() {
        put(0, 64, 0, 1, 64, 0, 2, 64, 0);
        assertEquals(1, plan(ONE, 256, 0, 64, 0).leftCount());
        assertEquals(1, plan(CELLS, 256, 0, 64, 0).leftCount());
        assertEquals(TakePlan.End.SHORT_NONE_LEFT, plan(ONE, 1, 9, 64, 9).none(), "nothing there");
    }

    @Test void aFailedCellIsForgottenByAChangeNearItOrAnotherTool() {
        TakeFails f = new TakeFails();
        f.tools("stone_pickaxe");
        f.put("ow", new int[]{0, 30, 0}, "no way");
        f.changed("ow", 3, 30, 0);
        f.changed("nether", 0, 30, 0);
        f.tools("stone_pickaxe");
        assertEquals("no way", f.why("ow", 0, 30, 0));
        f.changed("ow", 2, 31, -2);
        assertNull(f.why("ow", 0, 30, 0));
        f.put("ow", new int[]{0, 30, 0}, "no way");
        f.tools("iron_pickaxe,stone_pickaxe");
        assertNull(f.why("ow", 0, 30, 0));
    }

    @Test void standingByABlockIsNeverInItNorOnItOverAHole() {
        BlockPos b = new BlockPos(0, 30, 0);
        assertTrue(new GoalBesideBlock(b, true).isInGoal(0, 31, 0));
        assertFalse(new GoalBesideBlock(b, false).isInGoal(0, 31, 0));
        assertFalse(new GoalBesideBlock(b, true).isInGoal(0, 30, 0));
        assertTrue(new GoalBesideBlock(b, false).isInGoal(1, 30, 0));
        assertTrue(new GoalBesideBlock(b, false).isInGoal(0, 28, 0), "under it, the head below");
    }

    /** Step 7: a job that only picks up (the hunt's drops) names no cell. */
    @Test void noCellsIsAnEmptyPlan() {
        TakePlan p = new TakePlan(TakePlan.Mode.CELLS, List.of(), (x, y, z) -> false, 1);
        assertEquals(0, p.leftCount());
        assertEquals(0, p.refresh());
        assertEquals(TakePlan.End.SHORT_NONE_LEFT, p.none());
    }
}
