package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.nav.price.FakePriceWorld;
import io.github.mojolowjo.entropybot.nav.price.IPathCost;
import io.github.mojolowjo.entropybot.nav.price.IPricedPath;
import io.github.mojolowjo.entropybot.nav.price.PriceQueue;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Breath;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.PathCalculationResult;
import io.github.mojolowjo.entropybot.nav.search.Stop;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalAir;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Off-baritone step 3 (m0j 2026-12-16, to-do 10): the route search counts air. A cell of water is 9.1 ticks, a full breath
 * past its reserve 240, so about 26 cells. Worlds are cut into solid bedrock, so there is one way and no digging.
 */
class AirRouteTest {
    static final AirBudget FULL = AirBudget.of(300, 300, 0, 3);
    static final int N = 100;
    static BlockState WATER, AIR, ROCK;
    static BodySnapshot BODY;

    @BeforeAll static void boot() {
        SimSearch.boot();
        WATER = Blocks.WATER.defaultBlockState();
        AIR = Blocks.AIR.defaultBlockState();
        ROCK = Blocks.BEDROCK.defaultBlockState();
        BODY = new BodySnapshot(java.util.Collections.nCopies(9, net.minecraft.world.item.ItemStack.EMPTY), 0, -1, -1, 0, 0f, 20, false, true, false);   // no depth strider: 9.1 ticks a cell
    }

    @AfterEach void reset() { Tuning.reset(); }

    /** Bedrock to y 80; a room with air at x -3..0 and one at x len+1..len+3, a 1-wide 2-high way under water between them, feet at y 64. */
    static GridView tunnel(int len) {
        GridView g = new GridView(ROCK, 80, N);
        g.fill(-3, 64, 0, 0, 65, 0, AIR);
        g.fill(1, 64, 0, len, 65, 0, WATER);
        g.fill(len + 1, 64, 0, len + 3, 65, 0, AIR);
        return g;
    }

    static SearchContext context(GridView g, AirBudget air) { return WalkRules.context(g, BODY, 20, null, true, true, true, air); }

    record Answer(AStarPathFinder f, PathCalculationResult r, Path path, SearchContext c) {
        boolean there(Goal g) { return path != null && g.isInGoal(path.getDest()); }
    }

    static Answer search(SearchContext c, BetterBlockPos from, Goal goal) {
        AStarPathFinder f = new AStarPathFinder(from, from.x, from.y, from.z, goal, Favoring.none(), c);
        PathCalculationResult r = f.calculate(600_000, 600_000);
        assertNull(r.failure(), String.valueOf(r.failure()));
        return new Answer(f, r, r.getPath().orElse(null), c);
    }

    static final BetterBlockPos HOME = new BetterBlockPos(0, 64, 0);

    @Test void aShortWayUnderWaterIsTheSameRouteWithAndWithoutTheCount() {
        Goal goal = new GoalBlock(11, 64, 0);
        Answer on = search(context(tunnel(10), FULL), HOME, goal), off = search(context(tunnel(10), null), HOME, goal);
        assertTrue(on.there(goal));
        assertEquals(off.path().positions(), on.path().positions());
        assertEquals(off.f().nodeCost(off.path().getDest()), on.f().nodeCost(on.path().getDest()), 1e-9);
        assertNull(Breath.unfit(on.c(), on.path(), 0));
    }

    @Test void aLongWayUnderWaterIsNoRouteAndSaysTheStretchAndTheBudget() {
        Goal goal = new GoalBlock(61, 64, 0);
        assertTrue(search(context(tunnel(60), null), HOME, goal).there(goal), "it is there without the count");
        Answer a = search(context(tunnel(60), FULL), HOME, goal);
        assertFalse(a.there(goal));
        assertEquals(Stop.EXHAUSTED, a.r().stop());
        assertTrue(a.f().airWhy().matches("no route within the air budget: over 12\\.\\d s under water without air, budget 12\\.0 s"), a.f().airWhy());
        assertTrue(a.path() == null || !Breath.under(a.c().bsi, a.path().getDest().x, a.path().getDest().y, a.path().getDest().z), "no half way that ends under water");
    }

