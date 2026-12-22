/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Entropy Bot 2026-12-22 (off-baritone step 1b): GoalYLevel over a range of levels, for the dig down to a level
 */

package io.github.mojolowjo.entropybot.nav.search.goals;

/**
 * The feet on any level from minY to maxY, in any column: the dig down to a level lets the route pick its own way (its old
 * goal was one cell of the start's column, and a bot that had drifted on open cave cells spent 30 s getting back to it).
 * The heuristic is {@link GoalYLevel#calculate} to the nearest level. Pure (JUnit: GoalsTest). Loader notes: none.
 */
public final class GoalLevel implements Goal, HasGoalLevel {
    public final int minY, maxY;

    public GoalLevel(int minY, int maxY) {
        this.minY = Math.min(minY, maxY);
        this.maxY = Math.max(minY, maxY);
    }

    @Override
    public int goalY(int fromY) { return Math.max(minY, Math.min(maxY, fromY)); }

    @Override
    public boolean isInGoal(int x, int y, int z) { return y >= minY && y <= maxY; }

    @Override
    public double heuristic(int x, int y, int z) { return GoalYLevel.calculate(goalY(y), y); }

    @Override
    public boolean equals(Object o) { return o instanceof GoalLevel g && g.minY == minY && g.maxY == maxY; }

    @Override
    public int hashCode() { return 31 * minY + maxY; }

    @Override
    public String toString() { return minY == maxY ? "level y " + minY : "level y " + minY + ".." + maxY; }
}
