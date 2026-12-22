package io.github.mojolowjo.entropybot.aa.moves;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.function.Consumer;

/**
 * The owner's pillar as a short list of legs, each one {@link Car} command with its own time limit. {@link #tick}
 * follows the car: a leg done starts the next, the last done = ARRIVED, a leg failed or timed out = FAILED with "gave up
 * at &lt;leg&gt;: &lt;the car's reason&gt;". Decides nothing. Pure (JUnit: MovesTest, a fake car). Never throws. Loader
 * notes: none.
 */
public final class Moves {
    public enum Phase { IDLE, RUNNING, ARRIVED, FAILED }

    static long pillarTicks() { return (long) (20 * io.github.mojolowjo.entropybot.aa.brain.Tuning.get("moves.pillarS")); }

    private record Leg(String name, Consumer<Car> start, long limit) { }

    private final Car car;
    private final Deque<Leg> legs = new ArrayDeque<>();
    private Leg leg;
    private String way = "none", why = "idle";
    private Phase phase = Phase.IDLE;
    private long now, legStart;

    public Moves(Car car) {
        this.car = car;
    }

    // ---- the ways ----

    /** Pillar: GoalBlock {@code up} over the feet with placing on; Baritone pillars on the bag's throwaway blocks. */
    public void pillar(int[] feet, int up) {
        int[] top = {feet[0], feet[1] + up, feet[2]};
        begin("pillar", new Leg("pillar " + up + " up to " + c(top), car -> car.pillar(top), pillarTicks()));
    }

    /**
     * rm-execution: the camera for an item use that needs a facing (the fishing cast, a chest's open): Baritone's
     * LookBehavior target this tick ({@code at} = {x, y, z}), through the job hands' Baritone (the one camera owner).
     */
    public static void lookAt(double[] at) {
        JobHands.get().look(at[0], at[1], at[2]);
    }

    // ---- the state machine ----

    private void begin(String way, Leg first) {
        if (phase == Phase.RUNNING) car.stop("replaced by " + way);
        legs.clear();
        this.way = way;
        phase = Phase.RUNNING;
        why = "started";
        startLeg(first);
    }

    private void startLeg(Leg l) {
        leg = l;
        legStart = now;
        why = l.name();
        l.start().accept(car);
    }

    /**
     * 0.39.s7 (staged: a danger burrow 'timed out after 40 s' on its first tick): the clock while no way runs, so a way
     * started between ticks starts its leg at the tick now, not at the last tick a way ran.
     */
    public void clock(long tick) {
        if (phase != Phase.RUNNING) now = tick;
    }

    /** One tick: follows the car. Returns the phase after it. */
    public Phase tick(long tick) {
        now = tick;
        if (phase != Phase.RUNNING) return phase;
        Car.Status s;
        try {
            s = car.status();
        } catch (RuntimeException e) {
            s = Car.Status.failed("error: " + e);
        }
        if (s == null) s = Car.Status.failed("the car gave no status");
        switch (s.state()) {
            case FAILED -> fail(s.why());
            case DONE -> {
                if (!legs.isEmpty()) startLeg(legs.poll());
                else {
                    phase = Phase.ARRIVED;
                    why = leg.name() + " done" + (s.why() == null || s.why().isEmpty() ? "" : ": " + s.why());
                }
            }
            default -> {
                if (now - legStart > leg.limit()) {
                    car.stop("timed out");
                    fail("timed out after " + leg.limit() / 20 + " s (" + s.why() + ")");  // game fact: 20 game ticks per second
                } else if (s.why() != null) why = leg.name() + ": " + s.why();
            }
        }
        return phase;
    }

    private void fail(String reason) {
        phase = Phase.FAILED;
        why = "gave up at " + (leg == null ? "?" : leg.name()) + ": " + reason;
    }

    /** Ends the way (keys and goals through the car); the danger hold stays until {@link #release()}. */
    public void cancel(String reason) {
        if (phase == Phase.RUNNING) car.stop(reason);
        legs.clear();
        if (phase == Phase.RUNNING) {
            phase = Phase.FAILED;
            why = "cancelled at " + (leg == null ? "?" : leg.name()) + ": " + reason;
        }
    }

    /** Baritone back to the job; Moves idle. */
    public void release() {
        if (phase == Phase.RUNNING) car.stop("released");
        car.release();
        legs.clear();
        leg = null;
        phase = Phase.IDLE;
        way = "none";
    }

    public Phase phase() { return phase; }

    public String way() { return way; }

    /** The last line: the leg running, "... done", or "gave up at &lt;leg&gt;: &lt;reason&gt;". */
    public String why() { return why; }

    private static String c(int[] p) {
        return p[0] + " " + p[1] + " " + p[2];
    }
}
