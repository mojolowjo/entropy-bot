package io.github.mojolowjo.entropybot.nav.search.goals;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 1b: the goals with no one cell. */
class GoalsTest {
    @Test void aLevelIsAnyColumnOfIt() {
        GoalLevel g = new GoalLevel(5, 31);
        assertTrue(g.isInGoal(0, 5, 0));
        assertTrue(g.isInGoal(400, 31, -7));
        assertFalse(g.isInGoal(0, 32, 0));
        assertEquals(31, g.goalY(62), "from above: its nearest level");
        assertEquals(5, g.goalY(-60));
        assertEquals(0, g.heuristic(9, 12, 9), 1e-9);
        assertEquals(new GoalYLevel(31).heuristic(0, 62, 0), g.heuristic(0, 62, 0), 1e-9);
    }

    @Test void theSameLevelsAreTheSameGoal() {
        assertEquals(new GoalLevel(16, 16), new GoalLevel(16, 16));
        assertEquals(new GoalLevel(16, 16).hashCode(), new GoalLevel(16, 16).hashCode());
        assertNotEquals(new GoalLevel(16, 16), new GoalLevel(15, 16));
    }
}
