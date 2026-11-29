package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** aa nav show (m0j 2026-11-29): what the ghosts tried is kept for the drawing, and nothing while it is off. */
class SimShowTest {
    @AfterEach void off() { SimShow.set(false); }

    @Test
    void offKeepsNothing() {
        SimShow.set(false);
        SimShow.tryStart();
        SimShow.tryPoint("forward", 1, 2, 3, false);
        SimShow.publishTest("forward");
        SimShow.routeStart(new int[]{0, 64, 0});
        assertNull(SimShow.test);
        assertNull(SimShow.route);
    }

    @Test
    void aTestKeepsEachTryWithTheHeldChoiceAndFades() {
        SimShow.set(true);
        SimShow.tryStart();
        SimShow.tryPoint("forward", 0, 64, 0.2, false);
        SimShow.tryPoint("forward", 0, 64, 0.4, false);
        SimShow.tryStart();
        SimShow.tryPoint("back", 0, 64, -0.2, true);
        SimShow.tryStart();                                                    // a try cut before its first step: left out
        SimShow.publishTest("forward");
        SimShow.Test t = SimShow.test;
        assertEquals(2, t.tries().size());
        assertEquals("forward", t.tries().get(0).name());
        assertEquals(2, t.tries().get(0).size());
        assertEquals(0.4, t.tries().get(0).points()[5], 1e-9);
        assertTrue(t.tries().get(1).hurt());
        assertEquals("forward", t.held());
        assertArrayEquals(new float[]{0.2f, 1f, 0.2f}, SimShowRender.colour(t.tries().get(0), t.held()));
        assertArrayEquals(new float[]{1f, 0.2f, 0.2f}, SimShowRender.colour(t.tries().get(1), t.held()));
        SimShow.publishTest("forward");                                        // no new tries: the last test stays
        assertSame(t, SimShow.test);
        for (int i = 0; i <= SimShow.STEER_KEEP; i++) SimShow.tick();
        assertNull(SimShow.test, "faded once the steerer stopped testing");
    }

    @Test
    void theRoutePartKeepsItsFlightAndVerdict() {
        SimShow.set(true);
        SimShow.routeStart(new int[]{0, 64, 0, 1, 64, 0});
        SimShow.routePoint(0.5, 64, 0.5);
        SimShow.routePoint(0.7, 64, 0.5);
        SimShow.routeFlush();
        assertEquals(6, SimShow.route.flight().length);
        SimShow.routePoint(0.9, 64, 0.5);
        SimShow.routeVerdict("refuse: fell", true);
        assertEquals(9, SimShow.route.flight().length, "the verdict carries the whole flight");
        assertTrue(SimShow.route.refused());
        SimShow.routeVerdict("pass", false);
        assertEquals("refuse: fell", SimShow.route.verdict(), "the first verdict stands");
        SimShow.routeStart(new int[]{1, 64, 0});
        assertEquals(0, SimShow.route.flight().length, "a new part starts empty");
    }
}
