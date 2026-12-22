package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.aa.judge.HazardCells;
import io.github.mojolowjo.entropybot.aa.judge.HeartLoss;
import io.github.mojolowjo.entropybot.nav.price.FakePriceWorld;
import io.github.mojolowjo.entropybot.nav.price.IPathCost;
import io.github.mojolowjo.entropybot.nav.price.IPricedPath;
import io.github.mojolowjo.entropybot.nav.price.PriceConfig;
import io.github.mojolowjo.entropybot.nav.price.PriceQueue;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest;
import io.github.mojolowjo.entropybot.nav.search.goals.ClimbGoal;
import io.github.mojolowjo.entropybot.nav.search.goals.DigDownGoal;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalComposite;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalGetToBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalNear;
import io.github.mojolowjo.entropybot.nav.search.goals.HasGoalPos;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.Scenario;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 2, "one context": the search that prices a walk and the search that walks it, both on {@link WalkRules}, give the
 * same cells and the same cost - over the sim's world library with full and low health, and by a hazard cell, a deep drop
 * and water. The clock is taken out of both (its budgets differ on purpose).
 */
class OneContextTest {
    static final IPricedPath.Limits LIM = new IPricedPath.Limits(6000, 1200, 16, 4);
    static final PriceConfig NO_CLOCK = new PriceConfig(600_000L, 600_000L, 0, 8, 64, 1, 20000, 40L, true);
    static BodySnapshot BODY;

