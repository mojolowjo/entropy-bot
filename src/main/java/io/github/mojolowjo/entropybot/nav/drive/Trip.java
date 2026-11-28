package io.github.mojolowjo.entropybot.nav.drive;

/**
 * Front door F1 (to-do/nav-front-door.md): one trip of our nav as a caller reads it. RUNNING while the pilot drives;
 * ARRIVED with the feet; FAILED with the stage (where in our nav it failed) and the reason. {@code from} / {@code to}
 * are the trip's start feet and goal cell, {@code at} the feet when it ended (null while running). Pure (JUnit:
 * TripTest, NavFailuresTest). Loader notes: none.
 */
public record Trip(State state, String name, int[] from, int[] to, int near, Stage stage, String why, int[] at, long ticks) {
    public enum State { RUNNING, ARRIVED, FAILED }

    /** Where it failed. STOPPED: stopped or replaced from outside, or let go for a pause, Baritone or a world change (not our nav's fault, not logged as a failure). */
    public enum Stage { NONE, NO_ROUTE, GAVE_UP, MOVE_FAILED, GUARD, WORLD_GONE, ERROR, STOPPED }

    static Trip running(String name, int[] from, int[] to, int near) {
        return new Trip(State.RUNNING, name, from, to, near, Stage.NONE, "", null, 0);
    }

    Trip arrived(int[] feet, long ticks) { return new Trip(State.ARRIVED, name, from, to, near, Stage.NONE, "", feet, ticks); }

    Trip failed(Stage st, String reason, int[] feet, long ticks) { return new Trip(State.FAILED, name, from, to, near, st, reason, feet, ticks); }

    public boolean running() { return state == State.RUNNING; }

    /** A failure of our nav (not one stopped from outside): these go to the failure log. */
    public boolean navFailure() { return state == State.FAILED && stage != Stage.STOPPED; }

    /** The stage as the log and status say it ("no route", "move failed"). */
    public static String text(Stage s) { return s.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '); }
}
