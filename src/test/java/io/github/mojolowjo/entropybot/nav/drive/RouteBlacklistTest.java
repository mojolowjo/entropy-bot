package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.price.FakePriceWorld;
import io.github.mojolowjo.entropybot.nav.price.IPathCost;
import io.github.mojolowjo.entropybot.nav.price.IPricedPath;
import io.github.mojolowjo.entropybot.nav.price.PriceConfig;
import io.github.mojolowjo.entropybot.nav.price.PriceQueue;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 7b (coal and armor games 2026-12-16: the same approach to the same ore failed 149 and 122 times and the ore was given
 * up): a failed move costs more for that goal, a second time it is not taken, and other goals are not touched.
 */
class RouteBlacklistTest {
    private static final BetterBlockPos A = new BetterBlockPos(0, 64, 0);
    private static final GoalBlock G = new GoalBlock(12, 64, 0), OTHER = new GoalBlock(13, 64, 0);
    private static final RouteBlacklist.Limits LIM = new RouteBlacklist.Limits(4, 200, 6000);
    private static final IPricedPath.Limits ASK = new IPricedPath.Limits(6000, 1200, 16, 4);

    @BeforeAll static void boot() { SimSearch.boot(); }

    private final List<String> said = new ArrayList<>(), changed = new ArrayList<>();
    private final RouteBlacklist bad = new RouteBlacklist(said::add, (g, why) -> changed.add(g + ": " + why));
    private final GridView v = twoWays();

    /** Two halls from x 0 to x 13 in bedrock: straight along z 0, and a longer one along z 6. */
    private static GridView twoWays() {
        GridView g = GridView.flat().fill(-3, 60, -3, 17, 70, 10, Blocks.BEDROCK.defaultBlockState());
        var air = Blocks.AIR.defaultBlockState();
        g.fill(0, 64, 0, 13, 65, 0, air);
        g.fill(0, 64, 0, 0, 65, 6, air);
        g.fill(0, 64, 6, 12, 65, 6, air);
        g.fill(12, 64, 0, 12, 65, 6, air);
        return g;
    }

    private Path search(Goal goal) {
        Favoring f = Favoring.none();
        bad.price(goal, f);
        return new AStarPathFinder(A, A.x, A.y, A.z, goal, f, new FakePriceWorld(v, A).context().context()).calculate(600_000, 600_000).getPath().orElse(null);
    }

    private static boolean straight(Path p) { return p.positions().stream().noneMatch(c -> c.z > 1); }

    private static int at(Path p, int x) {
        for (int i = 0; i < p.steps().size(); i++) if (p.steps().get(i).src().x == x) return i;
        throw new AssertionError("no move from x " + x);
    }

    @Test void afterAFailureTheOtherWayIsTakenToThisGoalOnly() {
        Path p = search(G);
        assertTrue(straight(p));
        assertTrue(bad.failed(G, p, at(p, 5), "too slow", LIM, 0));
        Path round = search(G);
        assertFalse(straight(round), "the long hall costs less than 400 ticks more");
        assertEquals("route avoided 4 cells of 1 bad stretch", bad.goes(G, round));
        assertTrue(straight(search(OTHER)), "another goal goes straight on");
        assertNull(bad.goes(OTHER, p));
        assertEquals(1, changed.size());
        assertEquals(1, bad.fails(G));
        assertEquals(0, bad.fails(OTHER));
    }

    @Test void theOnlyWayIsTakenAgainOnceThenNot() {
        v.fill(0, 64, 3, 0, 65, 3, Blocks.BEDROCK.defaultBlockState());
        Path p = search(G);
        bad.failed(G, p, at(p, 5), "too slow", LIM, 0);
        Path again = search(G);
        assertTrue(again != null && straight(again) && G.isInGoal(again.getDest()), "dear, but the only way");
        assertTrue(bad.goes(G, again).startsWith("route still goes over"));
        assertFalse(bad.blocks(G));
        bad.failed(G, again, at(again, 5), "too slow", LIM, 10);
        assertTrue(bad.blocks(G));
        assertEquals(2, bad.fails(G));
        Path none = search(G);
        assertTrue(none == null || !G.isInGoal(none.getDest()), "no way round");
        assertTrue(said.get(said.size() - 1).contains("failed 2 times"), String.valueOf(said));
        assertTrue(OTHER.isInGoal(search(OTHER).getDest()), "the other goal still goes through");
    }

    @Test void theGoalsOwnCellIsNeverDear() {
        Path p = search(G);
        int last = p.steps().size() - 1;
        Step s = p.steps().get(last);
        bad.failed(G, p, last, "too slow", LIM, 0);
        Favoring f = Favoring.none();
        bad.price(G, f);
        assertEquals(200, f.extra(BetterBlockPos.longHash(s.src()), BetterBlockPos.longHash(s.dest())), 1e-9, "the move into it is");
        assertEquals(0, f.extra(BetterBlockPos.longHash(new BetterBlockPos(12, 64, 1)), BetterBlockPos.longHash(s.dest())), 1e-9, "from another side it is not");
    }