    /** 44 cells with a 1-cell air pocket over cell 22: each half fits (22 x 9.1 = 200), the bot fills up in the pocket. */
    @Test void aPocketHalfwayMakesTheRouteAndTheWaitIsInItsPrice() {
        GridView g = tunnel(44);
        g.set(22, 66, 0, AIR);
        Goal goal = new GoalBlock(45, 64, 0);
        Answer a = search(context(g, FULL), HOME, goal);
        assertTrue(a.there(goal), a.f().airWhy());
        assertTrue(a.path().positions().contains(new BetterBlockPos(22, 65, 0)), "through the pocket: " + a.path().positions());
        assertNull(Breath.unfit(a.c(), a.path(), 0));
        double moves = a.path().ticksRemainingFrom(0), price = a.f().nodeCost(a.path().getDest());
        assertTrue(price > moves + 30 && price < moves + 60, "the wait for a breath is priced: " + price + " against " + moves);
        assertTrue(a.path().positions().stream().filter(new BetterBlockPos(22, 64, 0)::equals).count() >= 1);
    }

    /**
     * The bucket case: a pool room is reached by a short way that starts from a small breath and by a longer one past an air
     * pocket. The short one arrives first, with too little left to go on.
     */
    @Test void theDearerWayInWithMoreAirIsUsedWhenTheCheapOneCannotGoOn() {
        GridView g = new GridView(ROCK, 80, N);
        g.fill(-3, 64, 0, 0, 65, 0, AIR);
        g.fill(1, 64, 0, 40, 65, 0, WATER);                                  // straight: 16 cells to the junction, 24 more: 40 x 9.1 is too long
        g.fill(41, 64, 0, 43, 65, 0, AIR);
        g.fill(0, 64, 1, 0, 65, 6, AIR);                                     // the way round: dry, then in at the junction from the side
        g.fill(0, 64, 6, 16, 65, 6, AIR);
        g.fill(16, 64, 1, 16, 65, 5, WATER);
        Goal goal = new GoalBlock(41, 64, 0);
        // a breath of 300 past the reserve: 6 + 24 cells = 273 fit, 40 do not
        Answer a = search(context(g, AirBudget.of(360, 360, 0, 3)), HOME, goal);
        assertTrue(a.there(goal), a.f().airWhy());
        assertTrue(a.path().positions().contains(new BetterBlockPos(16, 64, 3)), "round by the side: " + a.path().positions());
        assertNull(Breath.unfit(a.c(), a.path(), 0));
    }

    /** Open water over a floor at y 63: feet at y 64, {@code deep} cells of water, air above. */
    static GridView sea(int deep) {
        GridView g = new GridView(ROCK, 63, N);
        g.fill(1, 64, -6, 12, 63 + deep, 6, WATER);
        g.fill(-6, 64, -6, 0, 63 + deep - 1, 6, ROCK);                       // the shore, one under the top
        return g;
    }

    @Test void aGoalOnTheSeaFloorNeedsAirForTheWorkAndTheWayBack() {
        SearchContext near = context(sea(5), FULL);
        near.airWork = 80;                                                   // 4 s
        Goal floor = new GoalBlock(6, 64, 0);
        BetterBlockPos shore = new BetterBlockPos(0, 68, 0);
        Answer a = search(near, shore, floor);
        assertTrue(a.there(floor), a.f().airWhy());
        assertNull(Breath.unfit(near, a.path(), 80));

        SearchContext deep = context(sea(30), FULL);
        deep.airWork = 400;                                                  // 20 s
        Answer b = search(deep, new BetterBlockPos(0, 93, 0), floor);
        assertFalse(b.there(floor));
        assertEquals(Stop.EXHAUSTED, b.r().stop(), "known at once");
        assertEquals(0, b.f().nodesOpened(), "without searching the whole sea");
        assertTrue(b.f().airWhy().startsWith("no route within the air budget: the goal"), b.f().airWhy());
        assertTrue(b.f().airWhy().endsWith("budget 12.0 s"), b.f().airWhy());
    }

    /** Low on air in the open: the bot stays in the air for a breath, then dives; and from under water it goes up first. */
    @Test void littleAirIsFilledUpBeforeADiveAndFetchedFirstFromUnderWater() {
        AirBudget low = AirBudget.of(70, 300, 0, 3);
        Goal goal = new GoalBlock(11, 64, 0);
        Answer dry = search(context(tunnel(10), low), HOME, goal);
        assertTrue(dry.there(goal), dry.f().airWhy());
        assertTrue(dry.f().nodeCost(dry.path().getDest()) > dry.path().ticksRemainingFrom(0) + 50, "the wait is priced");
        GridView sea = sea(6);
        Answer wet = search(context(sea, low), new BetterBlockPos(3, 65, 0), new GoalBlock(11, 64, 0));
        assertTrue(wet.there(new GoalBlock(11, 64, 0)), wet.f().airWhy());
        assertTrue(wet.path().positions().stream().anyMatch(p -> !Breath.under(sea, p.x, p.y, p.z)), "up for air first: " + wet.path().positions());
    }

