package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** todo 2: only a walk the planner was last told a price for counts as "priced, then no route", once per price. */
class PricedWalksTest {
    @Test void aPricedWalkThatEndsNoRouteIsSaidOnce() {
        PricedWalks w = new PricedWalks();
        w.answered(-2, 72, -2, 41.4, 100);
        String line = w.noRoute(-2, 72, -2, 160);
        assertEquals("no route on a priced walk (1 so far): to -2 72 -2, priced 41 s, 60 ticks ago", line);
        assertNull(w.noRoute(-2, 72, -2, 170), "the same price is not counted twice");
        assertEquals("no route 2, on a priced walk 1", w.status());
    }

    @Test void aWalkNeverPricedOrLastToldNoPathDoesNotCount() {
        PricedWalks w = new PricedWalks();
        assertNull(w.noRoute(1, 2, 3, 0));
        w.answered(1, 2, 3, 10, 5);
        w.answered(1, 2, 3, Double.NaN, 6);
        assertNull(w.noRoute(1, 2, 3, 7));
        w.answered(1, 2, 3, 10, 8);
        w.clear();
        assertNull(w.noRoute(1, 2, 3, 9), "another level: its prices are gone");
    }
}
