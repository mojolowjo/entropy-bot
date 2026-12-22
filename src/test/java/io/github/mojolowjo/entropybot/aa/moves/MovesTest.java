package io.github.mojolowjo.entropybot.aa.moves;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Backbone step 2: Moves' state machine on a fake Baritone. */
class MovesTest {

    /** Records the commands; the test sets the status. */
    static class FakeCar implements Car {
        final List<String> calls = new ArrayList<>();
        Status status = Status.running("driving");
        int[] top;

        @Override public void pillar(int[] top) { this.top = top; calls.add("pillar " + s(top)); }
        @Override public Status status() { return status; }
        @Override public void stop(String why) { calls.add("stop " + why); }
        @Override public void release() { calls.add("release"); }

        static String s(int[] c) { return c[0] + " " + c[1] + " " + c[2]; }
    }

    @Test
    void aWayStartedAfterALongIdleGetsTodaysClock() {
        // 0.39.s7 staged: a danger burrow "timed out after 40 s" on its first tick (the leg took the last tick a way ran)
        FakeCar car = new FakeCar();
        Moves m = new Moves(car);
        m.tick(100);
        m.clock(100_000);
        m.pillar(new int[]{1, 64, 1}, 3);
        assertEquals(Moves.Phase.RUNNING, m.tick(100_001));
    }

    @Test
    void aPillarIsOneCommandAndEndsOnTheCarsWord() {
        FakeCar car = new FakeCar();
        Moves m = new Moves(car);
        m.pillar(new int[]{1, 64, 1}, 3);
        assertEquals(List.of("pillar 1 67 1"), car.calls);
        assertEquals(Moves.Phase.RUNNING, m.tick(1));
        car.status = Car.Status.done("up");
        assertEquals(Moves.Phase.ARRIVED, m.tick(2));
        Moves f = new Moves(car);
        f.pillar(new int[]{1, 64, 1}, 3);
        car.status = Car.Status.failed("Baritone found no path (pillar)");
        assertEquals(Moves.Phase.FAILED, f.tick(3));
        assertEquals("gave up at pillar 3 up to 1 67 1: Baritone found no path (pillar)", f.why());
        assertEquals(Moves.Phase.FAILED, f.tick(4), "a failure stays failed");
    }

    @Test
    void aLegOverItsTimeFailsAndStopsTheCar() {
        FakeCar car = new FakeCar();
        Moves m = new Moves(car);
        m.tick(100);
        m.pillar(new int[]{1, 64, 1}, 3);
        assertEquals("1 67 1", FakeCar.s(car.top));
        assertEquals(Moves.Phase.RUNNING, m.tick(100 + Moves.pillarTicks()));
        assertEquals(Moves.Phase.FAILED, m.tick(101 + Moves.pillarTicks()));
        assertTrue(car.calls.contains("stop timed out"));
        assertTrue(m.why().contains("timed out after 15 s"), m.why());
    }

    @Test
    void noStatusOrAThrowIsAFailureNeverSilent() {
        Moves m = new Moves(new FakeCar() {
            @Override public Status status() { throw new IllegalStateException("boom"); }
        });
        m.pillar(new int[]{1, 64, 1}, 3);
        assertEquals(Moves.Phase.FAILED, m.tick(1));
        assertTrue(m.why().contains("boom"));
        FakeCar nul = new FakeCar();
        nul.status = null;
        Moves n = new Moves(nul);
        n.pillar(new int[]{1, 64, 1}, 3);
        assertEquals(Moves.Phase.FAILED, n.tick(1));
    }

    @Test
    void releaseHandsBaritoneBackAndGoesIdle() {
        FakeCar car = new FakeCar();
        Moves m = new Moves(car);
        m.pillar(new int[]{1, 64, 1}, 3);
        m.release();
        assertEquals(Moves.Phase.IDLE, m.phase());
        assertTrue(car.calls.contains("release"));
        assertTrue(car.calls.contains("stop released"));
    }

}
