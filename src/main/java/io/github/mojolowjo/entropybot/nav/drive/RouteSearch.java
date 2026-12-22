package io.github.mojolowjo.entropybot.nav.drive;

import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * One route search off the game thread (off-baritone step 1d: the walk's own search held the game thread for up to 1 s, 2002 ms
 * was seen): asked on the game thread, run on the executor, looked at once a tick ({@link #poll}). An answer is thrown away when
 * the trip or the world it was asked for is another one now, or when the feet have left the route's first cells; then it is
 * asked once more, and the second answer is taken as it is (the pilot goes back to a route it stands beside). Also counts the
 * waits. Game thread but the search itself. Pure (JUnit: RouteSearchTest, a hand-driven executor). Loader notes: none.
 */
final class RouteSearch<T> {
    /** What a poll found. */
    enum Look { NONE, WAITING, LANDED, ASK_AGAIN, ENDED, FAILED }

    private static final class Run<T> {
        final long trip, startNs;
        final Object world;
        final boolean again;
        final Runnable cancel;
        volatile T found;
        volatile Throwable error;
        volatile boolean done;

        Run(long trip, Object world, boolean again, Runnable cancel, long startNs) {
            this.trip = trip;
            this.world = world;
            this.again = again;
            this.cancel = cancel;
            this.startNs = startNs;
        }
    }

    private Run<T> run;
    private T landed;
    private String why = "";
    private int waits;
    private long totalMs, longestMs;

    boolean running() { return run != null; }

    /** Starts a search for trip {@code trip} in {@code world}; {@code again}: the first answer was thrown away. */
    void ask(long trip, Object world, boolean again, Supplier<T> search, Runnable cancel, Executor executor, long nowNs) {
        cancel();
        Run<T> r = new Run<>(trip, world, again, cancel, nowNs);
        run = r;
        executor.execute(() -> {
            try {
                r.found = search.get();
            } catch (Throwable e) {                                              // the trip ends as an error with it, never a silent wait
                r.error = e;
            }
            r.done = true;
        });
    }

    /** Stops the running search; its answer is dropped. */
    void cancel() {
        Run<T> r = run;
        run = null;
        if (r != null && !r.done && r.cancel != null) r.cancel.run();
    }

    /** Once a tick: {@code fits} - the feet are still where this answer starts. */
    Look poll(long trip, Object world, Predicate<T> fits, long nowNs) {
        Run<T> r = run;
        if (r == null) return Look.NONE;
        if (r.trip != trip || r.world != world) {
            cancel();
            why = r.world != world ? "the world changed" : "another trip started";
            return Look.ENDED;
        }
        if (!r.done) return Look.WAITING;
        run = null;
        long ms = Math.max(0, (nowNs - r.startNs) / 1_000_000);                   // structural: nanoseconds to milliseconds
        waits++;
        totalMs += ms;
        longestMs = Math.max(longestMs, ms);
        if (r.error != null) {
            why = String.valueOf(r.error);
            return Look.FAILED;
        }
        landed = r.found;
        return r.again || fits.test(r.found) ? Look.LANDED : Look.ASK_AGAIN;
    }

    T landed() { return landed; }

    /** Why it ended or failed. */
    String why() { return why; }

    /** "nav search waits: 12, total 3400 ms, longest 1010 ms". */
    String status() { return "nav search waits: " + waits + ", total " + totalMs + " ms, longest " + longestMs + " ms"; }
}
