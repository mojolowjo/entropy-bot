package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Front door F3: the walks line of aa nav status counts our walks and each failed walk by our nav's stage. */
class FrontDoorTest {
    @Test void countsWalksAndEachFailure() {
        FrontDoor d = new FrontDoor();
        assertEquals("walks: our nav 0, failed 0", d.status());
        d.ours(); d.ours();
        d.refused("no route"); d.refused("gave up"); d.refused("no route"); d.refused(null);
        assertEquals("walks: our nav 2, failed 4 (gave up 1, no route 2, unknown 1)", d.status());
    }

    /** todo 8, Review 1: a route found with other hands than the pricing's never becomes the kept path, nor is that path walked. */
    @Test void onlyATripWithThePricingsHandsSharesItsPath() {
        for (boolean hands : new boolean[]{true, false})
            for (boolean breaks : new boolean[]{true, false})
                for (boolean places : new boolean[]{true, false})
                    assertEquals(breaks == hands && places == hands,
                            new TripAsk(new io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock(1, 2, 3), null, breaks, places, null, 0, null).pricedWith(hands));
    }
}
