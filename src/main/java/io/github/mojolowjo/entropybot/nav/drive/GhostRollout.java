package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.steer.Choice;
import io.github.mojolowjo.entropybot.nav.steer.Sim;
import io.github.mojolowjo.entropybot.nav.steer.SteerPlan;
import net.minecraft.client.player.LocalPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Steer-only trip (m0j 2026-11-29): the live ghost body a {@link SteerPlan} walks the whole way before the real body
 * moves. The body is one {@link GhostSteer} copied from the real player once and then only stepped (the same head turn,
 * impulses and sprint rules as the real body gets from DriveLive, so playing the frames back walks the same way); the
 * steerer's tries are a second GhostSteer whose every try starts from this body. With {@code aa nav show} on, the
 * body's track and the tries the steerer ran before each tick are kept for the drawing.
 *
 * <p>Pure: no (game ghosts; the plan is {@link SteerPlan}, JUnit SteerPlanTest). Loader notes: as {@link GhostSteer}.
 */
final class GhostRollout implements SteerPlan.Rollout {
    private final GhostSteer body;
    private final GhostSteer tries;
    private boolean hurt;
    /** aa nav show: the body's feet after each tick, and the tries run before it (empty when the steerer held). */
    final List<double[]> track = new ArrayList<>();
    final List<List<SimShow.Try>> fans = new ArrayList<>();

    GhostRollout(LocalPlayer real, float walkTurn, double sensitivity) {
        body = new GhostSteer(real, real, false, walkTurn, sensitivity);
        body.reset();                                                          // the body starts as the real player, once
        tries = new GhostSteer(real, body.ghostPlayer(), true, walkTurn, sensitivity);
    }

    /** A new game tick: the tries' budget starts again. */
    void newTick() {
        tries.newTick();
        newTickStart();
    }

    private long tickStart = System.nanoTime();

    /** A new game tick for the plan's budget. */
    void newTickStart() {
        tickStart = System.nanoTime();
    }

    /** The plan's budget for this game tick: steer.tripMs of ghost work (the body waits, so it may spend more than a walk's ghost). */
    io.github.mojolowjo.entropybot.nav.steer.Steerer.Budget budget() {
        double ms = io.github.mojolowjo.entropybot.aa.brain.Tuning.get("steer.tripMs");
        return () -> (System.nanoTime() - tickStart) / 1e6 < ms;
    }

    @Override public void step(Choice c, float yaw) {
        body.step(c, yaw);
        hurt |= body.hurt();
        if (SimShow.on) {
            track.add(new double[]{body.x(), body.y(), body.z()});
            fans.add(SimShow.takeTries());
        }
    }

    @Override public double x() { return body.ghostPlayer().getX(); }
    @Override public double y() { return body.ghostPlayer().getY(); }
    @Override public double z() { return body.ghostPlayer().getZ(); }
    @Override public float yaw() { return body.ghostPlayer().getYRot(); }
    @Override public boolean hurt() { return hurt; }
    @Override public Sim tries() { return tries; }
}
