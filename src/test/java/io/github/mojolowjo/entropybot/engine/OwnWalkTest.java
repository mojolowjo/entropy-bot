package io.github.mojolowjo.entropybot.engine;

import io.github.mojolowjo.entropybot.commands.GoalWalk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 7: the fight's and the pillar's walk, and what the pillar makes of its end. */
class OwnWalkTest {
    static final class Fake implements OwnWalk.Walk {
        GoalWalk.State state = GoalWalk.State.RUNNING;
        String end;
        final List<String> cancels = new ArrayList<>();

        @Override public GoalWalk.State state() { return state; }
        @Override public String end() { return end; }
        @Override public void cancel(String why) { cancels.add(why); }

        void ended(String why) { state = why == null ? GoalWalk.State.ARRIVED : GoalWalk.State.ENDED; end = why; }
    }

    private final OwnWalk walk = new OwnWalk();
    private final Fake a = new Fake();

    private String pillar(long ticks) { return DangerMoves.after(walk.going(), walk.end(), ticks, 300); }

    @Test void thePillarGoesOnThenIsUp() {
        walk.start("pillar up", () -> a);
        assertNull(pillar(300));
        a.ended(null);
        assertEquals("", pillar(301), "arrived is up, however long it took");
    }

    @Test void noWayUpAndAStopAreFailuresWithTheirReason() {
        walk.start("pillar up", () -> a);
        a.ended("no way (every way seen) at 1 64 1");
        assertEquals("no way (every way seen) at 1 64 1", pillar(5));
        a.ended("stopped (replaced by up to air) at 1 64 1");
        assertEquals("stopped (replaced by up to air) at 1 64 1", pillar(5), "a walk that was stopped never counts as up");
    }

    @Test void tooLongIsAFailure() {
        walk.start("pillar up", () -> a);
        assertEquals("timed out after 15 s", pillar(301));
    }

    @Test void itsOwnTripIsKnownFromTheStartOn() {
        walk.start("fight, to the cow", () -> {
            assertTrue(walk.owns("fight, to the cow"), "the start itself asks whose trip it is");
            return a;
        });
        assertFalse(walk.owns("up to air"));
        assertFalse(walk.owns(null));
        walk.stop("in reach");
        assertFalse(walk.owns("fight, to the cow"));
        assertFalse(walk.going());
        assertNull(walk.end());
        assertEquals(List.of("in reach"), a.cancels);
        walk.stop("again");
        assertEquals(1, a.cancels.size(), "nothing to stop twice");
    }

    @Test void aNewOneEndsTheLast() {
        Fake b = new Fake();
        walk.start("one", () -> a);
        walk.start("two", () -> b);
        assertEquals(List.of("replaced by two"), a.cancels);
        assertTrue(b.cancels.isEmpty());
        assertTrue(walk.owns("two") && walk.going());
    }
}
