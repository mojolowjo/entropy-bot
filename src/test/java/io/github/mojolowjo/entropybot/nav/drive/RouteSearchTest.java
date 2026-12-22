package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 1d: the walk's search off the game thread, run by hand here. */
class RouteSearchTest {
    private static final long MS = 1_000_000;
    private final ArrayDeque<Runnable> queued = new ArrayDeque<>();
    private final RouteSearch<String> search = new RouteSearch<>();
    private final Object world = new Object();
    private boolean cancelled;

    private void ask(long trip, boolean again, String answer) { search.ask(trip, world, again, () -> answer, () -> cancelled = true, queued::add, 0); }

    @Test void itWaitsThenLands() {
        ask(1, false, "route");
        assertTrue(search.running());
        assertEquals(RouteSearch.Look.WAITING, search.poll(1, world, x -> true, 50 * MS));
        queued.remove().run();
        assertEquals(RouteSearch.Look.LANDED, search.poll(1, world, x -> true, 700 * MS));
        assertEquals("route", search.landed());
        assertFalse(search.running());
        assertEquals("nav search waits: 1, total 700 ms, longest 700 ms", search.status());
        assertEquals(RouteSearch.Look.NONE, search.poll(1, world, x -> true, 800 * MS));
    }

    @Test void feetThatMovedAskOnceMore() {
        ask(1, false, "from the old feet");
        queued.remove().run();
        assertEquals(RouteSearch.Look.ASK_AGAIN, search.poll(1, world, x -> false, 0));
        ask(1, true, "from the new");
        queued.remove().run();
        assertEquals(RouteSearch.Look.LANDED, search.poll(1, world, x -> false, 0), "the second answer is taken");
    }

    @Test void anotherTripOrWorldThrowsItAway() {
        ask(1, false, "route");
        queued.remove().run();
        assertEquals(RouteSearch.Look.ENDED, search.poll(2, world, x -> true, 0));
        assertEquals("another trip started", search.why());
        ask(3, false, "route");
        assertEquals(RouteSearch.Look.ENDED, search.poll(3, new Object(), x -> true, 0));
        assertEquals("the world changed", search.why());
        assertTrue(cancelled, "the running search was told to stop");
    }

    @Test void aCancelledSearchNeverLands() {
        ask(1, false, "route");
        search.cancel();
        assertTrue(cancelled);
        assertFalse(search.running());
        queued.remove().run();
        assertEquals(RouteSearch.Look.NONE, search.poll(1, world, x -> true, 0));
    }

    @Test void aSearchThatThrowsSaysSo() {
        search.ask(1, world, false, () -> { throw new IllegalStateException("bad view"); }, null, queued::add, 0);
        queued.remove().run();
        assertEquals(RouteSearch.Look.FAILED, search.poll(1, world, x -> true, 0));
        assertTrue(search.why().contains("bad view"), search.why());
    }
}
