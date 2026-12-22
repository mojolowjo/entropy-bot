package io.github.mojolowjo.entropybot.nav.search.goals;

/**
 * A goal that is a level (or some levels) and no cell: {@link DigDownGoal} and {@link ClimbGoal} steer the search toward it
 * over the START's own column. Pure (JUnit: GoalsTest). Loader notes: none.
 */
public interface HasGoalLevel {
    /** The goal's level nearest to {@code fromY}. */
    int goalY(int fromY);
}
