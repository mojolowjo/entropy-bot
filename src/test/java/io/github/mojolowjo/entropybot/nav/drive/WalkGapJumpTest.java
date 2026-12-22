package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * Front door, gap jumps (nav.parkour, m0j 2026-11-28): the walk config with parkour on (LiveRoute.config(true, true, ..),
 * what DriveLive.startTrip asks for) crosses floor gaps of 1 to 3 air cells (3 with a sprint: the fork's ParkourCost lands at
 * most 4 cells on, so 3 air between) and refuses 4; with parkour off (before) even a 1-cell gap has no route. A gap is 3 deep, the
 * floor beside it walled, so the only way over is a jump.
 */
class WalkGapJumpTest {
    @BeforeAll static void boot() { SimSearch.boot(); }

    static Path cross(int gap, boolean parkour) {
        return cross(gap, parkour, 4);
    }

    static Path cross(int gap, boolean parkour, int reach) {
        GridView g = GridView.flat();
        g.fill(-5, 64, -1, 20, 66, -1, Blocks.BARRIER.defaultBlockState());   // a closed 1-wide lane: no way round
        g.fill(-5, 64, 1, 20, 66, 1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 0, -5, 66, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(20, 64, 0, 20, 66, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(3, 61, 0, 2 + gap, 63, 0, Blocks.AIR.defaultBlockState());     // the gap, x 3 .. 2+gap, 3 deep
        g.fill(3, 60, 0, 2 + gap, 60, 0, Blocks.STONE.defaultBlockState());   // a floor down there it cannot climb out of
        NavConfig cfg = LiveRoute.config(parkour, false, false, false);
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), null);
        c.parkourReach = reach;
        Path p = new AStarPathFinder(new BetterBlockPos(0, 64, 0), 0, 64, 0, new GoalBlock(12, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        return p != null && p.steps().get(p.steps().size() - 1).dest().equals(new BetterBlockPos(12, 64, 0)) ? p : null;
    }

    @Test void walksJumpGapsOfOneToThree() {
        for (int gap = 1; gap <= 3; gap++) {
            Path p = cross(gap, true);
            assertNotNull(p, "gap " + gap + ": a jump over it");
            assertTrue(p.steps().stream().anyMatch(s -> s.move().name().startsWith("PARKOUR")), "gap " + gap + ": by a parkour move");
        }
    }

    @Test void fourIsTooFarAndParkourOffJumpsNothing() {
        assertNull(cross(4, true), "gap 4: refused (out of reach even with a sprint)");
        assertNull(cross(1, false), "parkour off (walks before nav.parkour): no route over a gap");
    }

    /** 4-block jumps (nav.longJump, m0j 2026-11-29): reach 5 crosses a 4-air gap by a parkour move; 5 air stays refused. */
    @Test void theLongJumpCrossesFourAndNotFive() {
        Path p = cross(4, true, 5);
        assertNotNull(p, "gap 4 with the long jump");
        assertTrue(p.steps().stream().anyMatch(s -> s.move().name().startsWith("PARKOUR") && Math.abs(s.dest().x - s.src().x) == 5), "one 5-cell jump");
        assertNull(cross(5, true, 5), "gap 5: out of reach");
    }

    /** 4-block jumps review 2: fewer than two run-up cells behind the start (a wall), no 4-air jump. */
    @Test void noRunUpNoLongJump() {
        GridView g = GridView.flat();
        g.fill(-5, 64, -1, 20, 66, -1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 1, 20, 66, 1, Blocks.BARRIER.defaultBlockState());
        g.fill(0, 64, 0, 0, 66, 0, Blocks.BARRIER.defaultBlockState());   // two cells behind the start: one run-up cell only
        g.fill(20, 64, 0, 20, 66, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(3, 61, 0, 6, 63, 0, Blocks.AIR.defaultBlockState());
        g.fill(3, 60, 0, 6, 60, 0, Blocks.STONE.defaultBlockState());
        NavConfig cfg = LiveRoute.config(true, false, false, false);
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), null);
        c.parkourReach = 5;
        Path p = new AStarPathFinder(new BetterBlockPos(2, 64, 0), 2, 64, 0, new GoalBlock(12, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        assertTrue(p == null || !p.steps().get(p.steps().size() - 1).dest().equals(new BetterBlockPos(12, 64, 0)), "no run-up: no jump");
    }

    /** 4-block jumps review 2: no 4-air jump from the search's own start (the bot may be standing there). */
    @Test void noLongJumpFromTheStart() {
        GridView g = GridView.flat();
        g.fill(-5, 64, -1, 20, 66, -1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 1, 20, 66, 1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 0, -5, 66, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(20, 64, 0, 20, 66, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(3, 61, 0, 6, 63, 0, Blocks.AIR.defaultBlockState());
        g.fill(3, 60, 0, 6, 60, 0, Blocks.STONE.defaultBlockState());
        NavConfig cfg = LiveRoute.config(true, false, false, false);
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), null);
        c.parkourReach = 5;
        c.startX = 2; c.startY = 64; c.startZ = 0;
        Path p = new AStarPathFinder(new BetterBlockPos(2, 64, 0), 2, 64, 0, new GoalBlock(12, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        assertTrue(p == null || !p.steps().get(p.steps().size() - 1).dest().equals(new BetterBlockPos(12, 64, 0)), "standing at the edge: no jump");
    }
}
