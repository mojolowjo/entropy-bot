package io.github.mojolowjo.entropybot.commands;

import baritone.api.pathing.calc.IPathCost;
import baritone.api.pathing.calc.IPricedPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalGetToBlock;
import baritone.api.pathing.goals.GoalXZ;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.nav.price.FakePriceWorld;
import io.github.mojolowjo.entropybot.nav.price.PriceConfig;
import io.github.mojolowjo.entropybot.nav.price.PriceQueue;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 2, the contract of the seam: our nav's pricing answers as the fork's IPricedPath does - the same words for the same
 * reasons, a price with its cells, "not known" for chunks not loaded and queued asks, and nothing kept over a new world.
 */
class NavPricedPathTest {
    static final IPricedPath.Limits LIM = new IPricedPath.Limits(6000, 1200, 16, 4, 1, 60, 600);
    static final Goal TABLE = new GoalGetToBlock(new BlockPos(20, 64, 0));

    @BeforeAll static void boot() { SimSearch.boot(); }

    static IPathCost.Answer landed(PriceQueue q, CompletableFuture<IPathCost.Answer> f) {
        for (int i = 0; i < 50 && !f.isDone(); i++) q.tick();
        assertTrue(f.isDone(), "the search landed");
        return f.join();
    }

    @Test void theReasonsAreTheForksWords() {
        assertEquals(IPricedPath.QUEUED, io.github.mojolowjo.entropybot.nav.price.IPricedPath.QUEUED);
        assertEquals(IPricedPath.RESEARCH_WAIT, io.github.mojolowjo.entropybot.nav.price.IPricedPath.RESEARCH_WAIT);
        assertEquals(IPricedPath.WITHDRAWN, io.github.mojolowjo.entropybot.nav.price.IPricedPath.WITHDRAWN);
        assertEquals(IPricedPath.REJOIN_FAILED, io.github.mojolowjo.entropybot.nav.price.IPricedPath.REJOIN_FAILED);
        assertEquals(IPricedPath.TIMED_OUT, io.github.mojolowjo.entropybot.nav.price.IPricedPath.TIMED_OUT);
        assertEquals(IPricedPath.NO_PROGRESS, io.github.mojolowjo.entropybot.nav.price.IPricedPath.NO_PROGRESS);
        assertEquals(IPathCost.Answer.CHUNKS, io.github.mojolowjo.entropybot.nav.price.IPathCost.Answer.CHUNKS);
        assertEquals(IPathCost.Answer.UNREACHABLE, io.github.mojolowjo.entropybot.nav.price.IPathCost.Answer.UNREACHABLE);
        assertEquals(IPathCost.Answer.BUDGET, io.github.mojolowjo.entropybot.nav.price.IPathCost.Answer.BUDGET);
        assertEquals(IPathCost.Answer.ERROR, io.github.mojolowjo.entropybot.nav.price.IPathCost.Answer.ERROR);
    }

    @Test void aPriceComesWithItsCellsAndTheKeptPathIsOffered() {
        FakePriceWorld w = new FakePriceWorld(GridView.flat(), new BetterBlockPos(0, 64, 0));
        PriceQueue q = new PriceQueue(w, PriceConfig.defaults());
        NavPricedPath p = new NavPricedPath(() -> q);
        IPathCost.Answer a = landed(q, p.price(TABLE, LIM));
        assertTrue(a.complete);
        assertFalse(a.noPath);
        assertTrue(TABLE.isInGoal(a.path.get(a.path.size() - 1)));
        assertEquals(a.path.size(), p.keptCells(TABLE).size());
        assertTrue(p.landingOf(TABLE) >= 0);
        // the walk takes the kept path from where the feet are on it, and is refused with the reason when they are off it
        w.start = new BetterBlockPos(5, 64, 0);
        var o = q.offer(NavPricedPath.goal(TABLE));
        assertNotNull(o.path(), o.why());
        assertEquals(w.start, o.path().getSrc());
        w.start = new BetterBlockPos(5, 64, 9);
        o = q.offer(NavPricedPath.goal(TABLE));
        assertNull(o.path());
        assertTrue(o.why().startsWith("left the path at 5 64 9"), o.why());
        assertFalse(p.walk(TABLE), "never Baritone's to walk");
    }

    @Test void chunksNotLoadedIsNotKnownNeverAPrice() {
        FakePriceWorld w = new FakePriceWorld(GridView.flat().liveWithin(16), new BetterBlockPos(0, 64, 0));
        PriceQueue q = new PriceQueue(w, PriceConfig.defaults());
        IPathCost.Answer a = new NavPricedPath(() -> q).price(new GoalGetToBlock(new BlockPos(40, 64, 0)), LIM).join();
        assertTrue(a.noPath);
        assertEquals(IPathCost.Answer.CHUNKS, a.reason);
        assertEquals(PathPrice.Kind.CHUNKS, PricedAnswers.noPath(a.reason, null, null, IPathCost.Answer.CHUNKS).kind());
    }

    @Test void aSealedCellIsUnreachableByAnExhaustedSearch() {
        GridView v = new GridView(Blocks.BEDROCK.defaultBlockState(), 63, 24);
        v.fill(8, 64, -2, 12, 68, 2, Blocks.BEDROCK.defaultBlockState());
        FakePriceWorld w = new FakePriceWorld(v, new BetterBlockPos(0, 64, 0));
        PriceQueue q = new PriceQueue(w, PriceConfig.defaults());
        NavPricedPath p = new NavPricedPath(() -> q);
        Goal in = new GoalBlock(new BlockPos(10, 65, 0));
        IPathCost.Answer a = landed(q, p.price(in, LIM));
        assertTrue(a.noPath);
        IPricedPath.SearchCalc c = p.lastCalc(in);
        assertNotNull(c);
        assertSame(in, c.goal());
        assertEquals(c.exhausted(), IPathCost.Answer.UNREACHABLE.equals(a.reason), a.reason + " / " + c.line());
    }

    @Test void aNewWorldDropsTheKeptAnswer() {
        FakePriceWorld w = new FakePriceWorld(GridView.flat(), new BetterBlockPos(0, 64, 0));
        PriceQueue q = new PriceQueue(w, PriceConfig.defaults());
        NavPricedPath p = new NavPricedPath(() -> q);
        landed(q, p.price(TABLE, LIM));
        assertTrue(p.price(TABLE, LIM).isDone(), "kept");
        w.world = "the nether";
        assertNull(q.offer(NavPricedPath.goal(TABLE)).path());
        assertFalse(p.price(TABLE, LIM).isDone(), "searched again");
    }

    @Test void onlyWalkGoalsArePriced() {
        assertThrows(IllegalArgumentException.class, () -> NavPricedPath.goal(new GoalXZ(1, 2)));
        assertNull(NavPricedPath.goal(null));
    }

    @Test void theSettingAndTheKeyDecideWhoPrices() {
        assertFalse(LivePathPrice.ours("tun:1,2,3"), "the tunnel's walk is Baritone's until it moves, whatever the setting");
    }
}
