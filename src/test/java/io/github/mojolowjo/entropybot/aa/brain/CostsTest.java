package io.github.mojolowjo.entropybot.aa.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** aa-costs items 2-7: the hard-wired rules as costs and values (pure scoring). */
class CostsTest {
    @Test
    void huntTravelShrinksWithUrgency() {
        assertEquals(1, Costs.foodUrgency(6, 20), 1e-9);
        assertEquals(1, Costs.foodUrgency(18, 9), 1e-9, "low health is urgent too");
        assertEquals(0.05, Costs.foodUrgency(20, 20), 1e-9);
        assertEquals(60, Costs.huntTravel(30, 6, 20), 1e-9, "urgent: just there and back");
        assertTrue(Costs.huntTravel(30, 16, 20) > 3 * Costs.huntTravel(30, 6, 20), "fed: the trip is dear");
        assertTrue(Costs.huntTerms(30, 6, 20).contains("urgency 1.0"));
    }

    @Test
    void sprintWeighsHungerAgainstTime() {
        assertFalse(Costs.sprint(true, false, 5, 30, 1).conserve(), "a food source known: sprint");
        assertTrue(Costs.sprint(true, true, 0, 30, 1).conserve(), "no source, empty bag: walk");
        assertFalse(Costs.sprint(true, true, 25, 30, 1).conserve(), "no source, the bag nearly covers it: sprint");
        assertTrue(Costs.sprint(true, true, 18, 30, 2).conserve(), "measured drain twice the hand rate tips it");
        assertFalse(Costs.sprint(false, true, 0, 30, 1).conserve(), "no drain (creative/peaceful)");
        assertTrue(Costs.sprint(true, true, 0, 30, 1).terms().endsWith("walk"));
    }

    @Test
    void toolSmootherHoldsADropOnly() {
        Costs.ToolSmoother s = new Costs.ToolSmoother();
        assertEquals(2, s.update(2, 0));
        assertEquals(2, s.update(0, 100), "a craft flicker");
        assertEquals(2, s.update(2, 500));
        assertEquals(2, s.update(0, 1000));
        assertEquals(0, s.update(0, 1000 + Costs.ToolSmoother.holdMs()), "held: real");
        assertEquals(3, s.update(3, 6000), "a rise counts at once");
    }

}
