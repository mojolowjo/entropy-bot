package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.cost.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.moves.MoveCatalog;
import io.github.mojolowjo.entropybot.nav.moves.MoveShape;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.SimSearch;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Diagonal jumps (m0j 2026-11-29: "a diagonal length of 2. And up one"): from 0 64 0 to 2 64 2 over the corner cell
 * 1 _ 1, whose floor is gone; the cells beside the line keep no floor either, so no plain step gets there.
 */
class DiagJumpTest {
    @BeforeAll static void boot() { SimSearch.boot(); }

    /** A floor pillar at the start and at the landing in a pit 3 deep; everything else around is air down to y 60. */
    static GridView pits(int landY) {
        GridView g = GridView.flat();
        g.fill(-3, 61, -3, 6, 63, 6, Blocks.AIR.defaultBlockState());
        g.fill(-3, 60, -3, 6, 60, 6, Blocks.STONE.defaultBlockState());
        g.fill(0, 61, 0, 0, 63, 0, Blocks.STONE.defaultBlockState());          // the start's column, feet at 64
        g.fill(2, 61, 2, 2, landY - 1, 2, Blocks.STONE.defaultBlockState());   // the landing's column, feet at landY
        return g;
    }

    static SearchContext ctx(GridView g, boolean diag) {
        NavConfig cfg = LiveRoute.config(true, false, false, false);
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), null);
        c.diagJump = diag;
        return c;
    }

    static MutableMoveResult apply(SearchContext c) {
        MutableMoveResult r = new MutableMoveResult();
        r.reset();
        MoveCatalog.PARKOUR_DIAG_SOUTHEAST.apply(c, 0, 64, 0, r);
        return r;
    }

    @Test
    void levelJumpOverTheCorner() {
        MutableMoveResult r = apply(ctx(pits(64), true));
        assertTrue(r.cost < ActionCosts.COST_INF);
        assertEquals(new BetterBlockPos(2, 64, 2), new BetterBlockPos(r.x, r.y, r.z));
    }

    @Test
    void upOne() {
        MutableMoveResult r = apply(ctx(pits(65), true));
        assertTrue(r.cost < ActionCosts.COST_INF);
        assertEquals(new BetterBlockPos(2, 65, 2), new BetterBlockPos(r.x, r.y, r.z));
    }

    @Test
    void refusedWhenOffOrBlockedOrTooHigh() {
        assertEquals(ActionCosts.COST_INF, apply(ctx(pits(64), false)).cost, "nav.diagJump off");
        GridView side = pits(64);
        side.fill(1, 65, 0, 1, 65, 0, Blocks.STONE.defaultBlockState());          // a block at head height beside the line
        assertEquals(ActionCosts.COST_INF, apply(ctx(side, true)).cost, "the body clips the side cell");
        assertEquals(ActionCosts.COST_INF, apply(ctx(pits(66), true)).cost, "two up: too high");
        GridView floor = pits(64);
        floor.fill(1, 63, 1, 1, 63, 1, Blocks.STONE.defaultBlockState());         // the corner has a floor: just step
        assertEquals(ActionCosts.COST_INF, apply(ctx(floor, true)).cost, "a floor in the corner");
    }

    @Test
    void theSearchUsesItAndTheShapeHoldsTheSweep() {
        SearchContext c = ctx(pits(64), true);
        Path p = new AStarPathFinder(new BetterBlockPos(0, 64, 0), 0, 64, 0, new GoalBlock(2, 64, 2), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        assertNotNull(p);
        assertEquals(1, p.steps().size());
        Step s = p.steps().get(0);
        assertEquals(MoveCatalog.PARKOUR_DIAG_SOUTHEAST, s.move());
        MoveShape sh = MoveShape.of(s.move(), s.src(), s.dest());
        assertTrue(sh.breaks().isEmpty());
        assertNull(sh.place());
        assertTrue(sh.valid().contains(new BetterBlockPos(1, 64, 1)) && sh.valid().contains(new BetterBlockPos(1, 64, 0)));
        assertTrue(MoveDriver.of(s) instanceof MoveDriver.DiagJump);
    }

    @Test
    void theDriverJumpsOffTheStartAndKeepsItsHeadingOverTheLanding() {
        MoveDriver d = MoveDriver.of(new Step(new BetterBlockPos(0, 64, 0), new BetterBlockPos(2, 64, 2), MoveCatalog.PARKOUR_DIAG_SOUTHEAST, 12));
        FakeMoveWorld w = new FakeMoveWorld();
        FakeHands h = new FakeHands();
        MoveDriver.MoveAct a = d.tick(MoveDriverHandsTest.at(0.5, 64, 0.5), w, h);
        assertTrue(a.keys().contains(Keys.Key.SPRINT) && !a.keys().contains(Keys.Key.JUMP), "on the start: run");
        assertFalse(d.tick(MoveDriverHandsTest.at(0.1, 64, 0.1), w, h).keys().contains(Keys.Key.JUMP), "landed at the near corner: run first");
        assertTrue(d.tick(MoveDriverHandsTest.at(0.85, 64, 0.85), w, h).keys().contains(Keys.Key.JUMP), "past the centre: jump");
        MoveDriver.MoveAct air = d.tick(MoveDriverHandsTest.at(2.8, 64.6, 2.8, false, -45f, 0f), w, h);
        assertEquals(-45f, air.yaw(), 1e-3, "past the landing's centre: still south-east");
        assertTrue(air.keys().isEmpty(), "over the landing in the air: let go, drag stops it");
        assertTrue(d.tick(MoveDriverHandsTest.at(1.0, 64.4, 1.0, false, -45f, 0f), w, h).keys().contains(Keys.Key.FORWARD), "just after take-off: keep pushing");
        assertTrue(d.tick(MoveDriverHandsTest.at(1.5, 64.9, 1.5, false, -45f, 0f), w, h).keys().isEmpty(), "a level jump lets go early: drift lands it");
        MoveDriver.MoveAct back = d.tick(MoveDriverHandsTest.at(3.2, 64, 3.2), w, h);
        assertTrue(back.keys().contains(Keys.Key.FORWARD) && !back.keys().contains(Keys.Key.JUMP), "landed just past the cell: step back, no jump");
        assertEquals(MoveDriver.Status.SUCCESS, d.tick(MoveDriverHandsTest.at(2.5, 64, 2.5), w, h).status());
        assertTrue(d.tick(MoveDriverHandsTest.at(1.5, 63.4, 1.5, false, 0f, 0f), w, h).why().startsWith("fell short"));
    }
}
