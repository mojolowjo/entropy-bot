package io.github.mojolowjo.entropybot.commands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 2: when a walk's end drops the place it went to. */
class WalkTriesTest {
    private static final int[] HERE = {1, 2, 3}, THERE = {4, 2, 3};

    @Test void noWayDropsAtOnce() {
        assertEquals(WalkTries.Act.DROP, new WalkTries().ended(GoalWalk.Kind.NO_WAY, HERE));
        assertEquals(WalkTries.Act.DROP, new WalkTries().ended(GoalWalk.Kind.NOT_ALLOWED, HERE));
    }

    @Test void notKnownIsAskedOnceMoreFromTheSameFeet() {
        WalkTries t = new WalkTries();
        assertEquals(WalkTries.Act.AGAIN, t.ended(GoalWalk.Kind.NOT_KNOWN, HERE));
        assertEquals(WalkTries.Act.AGAIN, t.ended(GoalWalk.Kind.NOT_KNOWN, THERE), "it got somewhere: another search");
        assertEquals(WalkTries.Act.DROP, t.ended(GoalWalk.Kind.NOT_KNOWN, THERE));
    }

    @Test void aBrokenWalkIsTriedOnceMore() {
        WalkTries t = new WalkTries();
        assertEquals(WalkTries.Act.AGAIN, t.ended(GoalWalk.Kind.MOVE_FAILED, HERE));
        assertEquals(WalkTries.Act.DROP, t.ended(GoalWalk.Kind.GAVE_UP, THERE));
    }
}
