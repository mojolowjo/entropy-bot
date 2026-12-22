package io.github.mojolowjo.entropybot.engine;

import io.github.mojolowjo.entropybot.commands.GoalWalk;
import net.minecraft.client.player.LocalPlayer;

/**
 * Off-baritone step 7: the one walk of the asked-for hands (the fight's chase, the pillar's way up), driven by our nav like any
 * other. It is known by its label, so our nav can tell it from a walk that takes the body away from them
 * ({@code DriveLive.go}). Game thread only. Pure but {@link #start} (JUnit: OwnWalkTest).
 */
final class OwnWalk {
    /** What it needs of a walk: a {@link GoalWalk} in the game, a fake in the test. */
    interface Walk {
        GoalWalk.State state();
        /** Why it ended, or null while it runs or when it arrived. */
        String end();
        void cancel(String why);
    }

    private Walk walk;
    private String label;

    void start(LocalPlayer p, GoalWalk.Ask ask, String label) {
        start(label, () -> {
            GoalWalk w = GoalWalk.startOwn(p, ask, label);
            return new Walk() {
                @Override public GoalWalk.State state() { return w.state(); }
                @Override public String end() { return w.end() == null ? null : w.end().text(); }
                @Override public void cancel(String why) { w.cancel(why); }
            };
        });
    }

    /** The label is known before the walk starts: the start itself asks whose it is. */
    void start(String label, java.util.function.Supplier<Walk> by) {
        stop("replaced by " + label);
        this.label = label;
        walk = by.get();
    }

    boolean going() { return walk != null && walk.state() == GoalWalk.State.RUNNING; }

    /** Why the last walk ended, or null: it arrived, runs, or there is none. */
    String end() {
        if (walk == null) return null;
        walk.state();
        return walk.end();
    }

    /** A trip of this name is this walk. */
    boolean owns(String trip) { return trip != null && trip.equals(label); }

    /** Ends it; nothing when there is none. */
    void stop(String why) {
        Walk w = walk;
        walk = null;
        label = null;
        if (w != null) w.cancel(why);
    }
}
