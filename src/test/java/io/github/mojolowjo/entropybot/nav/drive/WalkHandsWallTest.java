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

/** No Baritone (m0j 2026-11-29, nav.hands): a walk with hands digs through a 3-high stone wall, even empty-handed. */
class WalkHandsWallTest {
    @BeforeAll static void boot() { SimSearch.boot(); }

    static Path wall(boolean walkOnly) {
        GridView g = GridView.flat();
        g.fill(-5, 64, -1, 20, 70, -1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 1, 20, 70, 1, Blocks.BARRIER.defaultBlockState());
        g.fill(-5, 64, 0, -5, 70, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(20, 64, 0, 20, 70, 0, Blocks.BARRIER.defaultBlockState());
        g.fill(8, 64, 0, 8, 66, 0, Blocks.STONE.defaultBlockState());          // the wall, 3 high
        NavConfig cfg = LiveRoute.config(true, !walkOnly, !walkOnly, false);
        SearchContext c = new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.bare(), null);
        Path p = new AStarPathFinder(new BetterBlockPos(0, 64, 0), 0, 64, 0, new GoalBlock(12, 64, 0), Favoring.none(), c)
                .calculate(600_000, 600_000).getPath().orElse(null);
        return p != null && p.steps().get(p.steps().size() - 1).dest().equals(new BetterBlockPos(12, 64, 0)) ? p : null;
    }

    @Test
    void handsDigThroughTheWall() {
        assertNull(wall(true), "walk only: no route");
        assertNotNull(wall(false), "with hands: through the wall");
    }
}
