package io.github.mojolowjo.entropybot.nav.drive;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.nav.search.Stop;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Front door F1: a trip a caller reads, and every failure of our nav as one log line (m0j 2026-11-28). */
class NavFailuresTest {
    private static Trip run() { return Trip.running("goto 10 64 0: route to 10 64 0", new int[]{0, 64, 0}, new int[]{10, 64, 0}, 0); }

    @Test void aTripRunsThenArrivesOrFails() {
        Trip t = run();
        assertTrue(t.running());
        Trip a = t.arrived(new int[]{10, 64, 0}, 120);
        assertEquals(Trip.State.ARRIVED, a.state());
        assertFalse(a.navFailure());
        Trip f = t.failed(Trip.Stage.NO_ROUTE, "no route (failure, 12 ms)", new int[]{0, 64, 0}, 0);
        assertEquals(Trip.State.FAILED, f.state());
        assertTrue(f.navFailure());
        assertFalse(t.failed(Trip.Stage.STOPPED, "replaced", new int[]{0, 64, 0}, 3).navFailure(), "stopped from outside is not our nav's failure");
    }

    @Test void everyFailureIsOneLineWithWhereAndWhy() {
        NavFailures n = new NavFailures();
        String line = n.ended(run().failed(Trip.Stage.MOVE_FAILED, "move 3 of 9 (ascend_east): no progress", new int[]{4, 65, 0}, 80), 1234L, "feet air, under stone, in water");
        assertNotNull(line);
        JsonObject o = JsonParser.parseString(line).getAsJsonObject();
        assertEquals("move failed", o.get("stage").getAsString());
        assertEquals("move 3 of 9 (ascend_east): no progress", o.get("why").getAsString());
        assertEquals(10, o.getAsJsonArray("to").get(0).getAsInt());
        assertEquals(65, o.getAsJsonArray("at").get(1).getAsInt());
        assertEquals("feet air, under stone, in water", o.get("ground").getAsString());
        assertEquals(1234L, o.get("ms").getAsLong());
    }

    @Test void arrivalsAndStopsAreCountedButNotLogged() {
        NavFailures n = new NavFailures();
        assertNull(n.ended(run().arrived(new int[]{10, 64, 0}, 100), 1, ""));
        assertNull(n.ended(run().failed(Trip.Stage.STOPPED, "aa nav stop", new int[]{3, 64, 0}, 5), 2, ""));
        assertNull(n.ended(run(), 3, ""), "a running trip is not counted");
        assertNotNull(n.ended(run().failed(Trip.Stage.NO_ROUTE, "no route", new int[]{0, 64, 0}, 0), 4, ""));
        assertNotNull(n.ended(run().failed(Trip.Stage.NO_ROUTE, "no route", new int[]{0, 64, 0}, 0), 5, ""));
        assertNotNull(n.ended(run().failed(Trip.Stage.GUARD, "the guard refuses to break 1, 64, 0", new int[]{0, 64, 0}, 9), 6, ""));
        assertEquals("trips 4, arrived 1, failed 3 (no route 2, guard 1)", n.status());
        assertEquals(3, n.failed());
    }

    /** Off-baritone step 1c: only "every way seen" from a cell that holds a body is "there is no way". */
    @Test void outOfTimeIsNotNoRoute() {
        assertEquals(Trip.Stage.NO_ROUTE, Trip.noWay(Stop.EXHAUSTED, true));
        assertEquals(Trip.Stage.OUT_OF_TIME, Trip.noWay(Stop.EXHAUSTED, false), "a start in the air");
        for (Stop s : new Stop[]{Stop.TIME, Stop.NODES, Stop.COST, Stop.CHUNKS}) assertEquals(Trip.Stage.OUT_OF_TIME, Trip.noWay(s, true), s.name());
        assertEquals("out of time", Trip.text(Trip.Stage.OUT_OF_TIME));
    }

    /** A level or the open sky has no cell: the line has no "to", the name says the goal. */
    @Test void aGoalWithNoCellIsLoggedByItsWords() {
        TripAsk down = new TripAsk(new GoalLevel(16, 16), null, true, true, null, 0, "dig down to y 16");
        assertEquals("dig down to y 16: route to level y 16", down.label());
        Trip t = Trip.running(down.label(), new int[]{0, 64, 0}, null, 0).searched(Stop.TIME, new int[]{0, 40, 0});
        String line = new NavFailures().ended(t.failed(Trip.Stage.OUT_OF_TIME, "ran out", new int[]{0, 64, 0}, 5), 1L, "");
        assertTrue(line.contains("level y 16"), line);
        assertTrue(line.contains("\"to\":[],"), line);
    }
}
