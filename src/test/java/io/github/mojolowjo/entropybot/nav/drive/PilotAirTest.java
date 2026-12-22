package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.Path;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 3: the pilot takes a breath before a dive, and gives up a route the air of now does not cover. */
class PilotAirTest {
    /** Six moves south; the third to the fifth end under water: 30 ticks of breath from there. */
    static class Fake implements Pilot.Air {
        double left = 100, max = 240;
        boolean breathes = true;
        @Override public double stretch(Path p, int i) { return i < 2 ? 0 : i > 5 ? 0 : (6 - i) * 10; }
        @Override public boolean fromAir(Path p, int i) { return i <= 2; }
        @Override public double now() { return left; }
        @Override public double toNone() { return left + 60; }
        @Override public boolean full() { return left >= max; }
        @Override public double fillTicks() { return (max - left) / 4; }
        @Override public boolean inWater() { return true; }
    }

    final FakeMoveWorld w = new FakeMoveWorld();
    final Fake air = new Fake();
    final Pilot p = new Pilot();

    private Pilot.Act tick(double z) { return p.tick(PilotTest.at(0.5, 64, z, true), w, false, false, true, s -> null); }

    private void start() {
        p.air(air);
        p.start(PilotTest.slowSouth(6), "t");
    }

    @Test void enoughAirIsNoStop() {
        start();
        for (double z = 0.5; z < 6; z += 0.1) assertTrue(tick(z).keys().contains(Keys.Key.FORWARD), "at " + z);
        assertEquals("t: arrived in 57 ticks, 5 moves", tick(6.5).ended());
    }

    @Test void itStaysInTheAirUntilTheDiveIsCovered() {
        air.left = 4;
        start();
        for (double z = 0.5; z < 1.95; z += 0.1) assertTrue(tick(z).keys().contains(Keys.Key.FORWARD), "at " + z);
        int waited = 0;
        while (tick(2.05).keys().equals(java.util.Set.of(Keys.Key.JUMP))) {     // up at the top of the water
            air.left += 4;
            waited++;
        }
        assertEquals(9, waited);                                              // 40 needed, 4 there, 4 more a tick
        for (double z = 2.1; z < 6; z += 0.1) assertTrue(tick(z).keys().contains(Keys.Key.FORWARD), "at " + z);
        String end = tick(6.5).ended();
        assertTrue(end.endsWith("5 moves, 1 breath taken on the way (9 ticks)"), end);
    }

    @Test void noBreathWhereTheRouteHasOneEndsTheRoute() {
        air.left = 4;
        start();
        for (double z = 0.5; z < 1.95; z += 0.1) tick(z);
        String end = null;
        for (int i = 0; i < 200 && end == null; i++) end = tick(2.05).ended();
        assertTrue(end != null && end.startsWith("t: air: no breath in 101 ticks at move 3"), end);
    }

    /** Sonnet review 4: a route that starts under water goes for the nearest air whatever is left; a new one would be the same. */
    @Test void aRouteFromUnderWaterIsNotGivenUpBeforeItsFirstAir() {
        p.air(new Fake() {
            { left = -55; }
            @Override public boolean fromAir(Path p, int i) { return i == 4; }
        });
        p.start(PilotTest.slowSouth(6), "t");
        for (double z = 0.5; z < 3; z += 0.1) assertTrue(tick(z).keys().contains(Keys.Key.FORWARD), "at " + z);
    }

    /** Under water with less than the way to the next air: planned again from here at once. The reserve may be used up for it. */
    @Test void underWaterTheReserveIsSpentButNotMore() {
        start();
        for (double z = 0.5; z < 3.4; z += 0.1) tick(z);
        air.left = 0;                                                         // 60 ticks to none, 20 to the air
        assertTrue(tick(4.5).keys().contains(Keys.Key.FORWARD));
        air.left = -45;                                                       // 15 to none
        String end = tick(5.5).ended();
        assertNull(end);                                                      // 10 are enough
        start();
        for (double z = 0.5; z < 2.4; z += 0.1) { air.left = 100; tick(z); }
        air.left = -35;
        end = tick(3.5).ended();
        assertEquals("t: air: the next air is 1.5 s away at move 4, 1.3 s left", end);
    }
}
