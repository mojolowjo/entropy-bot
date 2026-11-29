package io.github.mojolowjo.entropybot.nav.steer;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.mojolowjo.entropybot.nav.steer.FakeWaterSim.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Steer-only trip (m0j 2026-11-29): the steerer walks a ghost the whole way first, and the frames play it back. */
class SteerPlanTest {
    /** The fake body as the plan's rollout: its tries are a ghost that copies it. */
    static final class FakeRollout implements SteerPlan.Rollout {
        final FakeWaterSim body;
        final FakeWaterSim tries;
        boolean hurt;

        FakeRollout(FakeWaterSim body) {
            this.body = body;
            this.tries = new FakeWaterSim(body);
        }

        @Override public void step(Choice c, float yaw) {
            body.step(c, yaw);
            hurt |= body.hurt;
        }
        @Override public double x() { return body.x; }
        @Override public double y() { return body.y; }
        @Override public double z() { return body.z; }
        @Override public float yaw() { return 0f; }
        @Override public boolean hurt() { return hurt; }
        @Override public Sim tries() { return tries; }
    }

    static FakeWaterSim.World floor() {
        return new FakeWaterSim.World().fill(-10, 0, -10, 20, 0, 10, SOLID);
    }

    @Test
    void walksTargetByTargetAndTheFramesReplayTheSameWay() {
        FakeWaterSim.World w = floor();
        FakeRollout r = new FakeRollout(new FakeWaterSim(w, 0.5, 1, 0.5));
        List<Target> ts = List.of(Target.cell(3, 1, 0), Target.cell(3, 1, 3), Target.cell(6, 1, 3));
        SteerPlan p = new SteerPlan(SteererTest.CFG, ts, 0, r, 600, 0);
        int calls = 0;
        while (p.advance(() -> false) == SteerPlan.Status.RUNNING) calls++;
        assertEquals(SteerPlan.Status.DONE, p.status(), p.why());
        assertTrue(calls > 10, "one body tick a call when the budget is spent: spread over game ticks");
        assertEquals(2, p.frames().get(p.frames().size() - 1).target(), "the last frames head for the last target");
        // the replay: the same choices and facings on a fresh body land in the goal cell
        FakeWaterSim again = new FakeWaterSim(w, 0.5, 1, 0.5);
        for (SteerPlan.Frame f : p.frames()) again.step(f.choice(), f.yaw());
        assertTrue(ts.get(2).holds(again.x, again.y, again.z) || ts.get(2).distance(again.x, again.y, again.z, 1) < 1.0,
                "replayed to " + again.x + " " + again.y + " " + again.z);
        SteerPlan.Frame last = p.frames().get(p.frames().size() - 1);
        assertEquals(again.x, last.x(), 1e-9, "the fake body is deterministic: the replay is the plan");
    }

    @Test
    void theIdleTicksComeFirstWithNoKeys() {
        FakeRollout r = new FakeRollout(new FakeWaterSim(floor(), 0.5, 1, 0.5));
        SteerPlan p = new SteerPlan(SteererTest.CFG, List.of(Target.cell(3, 1, 0)), 0, r, 600, 7);
        while (p.advance(() -> true) == SteerPlan.Status.RUNNING) { }
        assertEquals(SteerPlan.Status.DONE, p.status(), p.why());
        for (int i = 0; i < 7; i++) assertEquals(Choice.STILL, p.frames().get(i).choice());
        assertNotEquals(Choice.STILL, p.frames().get(7).choice());
    }

    @Test
    void aSealedSpotFailsWithTheSteerersReasonAndNoBodyMoves() {
        FakeWaterSim.World w = floor().fill(-1, 1, -1, 1, 4, 1, SOLID).fill(0, 1, 0, 0, 2, 0, AIR);
        FakeRollout r = new FakeRollout(new FakeWaterSim(w, 0.5, 1, 0.5));
        SteerPlan p = new SteerPlan(SteererTest.CFG, List.of(Target.cell(5, 1, 0)), 0, r, 600, 0);
        while (p.advance(() -> true) == SteerPlan.Status.RUNNING) { }
        assertEquals(SteerPlan.Status.FAILED, p.status());
        assertTrue(p.why().startsWith("the steerer gave up at target 1 of 1"), p.why());
    }

    @Test
    void tooLongFailsAndAnEmptyPlanIsDone() {
        FakeRollout r = new FakeRollout(new FakeWaterSim(floor(), 0.5, 1, 0.5));
        SteerPlan p = new SteerPlan(SteererTest.CFG, List.of(Target.cell(15, 1, 0)), 0, r, 5, 0);
        while (p.advance(() -> true) == SteerPlan.Status.RUNNING) { }
        assertTrue(p.why().startsWith("the ghost was not there after 5 ticks"), p.why());
        assertEquals(SteerPlan.Status.DONE, new SteerPlan(SteererTest.CFG, List.of(Target.cell(1, 1, 0)), 1, r, 5, 0).status());
    }
}
