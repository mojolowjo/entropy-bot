package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.nav.drive.Trip;
import io.github.mojolowjo.entropybot.nav.drive.TripAsk;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 1f: a step's walk to a goal - its hand-over from Baritone, its ends, and never another walk's result. */
class GoalWalkTest {
    /** A nav whose trips are set by hand; Baritone lets go after {@code busyTicks} looks of 50 ms. */
    static final class FakeCar implements GoalWalk.Car {
        int busyTicks, freed, stopped;
        long tripNo, ms;
        Trip trip;
        TripAsk asked;
        int[] feet = {0, 64, 0};

        @Override public String busy() {
            if (busyTicks <= 0) return null;
            busyTicks--;
            ms += 50;
            return "MineProcess";
        }
        @Override public void free() { freed++; }
        @Override public String start(TripAsk ask) { asked = ask; tripNo++; set(Trip.State.RUNNING, Trip.Stage.NONE, ""); return null; }
        @Override public long tripNo() { return tripNo; }
        @Override public Trip trip() { return trip; }
        @Override public int parts() { return 2; }
        @Override public void stop(String why) { stopped++; set(Trip.State.FAILED, Trip.Stage.STOPPED, why); }
        String held;
        @Override public String held() { return held; }
        @Override public java.util.List<int[]> route() { return java.util.List.of(new int[]{0, 63, 0}); }
        @Override public long ms() { return ms; }
        @Override public int[] feet() { return feet; }

        void set(Trip.State s, Trip.Stage stage, String why) { trip = new Trip(s, "trip " + tripNo, feet, null, 0, stage, why, feet, 10, null, null); }
    }

    private final FakeCar car = new FakeCar();

    private GoalWalk down() { return GoalWalk.start(car, GoalWalk.Ask.level(5, 31, 30), "dig down"); }

    @AfterEach void over() { GoalWalk.cancelRunning("the test is over"); }

    @Test void itRunsAndArrives() {
        GoalWalk w = down();
        assertEquals(GoalWalk.State.RUNNING, w.state());
        assertSame(w, GoalWalk.running());
        assertEquals(new GoalLevel(5, 31), car.asked.goal());
        assertEquals(new GoalLevel(30, 30), car.asked.stand(), "searched first with the goal its price has");
        car.set(Trip.State.ARRIVED, Trip.Stage.NONE, "");
        assertEquals(GoalWalk.State.ARRIVED, w.state());
        assertNull(w.end());
        assertNull(GoalWalk.running());
    }

    @Test void everyStageIsAnEndOfItsOwn() {
        Object[][] want = {{Trip.Stage.NO_ROUTE, GoalWalk.Kind.NO_WAY}, {Trip.Stage.OUT_OF_TIME, GoalWalk.Kind.NOT_KNOWN}, {Trip.Stage.MOVE_FAILED, GoalWalk.Kind.MOVE_FAILED},
                {Trip.Stage.GUARD, GoalWalk.Kind.NOT_ALLOWED}, {Trip.Stage.GAVE_UP, GoalWalk.Kind.GAVE_UP}, {Trip.Stage.STOPPED, GoalWalk.Kind.STOPPED},
                {Trip.Stage.WORLD_GONE, GoalWalk.Kind.WORLD_GONE}, {Trip.Stage.ERROR, GoalWalk.Kind.ERROR}};
        for (Object[] x : want) {
            GoalWalk w = down();
            car.set(Trip.State.FAILED, (Trip.Stage) x[0], "because");
            assertEquals(GoalWalk.State.ENDED, w.state());
            assertEquals(x[1], w.end().kind());
            assertTrue(w.end().text().contains("because"), w.end().text());
        }
    }

    @Test void itWaitsForBaritoneToLetGo() {
        for (int looks : new int[]{0, 5}) {
            car.busyTicks = looks;
            GoalWalk w = down();
            for (int i = 0; i < 10; i++) assertEquals(GoalWalk.State.RUNNING, w.state());
            assertFalse(w.waiting(), "started after " + looks);
            w.cancel("next");
        }
        assertEquals(1, car.freed, "asked to let go only when it drove");
        car.busyTicks = 50;
        GoalWalk w = down();
        assertTrue(w.waiting());
        for (int i = 0; i < 60 && w.state() == GoalWalk.State.RUNNING; i++) { }
        assertEquals(GoalWalk.Kind.ERROR, w.end().kind());
        assertTrue(w.end().why().contains("MineProcess"), w.end().why());
        assertEquals(2, car.tripNo, "no trip was started under it");
    }

