package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.AaDesires;
import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import io.github.mojolowjo.entropybot.aa.judge.DeathLine.Body;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 6b (stress test finding A): every cut leaves a mark; the third of one kind with nothing gained holds the order. */
class CutCounterTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    @Test
    void marksCountOnlyWhileTheOrderGainsNothing() {
        CutCounter c = new CutCounter();
        assertEquals(1, c.cut("goal.a", "air", Map.of("dirt", 3)));
        c.orderRuns("goal.a", Map.of("dirt", 3), true);
        assertEquals(2, c.cut("goal.a", "air", Map.of("dirt", 3)));
        assertEquals(1, c.cut("goal.a", "food", Map.of("dirt", 3)), "kinds count apart");
        c.orderRuns("goal.a", Map.of("dirt", 3, "bread", 2), true);
        assertEquals(3, c.cut("goal.a", "air", Map.of("dirt", 3, "bread", 1)), "eating is no gain");
        c.orderRuns("goal.a", Map.of("dirt", 3, "bread", 1), true);
        assertEquals(1, c.cut("goal.a", "air", Map.of("dirt", 4, "bread", 1)), "one more dirt: the marks go");
        c.orderRuns("goal.a", Map.of("dirt", 4, "bread", 1), true);
        c.orderRuns("goal.a", Map.of("dirt", 4, "bread", 1), false);   // mid-step
        c.orderRuns("goal.a", Map.of("dirt", 4, "bread", 1), true);    // the step is done
        assertEquals(1, c.cut("goal.a", "food", Map.of("dirt", 4)), "a step done: the marks go");
        c.forget("goal.a");
        assertEquals(Map.of(), c.marks("goal.a"));
    }

    // ---- on the stack ----

    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    static Desire order(String id) {
        return new Desire(id, Desire.Kind.OWNER, RunJob.of(id + ".job", TaskKind.WAIT, List.of(new Step.Obtain("do " + id, 1)), "brain"), b -> 70);
    }

    private void ticks(Brain br, int n) {
        for (int i = 0; i < n; i++) {
            clock.advance(250);
            for (int id = 1; id <= port.started.size(); id++) port.step(id);
            br.tick(bb);
        }
    }

    static final Body LAVA = new Body(20, 300, 300, false, true, false, true, false, 0, -1, false);

    @Test
    void a2_theLavaBesideTheOre_thirdCutWithNothingGained_holdsTheOrder_theNextRuns() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.ore"));
        br.add(order("goal.b"));
        ticks(br, 2);
        assertEquals("goal.ore", br.runningDesire().id);
        for (int cut = 1; cut <= 3; cut++) {
            bb.fact(Brain.BODY_FACT, LAVA);                   // walked into the lava beside the ore
            bb.fact(AaDesires.SAFE_WAY_FACT, List.of(new Step.Walk(1, 64, 3, 0)));
            ticks(br, 1);
            assertEquals(Brain.SAFE_HELPER, br.runningDesire().id, "cut " + cut);
            bb.fact(Brain.BODY_FACT, Body.calm(20));          // out of it; nothing was gained
            bb.fact(AaDesires.SAFE_WAY_FACT, null);
            ticks(br, 3);
        }
        assertEquals("goal.b", br.runningDesire().id, "the order is held; the next order runs");
        assertTrue(port.told.contains("order goal.ore: cut 3 times by lava with nothing gained; held 10 min, the next order runs (aa skip drops it)"),
                port.told.toString());
        assertEquals(List.of("goal.ore", "goal.b"), br.stack().orders(), "held, not dropped");
    }
}
