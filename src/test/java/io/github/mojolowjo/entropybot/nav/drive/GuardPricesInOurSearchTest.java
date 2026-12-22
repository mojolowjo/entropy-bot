package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.guard.BreakPolicy;
import io.github.mojolowjo.entropybot.guard.MoveRules;
import io.github.mojolowjo.entropybot.guard.Policy;
import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.CostAdvisor;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Front door F2: our route search with the guard's prices. {@code CostAdvisorHook.Ours} forwards to the hook's static
 * methods (moveMultiplier is {@link MoveRules#moveMultiplier}, a protected block's break is {@link BreakPolicy#pathProtect});
 * the hook itself links client classes JUnit lacks, so this advisor calls the same pure rules: it shows the rules steer
 * our A*, not the hook's forwarding (that is the cloud lane, tools/cloud/nav-keepout.sh). Before F2 our search had no
 * advisor and planned straight through both.
 */
class GuardPricesInOurSearchTest {
    static final String OW = "minecraft:overworld";
    static final Policy AREAS = Policy.parse("{\"areas\":["
            + "{\"name\":\"neighbour\",\"type\":\"keep-out\",\"x1\":8,\"z1\":-3,\"x2\":12,\"z2\":3},"
            + "{\"name\":\"garden\",\"type\":\"no-break\",\"x1\":30,\"z1\":-30,\"x2\":30,\"z2\":30}]}");
    static final BreakPolicy.Snapshot SNAP = BreakPolicy.Snapshot.of(AREAS, false);

    @BeforeAll static void boot() { SimSearch.boot(); }

    /** The pure rules CostAdvisorHook.Ours forwards to, for a bot that set out from {@code at}. */
    static CostAdvisor guard(int[] at) {
        return new CostAdvisor() {
            @Override public double breakMultiplier(int x, int y, int z, BlockState s, BlockView v) {
                BreakPolicy.Verdict vd = BreakPolicy.pathProtect(SNAP, OW, x, y, z);
                return vd.allowed() ? Double.NaN : vd.multiplier();
            }
            @Override public double placeCost(int x, int y, int z, BlockState s, BlockView v, double d) { return Double.NaN; }
            @Override public double moveMultiplier(int x, int y, int z) { return MoveRules.moveMultiplier(AREAS, OW, at, x, y, z, MoveRules.defaultDanger()); }
        };
    }

    static Path route(GridView g, NavConfig cfg, CostAdvisor a, int gx) {
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), a);
        return new AStarPathFinder(new BetterBlockPos(0, 64, 0), 0, 64, 0, new GoalBlock(gx, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
    }

    static boolean enters(Path p, int x0, int x1, int z0, int z1) {
        return p.steps().stream().anyMatch(s -> s.dest().x >= x0 && s.dest().x <= x1 && s.dest().z >= z0 && s.dest().z <= z1);
    }

    @Test void aWalkGoesRoundAKeepOutBox() {
        NavConfig walk = LiveRoute.config(false, false, false, false);
        GridView g = GridView.flat();
        Path bare = route(g, walk, null, 20);
        assertNotNull(bare);
        assertTrue(enters(bare, 8, 12, -3, 3), "control: with no advisor (before F2) the walk crosses the box");
        Path p = route(g, walk, guard(new int[]{0, 64, 0}), 20);
        assertNotNull(p, "a way round exists");
        assertEquals(new BetterBlockPos(20, 64, 0), p.steps().get(p.steps().size() - 1).dest());
        assertFalse(enters(p, 8, 12, -3, 3), "no feet cell inside the keep-out box");
    }

    @Test void aBotThatStartsInsideTheBoxMayWalkOut() {
        // MoveRules: the box the bot stands in is dear, not impassable, so it walks out by the shortest way
        GridView g = GridView.flat();
        NavConfig walk = LiveRoute.config(false, false, false, false);
        SearchContext c = new SearchContext(walk, new BlockRules(walk), g, BodySnapshot.bare(), guard(new int[]{10, 64, 0}));
        Path p = new AStarPathFinder(new BetterBlockPos(10, 64, 0), 10, 64, 0, new GoalBlock(20, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        assertNotNull(p, "a bot inside the keep-out still has a route out");
        assertEquals(new BetterBlockPos(20, 64, 0), p.steps().get(p.steps().size() - 1).dest());
    }

    @Test void aProtectedWallIsNotDugThroughWhenBreakingIsOn() {
        // breaking on (Baritone's walk default); a dirt wall x 30, z -40..40, y 64..120, in the no-break strip x 30 z -30..30
        NavConfig dig = LiveRoute.config(false, true, true, false);
        BlockState DIRT = Blocks.DIRT.defaultBlockState();   // cheap by hand, so the route digs rather than goes round
        GridView g = GridView.flat();
        g.fill(30, 64, -40, 30, 120, 40, DIRT);                   // too tall to climb, longer than the strip
        Path bare = route(g, dig, null, 40);
        assertNotNull(bare);

        
        assertTrue(bare.steps().stream().anyMatch(st -> st.dest().x == 30 && st.dest().y <= 120 && Math.abs(st.dest().z) <= 30),
                "control: with no advisor the route digs through the wall inside the strip");
        Path p = route(g, dig, guard(new int[]{0, 64, 0}), 40);
        assertNotNull(p, "it digs through the wall outside the strip instead");
        {
            // it never stands in a wall cell inside the strip, which would mean a refused break
            assertFalse(p.steps().stream().anyMatch(st -> st.dest().x == 30 && st.dest().y <= 120 && Math.abs(st.dest().z) <= 30),
                    "no feet cell dug through the protected part of the wall");
        }
    }
}
