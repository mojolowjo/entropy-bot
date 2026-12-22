package io.github.mojolowjo.entropybot.nav.price;

import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 8 (coal game 2026-12-16: 13 re-plans to "stand", 309 "not known" prices; m0j: once a walk is priced and walked, what
 * matters is how much of that price is left): the running walk's price is the rest of its route, beside it too, with no new
 * search until the bot is well off it, a block ahead changed, or the air does not cover what is left.
 */
class PriceCountdownTest {
    private static final BetterBlockPos A = new BetterBlockPos(0, 64, 0);
    private static final GoalBlock G = new GoalBlock(40, 64, 0);
    private static final IPricedPath.Limits LIM = new IPricedPath.Limits(6000, 1200, 16, 4);

    @BeforeAll static void boot() { SimSearch.boot(); }

    private final GridView v = GridView.flat();
    private final FakePriceWorld w = new FakePriceWorld(v, A);
    private final PriceQueue q = new PriceQueue(w, PriceConfig.defaults());

    private void walking() {
        w.offBlocks = 3;
        w.offTicks = 20;
        q.runningGoal(G);
        ask();
    }

    /** An ask; a search it starts is landed. */
    private IPathCost.Answer ask() {
        var f = q.price(G, LIM);
        for (int i = 0; i < 20 && !f.isDone(); i++) q.tick();
        assertTrue(f.isDone());
        return f.join();
    }

    private void at(int x, int z) { w.start = new BetterBlockPos(x, 64, z); }

    private long searches() { return q.searchCounts()[0]; }

    @Test void thePriceFallsEachStepWithNoSearch() {
        walking();
        double last = Double.POSITIVE_INFINITY;
        for (int x = 0; x <= 30; x++) {
            at(x, 0);
            double t = q.price(G, LIM).join().ticks;
            assertTrue(t < last, "at x " + x + ": " + t + " after " + last);
            last = t;
        }
        assertEquals(1, searches());
        assertTrue(q.countdownStatus().contains("counted down 32 times, searched again 0"), q.countdownStatus());
    }

    @Test void twoCellsBesideThePathItStillCounts() {
        walking();
        at(10, 0);
        double on = ask().ticks;
        at(12, 2);
        var f = q.price(G, LIM);
        assertTrue(f.isDone(), "no search");
        assertTrue(f.join().complete);
        assertTrue(f.join().ticks < on);
        assertEquals(1, searches());
        at(5, 2);
        assertTrue(q.price(G, LIM).join().ticks <= f.join().ticks, "beside it the count never goes up again");
    }

    @Test void fiveCellsOffForASecondIsOneFreshSearch() {
        walking();
        at(10, 0);
        double on = ask().ticks;
        at(10, 5);
        for (int i = 0; i < 20; i++) {
            assertEquals(on, q.price(G, LIM).join().ticks, 1e-9, "the last count holds");
            q.tick();
        }
        assertEquals(1, searches());
        assertFalse(q.price(G, LIM).isDone(), "a second off: searched again");
        assertEquals(2, searches());
        ask();
        assertEquals(2, searches(), "one, not one an ask");
        assertEquals(1, q.searchedAgain(PriceQueue.Cause.OFF_ROUTE));
        assertTrue(w.said.stream().anyMatch(s -> s.contains("searched again: left the path at 10 64 5")), String.valueOf(w.said));
    }

    @Test void aBlockAheadIsOneFreshSearchABlockBehindNone() {
        walking();
        at(10, 0);
        ask();
        var stone = Blocks.STONE.defaultBlockState();
        v.set(4, 64, 0, stone);
        q.blockChanged(new BetterBlockPos(4, 64, 0), stone);
        assertTrue(q.price(G, LIM).isDone());
        assertEquals(1, searches(), "behind the bot");
        v.set(20, 64, 0, stone).set(20, 65, 0, stone);
        q.blockChanged(new BetterBlockPos(20, 65, 0), stone);
        ask();
        ask();
        assertEquals(2, searches());
        assertEquals(1, q.searchedAgain(PriceQueue.Cause.BLOCK));
        assertTrue(w.said.stream().anyMatch(s -> s.contains("searched again: block changed at 20 6")), String.valueOf(w.said));
    }

    @Test void onlyTheRunningWalkCounts() {
        walking();
        q.runningGoal(new GoalBlock(0, 64, 40));
        at(12, 2);
        assertFalse(q.price(G, LIM).isDone(), "another walk beside its path is searched as before");
    }