    @Test void itGoesByTimeByABlockNearAndWithTheOrder() {
        Path p = search(G);
        bad.failed(G, p, at(p, 5), "too slow", LIM, 100);
        bad.tick(6100, 6000);
        assertTrue(bad.has(G));
        bad.tick(6101, 6000);
        assertFalse(bad.has(G));
        assertEquals(0, bad.fails(G));
        assertTrue(said.get(said.size() - 1).contains("its time is up"));

        bad.failed(G, p, at(p, 5), "too slow", LIM, 7000);
        bad.blockChanged(5, 67, 0);
        assertTrue(bad.has(G), "3 above");
        bad.blockChanged(5, 66, 0);
        assertFalse(bad.has(G));
        assertEquals(1, bad.fails(G), "the count stays");

        bad.failed(G, p, at(p, 5), "too slow", LIM, 7001);
        bad.clear("a new order");
        assertFalse(bad.has(G));
        assertEquals(0, bad.fails(G));
        assertEquals(6, changed.size(), "each made and each gone drops the goal's kept price");
    }

    @Test void atMostSixtyFourAreKept() {
        Path p = search(G);
        for (int i = 0; i < 70; i++) bad.failed(new GoalBlock(i, 80, 0), p, 3, "x", LIM, i);
        assertFalse(bad.has(new GoalBlock(5, 80, 0)));
        assertTrue(bad.has(new GoalBlock(6, 80, 0)));
        assertTrue(bad.status().contains("bad stretches 64"), bad.status());
        assertTrue(bad.status().contains("more than one goal 69"), bad.status());
    }

    @Test void whatIsNotTheRoutesFault() {
        for (String s : List.of(Pilot.LET_GO + "5 ticks: the game paused", Pilot.PLUG + "at move 3: not dry", Pilot.AIR + "no breath", "move 4 became impossible: its cells changed",
                "move 4 (ascend 1 2 3 to 2 3 3) failed: needs a block placed at 2 2 3: the bag has no full block")) assertFalse(Pilot.routesFault(s), s);
        for (String s : List.of("too slow: 130 ticks on move 4 (traverse), its price 5", "off the route: 3.5 blocks from it at move 2 (feet at 1 2 3)",
                "move 4 (diagonal 1 2 3 to 2 2 4) failed: left the diagonal's cells", "steer (water) at move 3: no progress")) assertTrue(Pilot.routesFault(s), s);
    }

    /** The price goes the walk's way: dropped and searched again with the stretch dear, and never shared from a goal near by. */
    @Test void thePriceSeesTheSame() {
        FakePriceWorld w = new FakePriceWorld(v, A);
        PriceQueue[] q = new PriceQueue[1];
        RouteBlacklist b = new RouteBlacklist(said::add, (g, why) -> q[0].badStretch(g, why, !why.startsWith("gone")));
        w.bad = b::price;
        w.own = b::has;
        q[0] = new PriceQueue(w, PriceConfig.defaults());
        double before = price(q[0], G);
        Path p = search(G);
        q[0].runningGoal(G);
        assertTrue(b.failed(G, p, at(p, 5), "too slow", LIM, 0));
        double after = price(q[0], G);
        assertTrue(after > before + 10 && after < before + 200, before + " then " + after);
        assertTrue(w.said.stream().anyMatch(s -> s.contains("searched again: bad stretch: ")), String.valueOf(w.said));
        assertTrue(price(q[0], OTHER) < after, "the goal next to it is priced straight on");
        b.clear("a new order");
        assertTrue(price(q[0], G) < before + 5, "straight on again (the goal next to it may share its path)");
    }

    private static double price(PriceQueue q, Goal g) {
        var f = q.price(g, ASK);
        for (int i = 0; i < 60 && !f.isDone(); i++) q.tick();
        IPathCost.Answer a = f.join();
        if (!a.complete) {                                                   // the wait after a re-search
            for (int i = 0; i < 60; i++) q.tick();
            f = q.price(g, ASK);
            for (int i = 0; i < 60 && !f.isDone(); i++) q.tick();
            a = f.join();
        }
        assertTrue(a.complete, String.valueOf(a));
        return a.ticks;
    }

    @Test void aBlockThatChangedAheadIsSeen() {
        PriceQueue q = new PriceQueue(new FakePriceWorld(v, A), PriceConfig.defaults());
        Path p = search(G);
        var cells = q.watch(p);
        assertNull(q.changedAhead(cells, 3));
        v.set(2, 64, 0, Blocks.STONE.defaultBlockState());
        assertNull(q.changedAhead(cells, at(p, 5)), "behind");
        v.set(8, 64, 0, Blocks.STONE.defaultBlockState());
        assertNotNull(q.changedAhead(cells, at(p, 5)));
    }

    @Test void aRoutesOwnBreaksArePlanned() {
        v.set(8, 64, 0, Blocks.STONE.defaultBlockState()).set(8, 65, 0, Blocks.STONE.defaultBlockState());
        v.fill(0, 64, 3, 0, 65, 3, Blocks.BEDROCK.defaultBlockState());
        var cells = new PriceQueue(new FakePriceWorld(v, A), PriceConfig.defaults()).planned(search(G));
        assertEquals(java.util.Set.of(new io.github.mojolowjo.entropybot.nav.price.PathMemory.Cell(8, 64, 0), new io.github.mojolowjo.entropybot.nav.price.PathMemory.Cell(8, 65, 0)), cells);
    }
}
