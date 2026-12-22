package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.mojolowjo.entropybot.aa.moves.AirWatch.Act.*;
import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 3 (10-air.md Addendum 2): the air of a step no route of ours covers. */
class AirWatchTest {
    static final int[] HERE = {10, 50, 10};

    private static AirWatch.See see(boolean under, boolean ours, int air, int[] feet, long t) {
        return new AirWatch.See(under, ours, AirBudget.of(air, 300, 0, 3), feet, t);
    }

    @Test void inTheAirAndOnOurOwnWalkNothingIsAskedOrCut() {
        AirWatch w = new AirWatch();
        assertEquals(FINE, w.look(see(false, false, 5, HERE, 0)));
        assertEquals(FINE, w.look(see(true, true, 5, HERE, 10)));
        assertEquals(FINE, w.look(new AirWatch.See(true, false, null, HERE, 20)), "water breathing");
    }

    /** 50 ticks to the air, 60 kept back, 10 between two looks: up at 120 left, not at 121. */
    @Test void aStandUnderWaterAsksAtOnceAndGoesWhenTheWayUpAndTheReserveAreLeft() {
        AirWatch w = new AirWatch();
        assertEquals(ASK, w.look(see(true, false, 290, HERE, 0)));
        w.asked(HERE);
        assertEquals(FINE, w.look(see(true, false, 280, HERE, 10)), "the answer is on its way");
        w.answered(50);
        assertEquals(FINE, w.look(see(true, false, 121, HERE, 20)));
        assertEquals(GO, w.look(see(true, false, 120, HERE, 30)));
    }

    @Test void theWayIsAskedAgainOnlyTwoBlocksOn() {
        AirWatch w = new AirWatch();
        w.asked(HERE);
        w.answered(20);
        assertEquals(FINE, w.look(see(true, false, 250, new int[]{11, 50, 10}, 0)));
        assertEquals(ASK, w.look(see(true, false, 250, new int[]{12, 50, 10}, 10)));
    }

    /** Sonnet review 1: a sinking bot is two blocks on at every look and must still go in time. */
    @Test void aNewQuestionNeverHoldsTheWayUpBack() {
        AirWatch w = new AirWatch();
        assertEquals(ASK, w.look(see(true, false, 200, HERE, 0)));
        w.asked(HERE);
        assertEquals(GO, w.look(see(true, false, 140, new int[]{10, 40, 10}, 10)), "no answer yet, under half");
        w = new AirWatch();
        w.asked(HERE);
        w.answered(100);
        assertEquals(GO, w.look(see(true, false, 165, new int[]{10, 40, 10}, 10)), "by the last answer");
    }

    @Test void withNoAnswerItGoesAtHalfABreathAndOnlyOnce() {
        for (double answer : new double[]{Double.NaN, Double.POSITIVE_INFINITY}) {
            AirWatch w = new AirWatch();
            w.asked(HERE);
            w.answered(answer);
            assertEquals(FINE, w.look(see(true, false, 150, HERE, 0)));
            assertEquals(GO, w.look(see(true, false, 149, HERE, 10)));
            assertFalse(w.goes(HERE, 10));
            assertEquals(ASK, w.look(see(true, false, 140, HERE, 20)));
            w.asked(HERE);
            w.answered(answer);
            assertEquals(FINE, w.look(see(true, false, 130, HERE, 30)), "nothing new to go for");
            w.answered(20);
            assertEquals(GO, w.look(see(true, false, 80, HERE, 40)), "a way was found");
        }
    }

    @Test void cutAgainAtTheSamePlaceRightAfterAFullBreathIsALoop() {
        AirWatch w = new AirWatch();
        assertFalse(w.goes(HERE, 100));
        w.up(300);
        assertTrue(w.goes(new int[]{12, 48, 10}, 500), "10 s, 2 blocks");
        assertFalse(w.goes(HERE, 510), "it never got up in between");
        w.up(700);
        assertFalse(w.goes(HERE, 901), "more than 10 s of work");
        w.up(1000);
        assertFalse(w.goes(new int[]{14, 50, 10}, 1010), "another place");
    }

    /** Going up is a pause of the step: no failure, no strike, and the same step runs again after it. */
    @Test void theStepWaitsForTheBreathAndStartsAgain() {
        StepsTest.Fake h = new StepsTest.Fake();
        Steps s = new Steps(h);
        s.start("k", List.of(StepsTest.CUT, StepsTest.CRAFT), 0);
        s.tick(1);
        assertTrue(s.forAir("air"));
        assertEquals(List.of("paused: air"), h.cancelled);
        assertInstanceOf(Step.ToAir.class, s.stepNow());
        assertFalse(s.forAir("air"), "on its way up already");
        h.script.put(new Step.ToAir().text(), new java.util.ArrayList<>(List.of(Car.Status.running("taking a breath"), Car.Status.done("ok"))));
        for (int t = 2; t < 8; t++) s.tick(t);
        assertEquals(StepsTest.CUT, s.stepNow());
        assertNull(s.failedKey());
        assertEquals(List.of(StepsTest.CUT.text(), "up for air", StepsTest.CUT.text()), h.started);
        assertFalse(new Steps(h).forAir("air"), "nothing runs");
    }
}