    @Test void zeroBlocksIsAsBefore() {
        walking();
        w.offBlocks = 0;
        at(12, 2);
        assertFalse(q.price(G, LIM).isDone());
        assertTrue(w.said.isEmpty() || q.searchedAgain(PriceQueue.Cause.OFF_ROUTE) == 1);
    }

    @Test void aLongWalkIsNotTooOld() {
        walking();
        for (int i = 0; i < 7000; i++) q.tick();
        assertTrue(q.price(G, LIM).isDone());
        assertEquals(1, searches());
    }

    /** Up two cells for air and back down: from beside the first pass the count never skips to the second one. */
    @Test void aPathThroughOnePlaceTwiceIsCountedInOrder() {
        List<PathMemory.Cell> cells = new ArrayList<>();
        for (int[] c : new int[][]{{0, 60}, {1, 60}, {2, 60}, {2, 61}, {2, 62}, {2, 61}, {2, 60}, {3, 60}, {4, 60}, {5, 60}, {6, 60}}) cells.add(new PathMemory.Cell(c[0], c[1], 0));
        double[] cum = new double[cells.size()];
        List<Set<PathMemory.Cell>> valid = new ArrayList<>();
        for (int i = 1; i < cum.length; i++) {
            cum[i] = 10 * i;
            valid.add(Set.of(cells.get(i - 1), cells.get(i)));
        }
        PathMemory<String, Object, String> m = new PathMemory<>();
        m.runningGoal("G");
        m.countdown(3, 20);
        var stamp = new PathMemory.Stamp(Map.of(), Map.of(), Map.of());
        m.keep("G", IPathCost.Answer.complete(100), new PathMemory.Path<String>(cells, cum, valid, new HashMap<>()), cells.get(0), "w", stamp, 0, null);
        var beside = new PathMemory.Now<String>(new PathMemory.Cell(2, 60, 1), false, "w", () -> stamp, 1, () -> null);
        assertEquals(80, m.ask("G", beside, LIM).answer().ticks, 1e-9, "cell 2, before the breath");
        assertEquals(80, m.ask("G", beside, LIM).answer().ticks, 1e-9, "asked again: the same");
    }

    /** Out along z 0 and back along z 1: a push onto the way back is no short cut. */
    @Test void thePassOneRowOverIsNotJumpedTo() {
        List<PathMemory.Cell> cells = new ArrayList<>();
        for (int x = 0; x <= 10; x++) cells.add(new PathMemory.Cell(x, 60, 0));
        for (int x = 10; x >= 0; x--) cells.add(new PathMemory.Cell(x, 60, 1));
        double[] cum = new double[cells.size()];
        List<Set<PathMemory.Cell>> valid = new ArrayList<>();
        for (int i = 1; i < cum.length; i++) {
            cum[i] = 10 * i;
            valid.add(Set.of(cells.get(i - 1), cells.get(i)));
        }
        PathMemory<String, Object, String> m = new PathMemory<>();
        m.runningGoal("G");
        m.countdown(3, 20);
        var stamp = new PathMemory.Stamp(Map.of(), Map.of(), Map.of());
        m.keep("G", IPathCost.Answer.complete(210), new PathMemory.Path<String>(cells, cum, valid, new HashMap<>()), cells.get(0), "w", stamp, 0, null);
        var pushed = new PathMemory.Now<String>(new PathMemory.Cell(2, 60, 1), false, "w", () -> stamp, 1, () -> null);
        assertEquals(190, m.ask("G", pushed, LIM).answer().ticks, 1e-9);
    }

    @Test void aFailedMoveEndsThePrice() {
        walking();
        assertTrue(q.moveFailed(G, "left the diagonal's cells"));
        assertEquals(1, q.searchedAgain(PriceQueue.Cause.MOVE_FAILED));
        assertFalse(q.price(G, LIM).isDone());
        assertFalse(q.moveFailed(new GoalBlock(9, 64, 9), "x"), "nothing kept");
    }

    @Test void backBesideThePathEndsTheTimeOffIt() {
        walking();
        at(10, 0);
        ask();
        at(10, 5);
        assertTrue(q.price(G, LIM).isDone());
        at(12, 0);
        for (int i = 0; i < 30; i++) q.tick();
        at(12, 5);
        assertTrue(q.price(G, LIM).isDone(), "off it again: its own second starts");
        assertEquals(1, searches());
    }

    // ---- the walk's own route is its price ----

    private Path search(BetterBlockPos from, double[][] along) {
        SearchContext c = w.context().context();
        AStarPathFinder f = new AStarPathFinder(from, from.x, from.y, from.z, G, Favoring.none(), c);
        Path p = f.calculate(600_000, 600_000).getPath().orElseThrow();
        along[0] = PathBuild.along(f::nodeCost, p);
        return p;
    }

