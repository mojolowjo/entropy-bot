package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.Stop;

/**
 * Front door F1 (to-do/nav-front-door.md): one trip of our nav as a caller reads it. RUNNING while the pilot drives;
 * ARRIVED with the feet; FAILED with the stage (where in our nav it failed) and the reason. {@code from} / {@code to}
 * are the trip's start feet and goal cell (null: a goal that is no cell - a level, the open sky; the name says it), {@code at} the feet when it ended (null while running). Pure (JUnit:
 * TripTest, NavFailuresTest). Loader notes: none.
 */
public record Trip(State state, String name, int[] from, int[] to, int near, Stage stage, String why, int[] at, long ticks, Stop stop, int[] best) {
    public enum State { RUNNING, ARRIVED, FAILED }

    /** Where it failed. NO_ROUTE: the search saw every way there is, a fact; OUT_OF_TIME: it ran out before that, not known ({@link #noWay}). STOPPED: stopped or replaced from outside, or let go for a pause, Baritone or a world change (not our nav's fault, not logged as a failure). */
    public enum Stage { NONE, NO_ROUTE, OUT_OF_TIME, GAVE_UP, MOVE_FAILED, GUARD, WORLD_GONE, ERROR, STOPPED }

    static Trip running(String name, int[] from, int[] to, int near) {
        return new Trip(State.RUNNING, name, from, to, near, Stage.NONE, "", null, 0, null, null);
    }

    Trip arrived(int[] feet, long ticks) { return new Trip(State.ARRIVED, name, from, to, near, Stage.NONE, "", feet, ticks, stop, best); }

    Trip failed(Stage st, String reason, int[] feet, long ticks) { return new Trip(State.FAILED, name, from, to, near, st, reason, feet, ticks, stop, best); }

    /** Off-baritone step 1c: why the last search stopped and the best cell it reached (null: none). */
    Trip searched(Stop why, int[] cell) { return new Trip(state, name, from, to, near, stage, this.why, at, ticks, why, cell); }

    /**
     * Off-baritone step 1c: what "nothing to walk" means. Every way seen from a cell that holds a body: there is no way. A clock,
     * a node or cost budget, chunks not loaded, or a start in the air: not known.
     */
    static Stage noWay(Stop stop, boolean startHolds) { return stop == Stop.EXHAUSTED && startHolds ? Stage.NO_ROUTE : Stage.OUT_OF_TIME; }

    public boolean running() { return state == State.RUNNING; }

    /** A failure of our nav (not one stopped from outside): these go to the failure log. */
    public boolean navFailure() { return state == State.FAILED && stage != Stage.STOPPED; }

    /** The stage as the log and status say it ("no route", "move failed"). */
    public static String text(Stage s) { return s.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '); }
}