    // ---- the price ----

    /** Addendum 2: to the nearest air, whatever is left: the pocket 6 cells away, not the room 13 cells back. A wall that holds water back stays shut, as on every walk: opening it floods the pocket. */
    @Test void theNearestAirIsAGoalOfTheSearch() {
        GridView g = tunnel(30);
        g.set(24, 66, 0, AIR);
        GoalAir air = new GoalAir((x, y, z) -> Breath.under(g, x, y - 1, z));
        Answer a = search(context(g, null), new BetterBlockPos(18, 64, 0), air);
        assertEquals(new BetterBlockPos(24, 65, 0), a.path().getDest());

        GridView shut = new GridView(ROCK, 80, N);
        shut.fill(1, 64, 0, 5, 65, 0, WATER);
        shut.fill(6, 64, 0, 6, 65, 0, Blocks.DIRT.defaultBlockState());
        shut.fill(7, 64, 0, 9, 65, 0, AIR);
        GoalAir behind = new GoalAir((x, y, z) -> Breath.under(shut, x, y - 1, z));
        Answer b = search(context(shut, null), new BetterBlockPos(1, 64, 0), behind);
        assertFalse(b.there(behind));
        assertEquals(Stop.EXHAUSTED, b.r().stop(), "no air in reach is known, not a time limit");
    }

    static final IPricedPath.Limits LIM = new IPricedPath.Limits(6000, 1200, 16, 4);

    static PriceQueue queue(FakePriceWorld w, GridView g, AirBudget[] air) {
        w.made = WalkRules.rules(true, true, true);
        w.maker = () -> context(g, air[0]);
        w.favour = f -> {};
        return new PriceQueue(w, OneContextTest.NO_CLOCK);
    }

    static IPathCost.Answer price(PriceQueue q, Goal goal) {
        CompletableFuture<IPathCost.Answer> f = q.price(goal, LIM);
        for (int i = 0; i < 200 && !f.isDone(); i++) q.tick();
        assertTrue(f.isDone(), "landed");
        return f.join();
    }

    @Test void thePriceAndTheWalkAgreeAndARefusalSaysAirToThePlanner() {
        for (int len : new int[]{10, 26, 27, 60}) {
            GridView g = tunnel(len);
            Goal goal = new GoalBlock(len + 1, 64, 0);
            IPathCost.Answer a = price(queue(new FakePriceWorld(g, HOME), g, new AirBudget[]{FULL}), goal);
            Answer walk = search(context(g, FULL), HOME, goal);
            assertEquals(walk.there(goal), !a.noPath, "tunnel of " + len);
            if (a.noPath) assertTrue(a.reason.startsWith(AStarPathFinder.NO_AIR), a.reason);
            else assertEquals(walk.f().nodeCost(walk.path().getDest()), a.ticks, 1e-6);
        }
    }

    /** Addendum 1, point 2: a kept path stays kept while the bot swims, and is walked again only when the air of now covers it. */
    @Test void aKeptPathIsOfferedOnlyWhenTheAirOfNowCoversIt() {
        GridView g = tunnel(20);
        FakePriceWorld w = new FakePriceWorld(g, HOME);
        AirBudget[] air = {FULL};
        PriceQueue q = queue(w, g, air);
        Goal goal = new GoalBlock(21, 64, 0);
        assertFalse(price(q, goal).noPath);
        assertNotNull(q.offer(goal).path());
        w.start = new BetterBlockPos(6, 64, 0);                             // 15 cells to go: 136 ticks
        air[0] = AirBudget.of(200, 300, 0, 3);
        assertNotNull(q.offer(goal).path(), q.offer(goal).why());
        air[0] = AirBudget.of(120, 300, 0, 3);
        assertNull(q.offer(goal).path());
        assertTrue(q.offer(goal).why().startsWith("the air left does not cover the kept path"), q.offer(goal).why());
        var plain = WalkRules.stamp(context(g, FULL));
        assertEquals(plain, WalkRules.stamp(context(g, AirBudget.of(20, 300, 0, 3))), "the air left drops no price");
        assertNotEquals(plain, WalkRules.stamp(context(g, AirBudget.of(300, 300, 1, 3))), "another helmet does");
        assertNotEquals(plain, WalkRules.stamp(context(g, null)), "and water breathing");
    }
}