    @Test void theWalksOwnRouteIsItsPriceFromThenOn() {
        walking();
        at(10, 6);
        double[][] along = new double[1][];
        Path own = search(w.start, along);
        assertTrue(q.walked(G, own, along[0], w.stampNow()));
        var f = q.price(G, LIM);
        assertTrue(f.isDone());
        assertEquals(along[0][along[0].length - 1], f.join().ticks, 1e-9);
        assertEquals(w.start, q.offer(G).path().getSrc(), "and the next part walks it");
        w.body = new io.github.mojolowjo.entropybot.nav.rules.BodySnapshot(java.util.Collections.nCopies(9, net.minecraft.world.item.ItemStack.EMPTY),
                0, -1, -1, 0, 1f, 5, false, true, false);
        assertFalse(q.price(G, LIM).isDone(), "found while it could sprint: searched again now that it cannot");
    }

    @Test void aSearchStillRunningEndsWithTheWalksRoute() {
        w.hold = true;
        q.runningGoal(G);
        var f = q.price(G, LIM);
        double[][] along = new double[1][];
        Path own = search(A, along);
        assertTrue(q.walked(G, own, along[0], w.stampNow()));
        assertTrue(f.isDone());
        assertTrue(f.join().complete, String.valueOf(f.join()));
        w.runHeld();
        q.tick();
        assertEquals(0, q.pending());
    }

    @Test void aRouteNobodyPricedOrThatEndsShortIsNotKept() {
        double[][] along = new double[1][];
        Path own = search(A, along);
        assertFalse(q.walked(G, own, along[0], w.stampNow()), "nobody asked");
        q.runningGoal(G);
        assertFalse(q.walked(G, own.cutoff(5), java.util.Arrays.copyOf(along[0], 6), w.stampNow()), "a part of the way");
    }

    @Test void airThatNoLongerCoversTheRestIsAFreshSearch() {
        // a dive of 15 cells; the air left covers it at first, then not
        GridView g = GridView.flat().fill(-5, 60, -3, 22, 70, 3, Blocks.BEDROCK.defaultBlockState());
        g.fill(-3, 64, 0, 0, 65, 0, Blocks.AIR.defaultBlockState());
        g.fill(1, 64, 0, 15, 65, 0, Blocks.WATER.defaultBlockState());
        g.fill(16, 64, 0, 20, 65, 0, Blocks.AIR.defaultBlockState());
        FakePriceWorld wet = new FakePriceWorld(g, A);
        var cfg = io.github.mojolowjo.entropybot.nav.config.NavConfig.defaults();
        var m = cfg.moves();
        wet.config = cfg.withMoves(new io.github.mojolowjo.entropybot.nav.config.NavConfig.Moves(m.allowSprint(), m.allowParkour(), m.allowParkourPlace(), m.allowParkourAscend(),
                m.allowDiagonalDescend(), m.allowDiagonalAscend(), m.allowDownward(), m.allowJumpAtBuildLimit(), m.allowVines(), m.allowWalkOnBottomSlab(),
                m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(), m.allowWaterBucketFall(), m.maxFallHeightNoWater(), m.maxFallHeightBucket(),
                m.jumpPenalty(), m.walkOnWaterOnePenalty(), true, m.lavaCellCost(), m.strictLiquidCheck(), m.blocksToAvoid()));
        int[] air = {300};
        wet.maker = () -> {
            SearchContext c = new SearchContext(wet.config, wet.rules(), g, wet.body, null);
            c.air = AirBudget.of(air[0], 300, 0, 3);
            c.airLevels = 8;
            return c;
        };
        PriceQueue wq = new PriceQueue(wet, PriceConfig.defaults());
        GoalBlock far = new GoalBlock(18, 64, 0);
        wet.offBlocks = 3;
        wet.offTicks = 20;
        wq.runningGoal(far);
        var f = wq.price(far, LIM);
        for (int i = 0; i < 20 && !f.isDone(); i++) wq.tick();
        assertTrue(f.join().complete, String.valueOf(f.join()));
        wet.start = new BetterBlockPos(5, 64, 0);
        air[0] = 200;
        assertTrue(wq.price(far, LIM).join().complete, "enough for the 11 cells left");
        air[0] = 80;
        wq.price(far, LIM);
        assertEquals(1, wq.searchedAgain(PriceQueue.Cause.AIR), wq.countdownStatus());
    }
}