    @Test void anotherTripIsNeverItsResult() {
        GoalWalk w = down();
        car.tripNo++;
        car.set(Trip.State.ARRIVED, Trip.Stage.NONE, "");
        assertEquals(GoalWalk.State.ENDED, w.state());
        assertEquals(GoalWalk.Kind.STOPPED, w.end().kind());
        assertTrue(w.end().why().startsWith("replaced by trip"), w.end().why());
    }

    @Test void aCancelStopsItsOwnTripOnly() {
        GoalWalk w = down();
        w.cancel("aa pause");
        assertEquals(1, car.stopped);
        assertEquals(GoalWalk.Kind.STOPPED, w.end().kind());
        assertEquals("aa pause", w.end().why());
        w.cancel("again");
        assertEquals("aa pause", w.end().why(), "over is over");
        GoalWalk x = down();
        car.tripNo++;
        x.cancel("step over");
        assertEquals(1, car.stopped, "another walk's trip is left alone");
    }

    @Test void aStoppedWalkNeverTakesTheBodyBack() {
        GoalWalk w = down();
        assertEquals(GoalWalk.Again.NOT_STOPPED, w.again());
        car.set(Trip.State.FAILED, Trip.Stage.STOPPED, "Baritone took the keys");
        car.held = "a danger move holds the bot";
        assertEquals(GoalWalk.Again.WAIT, w.again());
        assertTrue(w.waitText().contains("a danger move"), w.waitText());
        car.held = null;
        assertEquals(GoalWalk.Again.START, w.again());
        GoalWalk x = down();
        car.set(Trip.State.FAILED, Trip.Stage.STOPPED, "aa nav stop");
        assertEquals(GoalWalk.Again.OVER, x.again(), "the owner's word is final");
        GoalWalk y = down();
        car.set(Trip.State.FAILED, Trip.Stage.MOVE_FAILED, "fell");
        assertEquals(GoalWalk.Again.NOT_STOPPED, y.again(), "a failure is a failure");
    }

    /** 2g: a caller with nothing to decide: arrived, no way, cancelled, and stopped by another walk. */
    @Test void goingOnTakesAStoppedWalkUpAgain() {
        GoalWalk w = down();
        assertSame(w, w.goOn());
        assertTrue(w.going());
        car.held = "another walk drives";
        car.set(Trip.State.FAILED, Trip.Stage.STOPPED, "a pause");
        assertSame(w, w.goOn());
        assertTrue(w.going(), "it waits");
        car.held = null;
        GoalWalk again = w.goOn();
        assertNotSame(w, again);
        assertTrue(again.going() && again.ask() == w.ask());
        car.set(Trip.State.FAILED, Trip.Stage.NO_ROUTE, "every way seen");
        assertSame(again, again.goOn());
        assertFalse(again.going());
        assertNotNull(again.end());
        GoalWalk third = down();
        car.set(Trip.State.ARRIVED, Trip.Stage.NONE, "");
        assertFalse(third.goOn().going());
        assertNull(third.end());
        GoalWalk owner = down();
        car.set(Trip.State.FAILED, Trip.Stage.STOPPED, "aa nav stop");
        assertFalse(owner.goOn().going(), "the owner's stop is final");
    }

    @Test void aNewWalkEndsTheOneBefore() {
        GoalWalk w = down(), x = GoalWalk.start(car, GoalWalk.Ask.beside(new BlockPos(1, 2, 3)), "deposit");
        assertEquals(GoalWalk.Kind.STOPPED, w.end().kind());
        assertSame(x, GoalWalk.running());
    }

    @Test void noWorldNoWalk() {
        car.feet = null;
        GoalWalk w = down();
        assertEquals(GoalWalk.Kind.WORLD_GONE, w.end().kind());
        assertEquals(0, car.tripNo);
    }

    @Test void aLegsHandsAreItsOwn() {
        GoalWalk.start(car, GoalWalk.Ask.into(new BlockPos(1, 2, 3)).hands(false, true), "pillar");
        assertFalse(car.asked.breaks());
        assertTrue(car.asked.places());
    }

    /** Step 7: a job held by a fight lets go of its walk; the fight's own walk, started the same tick, goes on. */
    @Test void aJobThatLetsGoDoesNotEndTheFightsWalk() {
        GoalWalk w = GoalWalk.own(GoalWalk.start(car, GoalWalk.Ask.level(5, 31, 30), "fight, to the cow"));
        GoalWalk.cancelRunning("the step's walk is over");
        assertEquals(GoalWalk.State.RUNNING, w.state());
        w.cancel("in reach");
        assertEquals(GoalWalk.Kind.STOPPED, w.end().kind());
        GoalWalk d = down();
        GoalWalk.cancelRunning("the step's walk is over");
        assertEquals(GoalWalk.Kind.STOPPED, d.end().kind());
    }
}
