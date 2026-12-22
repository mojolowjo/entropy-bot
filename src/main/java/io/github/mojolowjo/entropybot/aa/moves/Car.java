package io.github.mojolowjo.entropybot.aa.moves;

/**
 * How a command of the step's hands stands: running, done or failed, with its reason. The word is from when Baritone was "the
 * car"; nothing drives through it any more (off-baritone step 7). Pure. Loader notes: none.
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
}
