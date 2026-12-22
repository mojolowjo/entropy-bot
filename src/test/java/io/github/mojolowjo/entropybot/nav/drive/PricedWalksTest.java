package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalGetToBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** todo 2: only a walk the planner was last told a price for counts as "priced, then no route", once per price. */
class PricedWalksTest {
    private static final Goal TABLE = new GoalGetToBlock(new BlockPos(-2, 72, -2)), OTHER = new GoalGetToBlock(new BlockPos(1, 2, 3));

    @Test void aLevelIsAWalkOfItsOwn() {
        PricedWalks w = new PricedWalks();
        w.answered(new GoalLevel(16, 16), 80, 0);
        assertNull(w.noRoute(new GoalLevel(12, 12), 10), "another level was not priced");
        assertEquals("no route on a priced walk (1 so far): to level y 16, priced 80 s, 10 ticks ago", w.noRoute(new GoalLevel(16, 16), 10));
    }

    @Test void aPricedWalkThatEndsNoRouteIsSaidOnce() {
        PricedWalks w = new PricedWalks();
        w.answered(TABLE, 41.4, 100);
        String line = w.noRoute(TABLE, 160);
        assertEquals("no route on a priced walk (1 so far): to -2 72 -2, priced 41 s, 60 ticks ago", line);
        assertNull(w.noRoute(TABLE, 170), "the same price is not counted twice");
        assertEquals("no route 2, on a priced walk 1", w.status());
    }

    @Test void aWalkNeverPricedOrLastToldNoPathDoesNotCount() {
        PricedWalks w = new PricedWalks();
        assertNull(w.noRoute(OTHER, 0));
        w.answered(OTHER, 10, 5);
        w.answered(OTHER, Double.NaN, 6);
        assertNull(w.noRoute(OTHER, 7));
        w.answered(OTHER, 10, 8);
        w.clear();
        assertNull(w.noRoute(OTHER, 9), "another level: its prices are gone");
    }
}
