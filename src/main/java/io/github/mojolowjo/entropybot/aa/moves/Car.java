package io.github.mojolowjo.entropybot.aa.moves;

import java.util.List;

/**
 * Backbone step 2 ("AA is the driver, Baritone is the car"): what {@link Moves} asks Baritone for. One command at a
 * time; a new one replaces the last. Cells are {x, y, z}. The real one is {@link BaritoneCar}; tests use a fake.
 * Never throws (a failure is a FAILED status with its reason).
 */
public interface Car {
    enum State { RUNNING, DONE, FAILED }

    /**
     * lostControl: the end was another Baritone process taking control (the fork's typed end, never a text match);
     * cell: the cell the end is about as the fork reported it (null: none).
     */
    record Status(State state, String why, boolean lostControl, int[] cell) {
        public Status(State state, String why) { this(state, why, false, null); }
        public static Status running(String why) { return new Status(State.RUNNING, why); }
        public static Status done(String why) { return new Status(State.DONE, why); }
        /** DONE with the cell the fork worked on (placeNear: the cell it chose). */
        public static Status done(String why, int[] cell) { return new Status(State.DONE, why, false, cell); }
        public static Status failed(String why) { return new Status(State.FAILED, why); }
        public static Status failed(String why, int[] cell) { return new Status(State.FAILED, why, false, cell); }
        public static Status lost(String why) { return new Status(State.FAILED, why, true, null); }
    }

    /** GoalBlock {@code top} with allowPlace on and the bag's throwaway list (planks, cobble, dirt...): Baritone pillars. */
    void pillar(int[] top);

    /** The last command's state now. */
    Status status();

    /** Ends the last command; Baritone keeps holding the job (the danger hold) until {@link #release()}. */
    void stop(String why);

    /** Baritone back to the job. */
    void release();
}
