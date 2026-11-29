package io.github.mojolowjo.entropybot.nav.steer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Steer-only trip (m0j 2026-11-29: "for fun I want to see the steerer navigate ... wait until it navigates the whole
 * thing before actually starting the movement"): the {@link Steerer} drives a ghost body the whole way, target by
 * target, before the real body moves, and every tick's choice and facing is kept as a {@link Frame} for the body to
 * play back. Each target is one route move's end cell (plus the next move's cells, as the water steerer aims).
 *
 * <p>The ghost body first stands {@code idle} ticks with no keys: the real body waits while the plan is worked out, and in
 * water it drifts meanwhile, so playback starts at the frame for the ticks it really waited (cloud check: a swim
 * started 0.6-1.6 blocks off the ghost's track when the plan began from the body as it was).
 *
 * <p>The work is spread over game ticks: {@link #advance} runs ghost-body ticks while the budget allows (the steerer's
 * own tries are not cut here, so every tick it keeps was tested in full). It ends DONE once the last target holds the
 * ghost's feet, or FAILED with the reason: the steerer gave up, the ghost body was hurt, or it ran past
 * {@code maxTicks}.
 *
 * <p>Pure (JUnit: SteerPlanTest, through FakeWaterSim). Loader notes: none; the live body is {@code nav.drive.GhostRollout}.
 */
public final class SteerPlan {
    /** The ghost body the plan walks; its tries' sim starts every try from this body as it is now. */
    public interface Rollout {
        void step(Choice c, float yaw);
        double x();
        double y();
        double z();
        /** The facing now (degrees, the game's yaw): an idle tick keeps it, as the real body's head stays while it waits. */
        float yaw();
        /** Hurt since the plan began (lava, fire, drowning, a fall that charges damage). */
        boolean hurt();
        /** The sim the steerer tries its options on; its reset copies this body. */
        Sim tries();
    }

    public enum Status { RUNNING, DONE, FAILED }

    /** One body tick: the choice and facing to play, the target it was heading for, and where the ghost's feet ended. */
    public record Frame(Choice choice, float yaw, int target, double x, double y, double z, String option) {}

    private final Steerer steerer;
    private final List<Target> targets;
    private final Rollout body;
    private final int maxTicks, idle;
    private final List<Frame> frames = new ArrayList<>();
    private int target;
    private Status status = Status.RUNNING;
    private String why = "";

    /**
     * @param idle ticks the ghost body first stands with no keys, as the real body does while the plan is worked out (in
     *             water it drifts meanwhile); playback starts at the frame for the ticks it really waited
     */
    public SteerPlan(SteerConfig cfg, List<Target> targets, int firstTarget, Rollout body, int maxTicks, int idle) {
        this.idle = idle;
        this.steerer = new Steerer(cfg);
        this.targets = List.copyOf(targets);
        this.target = firstTarget;
        this.body = body;
        this.maxTicks = maxTicks;
        if (target >= this.targets.size()) status = Status.DONE;
    }

    /** Runs ghost-body ticks while {@code budget} allows (at least one a call, so it always moves on). */
    public Status advance(Steerer.Budget budget) {
        boolean first = true;
        while (status == Status.RUNNING && (first || budget.more())) {
            first = false;
            tickOnce();
        }
        return status;
    }

    private void tickOnce() {
        if (frames.size() < idle) {                                            // the wait, mirrored
            body.step(Choice.STILL, body.yaw());
            frames.add(new Frame(Choice.STILL, body.yaw(), target, body.x(), body.y(), body.z(), "wait"));
            return;
        }
        if (frames.size() >= maxTicks + idle) {
            fail(String.format(Locale.ROOT, "the ghost was not there after %d ticks (target %d of %d)", frames.size() - idle, target + 1, targets.size()));
            return;
        }
        Target t = targets.get(target);
        Steerer.Decision d = steerer.tick(body.x(), body.y(), body.z(), t, body.tries(), Steerer.Budget.NONE);
        switch (d.status()) {
            case ARRIVED -> {
                target++;
                steerer.restart();
                if (target >= targets.size()) status = Status.DONE;
            }
            case GAVE_UP -> fail("the steerer gave up at target " + (target + 1) + " of " + targets.size() + ": " + d.why());
            default -> {
                body.step(d.choice(), d.yaw());
                frames.add(new Frame(d.choice(), d.yaw(), target, body.x(), body.y(), body.z(), steerer.held() == null ? d.choice().name() : steerer.held().name()));
                if (body.hurt()) {
                    fail(String.format(Locale.ROOT, "the ghost got hurt at %.1f %.1f %.1f (target %d of %d, %s)", body.x(), body.y(), body.z(),
                            target + 1, targets.size(), d.choice().name()));
                }
            }
        }
    }

    private void fail(String reason) {
        status = Status.FAILED;
        why = reason;
    }

    public Status status() { return status; }
    public String why() { return why; }
    public List<Frame> frames() { return frames; }
    public int target() { return target; }
    public int targets() { return targets.size(); }
    /** The idle ticks the plan starts with. */
    public int idle() { return idle; }
    public Steerer steerer() { return steerer; }
}