    @BeforeAll static void boot() {
        SimSearch.boot();
        BODY = BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_SHOVEL), new ItemStack(Items.IRON_AXE));
    }

    @AfterEach void noHazards() { HazardCells.set(List.of()); }

    record Found(List<BetterBlockPos> cells, double cost) {}

    /** The walk's search as LiveRoute.plan runs it. */
    static Found walked(BlockView v, BetterBlockPos feet, Goal goal, float health) {
        SearchContext c = WalkRules.context(v, BODY, health, null, true, true, true, null);
        c.startX = feet.x;
        c.startY = feet.y;
        c.startZ = feet.z;
        Favoring f = Favoring.none();
        WalkRules.hazards(f);
        AStarPathFinder a = new AStarPathFinder(feet, feet.x, feet.y, feet.z, ClimbGoal.steer(goal, feet, c), f, c);
        Path p = a.calculate(600_000, 600_000).getPath().orElse(null);
        return p == null || !goal.isInGoal(p.getDest()) ? null : new Found(p.positions(), a.nodeCost(p.getDest()));
    }

    /** The price's search through the queue. */
    static Found priced(BlockView v, BetterBlockPos feet, Goal goal, float health) {
        FakePriceWorld w = new FakePriceWorld(v, feet);
        w.made = WalkRules.rules(true, true, true);
        w.maker = () -> WalkRules.context(v, BODY, health, null, true, true, true, null);
        w.favour = WalkRules::hazards;
        PriceQueue q = new PriceQueue(w, NO_CLOCK);
        CompletableFuture<IPathCost.Answer> f = q.price(goal, LIM);
        for (int i = 0; i < 50 && !f.isDone(); i++) q.tick();
        assertTrue(f.isDone(), "landed");
        IPathCost.Answer a = f.join();
        if (a.noPath) return null;
        List<BetterBlockPos> cells = new ArrayList<>();
        for (BlockPos c : a.path) cells.add(BetterBlockPos.from(c));
        return new Found(cells, a.ticks);
    }

    static Found same(String where, BlockView v, BetterBlockPos feet, Goal goal, float health) {
        Found w = walked(v, feet, goal, health), p = priced(v, feet, goal, health);
        assertEquals(w == null, p == null, where + ": one finds a way, the other none");
        if (w == null) return null;
        assertEquals(w.cells(), p.cells(), where);
        assertEquals(w.cost(), p.cost(), 1e-6, where);
        return w;
    }

    @Test void theLibrarysWalksArePricedAsTheyAreWalked() throws Exception {
        java.nio.file.Path dir = java.nio.file.Path.of(OneContextTest.class.getResource("/scenarios/worlds").toURI());
        List<java.nio.file.Path> files;
        try (var st = Files.list(dir)) { files = st.filter(f -> f.toString().endsWith(".json.gz")).sorted().toList(); }
        int found = 0;
        for (int i = 0; i < files.size(); i += 10) {
            Scenario s = Scenario.read(files.get(i));
            var view = new SearchMatchForkTest.ScenarioView(s);
            BetterBlockPos feet = new BetterBlockPos(s.feet[0], s.feet[1], s.feet[2]);
            int of = 0;
            for (var g : SearchMatchForkTest.goals(s, view, WalkRules.rules(true, true, true))) {
                if (!g.name().startsWith("block") || ++of > 3) continue;
                Goal by = new GoalGetToBlock(((HasGoalPos) g.ours()).getGoalPos());
                if (same(files.get(i).getFileName() + " " + g.name(), view, feet, by, of == 2 ? 9 : 20) != null) found++;
            }
        }
        assertTrue(found >= 20, "too few walks found to say much: " + found);
    }

    @Test void theDropCapByHealthIsInBoth() {
        // a bedrock plateau 3 high: the way down is the fall; the cap only bites under judge.keepHp + 1
        GridView v = new GridView(Blocks.BEDROCK.defaultBlockState(), 63, 40);
        v.fill(-3, 64, -3, 3, 66, 3, Blocks.BEDROCK.defaultBlockState());
        BetterBlockPos feet = new BetterBlockPos(0, 67, 0);
        Goal down = new GoalGetToBlock(new BlockPos(12, 64, 0));
        Found well = same("full health", v, feet, down, 20), hurt = same("low health", v, feet, down, 4);
        assertNotNull(well);
        assertTrue(hurt == null || hurt.cost() > well.cost(), "at low health the fall is not taken");
        var a = WalkRules.stamp(WalkRules.context(v, BODY, 20, null, true, true, true, null));
        assertNotEquals(a, WalkRules.stamp(WalkRules.context(v, BODY, 4, null, true, true, true, null)), "a price kept from full health is dropped");
    }

    @Test void aHazardCellIsInBoth() {
        GridView v = GridView.flat();
        BetterBlockPos feet = new BetterBlockPos(0, 64, 0);
        Goal g = new GoalGetToBlock(new BlockPos(12, 64, 0));
        Found straight = same("no hazard", v, feet, g, 20);
        HazardCells.set(List.of(new HeartLoss.Hazard(6, 64, 0, 1000)));
        Found round = same("a hazard on the line", v, feet, g, 20);
        assertTrue(round.cost() > straight.cost());
        assertTrue(round.cells().stream().noneMatch(c -> Math.abs(c.x - 6) <= 1 && Math.abs(c.z) <= 1), "round it: " + round.cells());
    }

    @Test void waterIsInBoth() {
        GridView v = GridView.flat();
        v.fill(4, 63, -20, 8, 63, 20, Blocks.WATER.defaultBlockState());
        assertNotNull(same("a canal", v, new BetterBlockPos(0, 64, 0), new GoalGetToBlock(new BlockPos(14, 64, 0)), 20));
    }

    @Test void anOfferIsTheKeptPathAndItsWholeCost() {
        GridView v = GridView.flat();
        BetterBlockPos feet = new BetterBlockPos(0, 64, 0);
        Goal g = new GoalGetToBlock(new BlockPos(12, 64, 0));
        FakePriceWorld w = new FakePriceWorld(v, feet);
        w.made = WalkRules.rules(true, true, true);
        w.maker = () -> WalkRules.context(v, BODY, 20, null, true, true, true, null);
        w.favour = WalkRules::hazards;
        PriceQueue q = new PriceQueue(w, NO_CLOCK);
        assertNull(q.offer(g).path(), "nothing priced yet");
        assertEquals(Double.POSITIVE_INFINITY, q.offer(g).whole());
        CompletableFuture<IPathCost.Answer> f = q.price(g, LIM);
        for (int i = 0; i < 50 && !f.isDone(); i++) q.tick();
        PriceQueue.Offer o = q.offer(g);
        assertNotNull(o.path(), o.why());
        assertEquals(feet, o.path().getSrc());
        assertEquals(f.join().ticks, o.whole(), 1e-6);
    }

    @Test void aNearWalkEndsAtItsFirstCellInReach() {
        GridView v = GridView.flat();
        BlockPos at = new BlockPos(20, 64, 0);
        Goal stand = new GoalGetToBlock(at), end = new GoalComposite(new GoalNear(at, 10), stand);
        SearchContext c = WalkRules.context(v, BODY, 20, null, true, true, true, null);
        Path p = new AStarPathFinder(new BetterBlockPos(0, 64, 0), 0, 64, 0, stand, Favoring.none(), c).calculate(600_000, 600_000).getPath().orElseThrow();
        Path cut = WalkRules.endAt(p, end);
        assertEquals(new BetterBlockPos(10, 64, 0), cut.getDest());
        assertSame(end, cut.getGoal(), "the pilot ends on the walk's own goal");
        assertEquals(p.getDest(), WalkRules.endAt(p, stand).getDest(), "a station's walk goes to the end");
        assertTrue(WalkRules.endAt(p, new GoalNear(new BlockPos(0, 64, 0), 1)).steps().isEmpty(), "in it at the start: no steps");
    }

    @Test void aSearchStartsWhereBaritonesDoes() {
        GridView v = GridView.flat();
        v.set(1, 63, 0, Blocks.AIR.defaultBlockState()).set(1, 62, 0, Blocks.AIR.defaultBlockState());
        BlockRules r = WalkRules.rules(true, true, true);
        assertEquals(new BetterBlockPos(0, 64, 0), WalkRules.start(r, v, body(0.5, 64, 0.5, true)));
        assertEquals(new BetterBlockPos(0, 64, 0), WalkRules.start(r, v, body(1.2, 64, 0.5, true)), "on the edge over a hole: the cell held");
        assertEquals(new BetterBlockPos(0, 64, 0), WalkRules.start(r, v, body(0.5, 65.1, 0.5, false)), "in a jump: the cell below");
    }

    static MoveDriver.Body body(double x, double y, double z, boolean ground) { return new MoveDriver.Body(x, y, z, 0, 0, 0, ground, false, 0, 0); }

    /** Off-baritone step 1b: a dig down 50 levels is found, priced and walked alike, and ends on the level in any column. */
    @Test void aDigDownToALevelIsInBoth() {
        Found f = same("50 levels down", GridView.flat(), new BetterBlockPos(0, 64, 0), new GoalLevel(14, 14), 20);
        assertNotNull(f);
        assertEquals(14, f.cells().get(f.cells().size() - 1).y);
        assertTrue(f.cells().size() < 80, "straight down, no wandering on the flat: " + f.cells().size() + " cells");
        assertTrue(DigDownGoal.of(new GoalLevel(14, 14), new BlockPos(0, 64, 0), WalkRules.context(GridView.flat(), BODY, 20, null, true, true, true, null)) instanceof DigDownGoal, "steered down");
        assertTrue(ClimbGoal.of(new GoalLevel(63, 63), new BlockPos(0, 14, 0), WalkRules.context(GridView.flat(), BODY, 20, null, true, true, true, null)) instanceof ClimbGoal, "steered up");
    }

    /** Step 1c: a price made with breaking and placing is not a walk's without them. */
    @Test void breakingAndPlacingAreInTheStamp() {
        java.util.Set<Object> stamps = new java.util.HashSet<>();
        for (boolean br : new boolean[]{true, false}) for (boolean pl : new boolean[]{true, false}) {
            SearchContext c = WalkRules.context(GridView.flat(), BODY, 20, null, true, br, pl, null);
            stamps.add(io.github.mojolowjo.entropybot.nav.price.PriceStamp.of(c, BODY, WalkRules.stamp(c)));
        }
        assertEquals(4, stamps.size());
    }
}
