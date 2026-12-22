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

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 4: the death line on the task stack: the one interrupt, the smallest safe move, then the order again. */
class DeathLineBrainTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    static final Body LAVA = new Body(14, 300, 300, false, true, false, true, false, 0, -1, false);
    static final List<Step> OUT = List.of(new Step.Walk(1, 64, 3, 0));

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

    private long starts(String text) { return port.started.stream().filter(t -> t.chain().contains(text)).count(); }

    @Test
    void lavaCutsTheOrderTheWayOutRunsThenTheOrderGoesOn() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        assertEquals("goal.a", br.runningDesire().id);
        bb.fact(Brain.BODY_FACT, LAVA);
        bb.fact(AaDesires.SAFE_WAY_FACT, OUT);
        ticks(br, 1);
        assertEquals(Brain.SAFE_HELPER, br.runningDesire().id, port.started.toString());
        assertEquals(1, starts("goto 1 64 3"));
        assertTrue(br.whyLines(3).get(0).startsWith("stack: judge.safe (running: lava: in lava (health 14.0)) > goal.a"), br.whyLines(3).toString());
        ticks(br, 8);                                       // 2 s more in lava: no new start, said once
        assertEquals(1, starts("goto 1 64 3"));
        assertEquals(List.of("danger: in lava (health 14.0); getting safe first"), port.told);
        bb.fact(Brain.BODY_FACT, Body.calm(12));            // out
        bb.fact(AaDesires.SAFE_WAY_FACT, null);
        ticks(br, 2);
        assertEquals("goal.a", br.runningDesire().id);
        assertEquals(2, starts("do goal.a"));
        assertNull(br.stack().helper());
    }

    @Test
    void heartsLostWithNoKnownCause_theWayBackRunsThenTheOrder() {
        // step 6a (stress test B1): no lava, fire, air or fall, but the hearts go: the same one interrupt, the way back
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        bb.fact(Brain.BODY_FACT, Body.calm(15));
        bb.fact(Brain.HURT_FACT, new DeathLine.Verdict(DeathLine.Call.HURT, DeathLine.Move.BACK_TO_STEADY,
                "losing hearts and I don't know why (3.0 health in 6 s, health 15.0); back to 14 64 0"));
        bb.fact(AaDesires.SAFE_WAY_FACT, List.of(new Step.Walk(14, 64, 0, 0)));
        ticks(br, 1);
        assertEquals(Brain.SAFE_HELPER, br.runningDesire().id, port.started.toString());
        assertEquals(1, starts("goto 14 64 0"));
        assertEquals(List.of("danger: losing hearts and I don't know why (3.0 health in 6 s, health 15.0); back to 14 64 0; getting safe first"), port.told);
        bb.fact(Brain.HURT_FACT, DeathLine.Verdict.NONE);   // health holds again
        bb.fact(AaDesires.SAFE_WAY_FACT, null);
        ticks(br, 2);
        assertEquals("goal.a", br.runningDesire().id);
    }

    @Test
    void withNoWayOutTheOrderRunsOnAndTheDangerIsSaidOnce() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        bb.fact(Brain.BODY_FACT, LAVA);
        ticks(br, 20);
        assertEquals("goal.a", br.runningDesire().id);
        assertEquals(1, port.started.size(), port.started.toString());
        assertEquals(List.of("danger: in lava (health 14.0); no way out found yet"), port.told);
    }

    @Test
    void theLineGuardsTheBotWithNoOrderToo() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        ticks(br, 2);
        assertNull(br.runningDesire());
        bb.fact(Brain.BODY_FACT, LAVA);
        bb.fact(AaDesires.SAFE_WAY_FACT, OUT);
        ticks(br, 1);
        assertEquals(Brain.SAFE_HELPER, br.runningDesire().id);
        assertTrue(port.told.get(0).startsWith("danger: in lava"), port.told.toString());
    }

    /** m0j 2026-12-16 (to-do 10, part A): low or no air cuts no order and starts no way out here; lava under water still does. */
    @Test
    void lowAirCutsNothing_lavaStillDoes() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        bb.fact(AaDesires.SAFE_WAY_FACT, OUT);
        for (int air : new int[]{40, 0}) {
            bb.fact(Brain.BODY_FACT, new Body(20, air, 300, true, false, false, false, false, 0, -1, false));
            ticks(br, 8);
            assertEquals("goal.a", br.runningDesire().id, "air " + air);
        }
        assertEquals(1, port.started.size(), port.started.toString());
        assertEquals(List.of(), port.told);
        bb.fact(Brain.BODY_FACT, new Body(20, 0, 300, true, true, false, true, false, 0, -1, false));
        ticks(br, 1);
        assertEquals(Brain.SAFE_HELPER, br.runningDesire().id);
    }

    @Test
    void aWayOutThatEndsWithTheDangerStillThereWaitsBeforeTheNextTry() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        bb.fact(Brain.BODY_FACT, LAVA);
        bb.fact(AaDesires.SAFE_WAY_FACT, OUT);
        ticks(br, 1);
        assertEquals(1, starts("goto"));
        port.done(port.started.size(), "done");             // the walk ended, still in lava
        ticks(br, 4);                                       // 1 s: inside judge.safeRetryS 2 s
        assertEquals(1, starts("goto"));
        ticks(br, 8);                                       // past it: the next try
        assertEquals(2, starts("goto"));
    }

    /** Review 4: after judge.safeTries ways out that did not help, the order runs on (said once) until the danger ends. */
    @Test
    void afterThreeWaysOutThatDidNotHelpTheOrderRunsOn() {
        Brain br = new Brain("brain", "t", AaDesires.safe());
        br.add(order("goal.a"));
        ticks(br, 2);
        bb.fact(Brain.BODY_FACT, LAVA);
        bb.fact(AaDesires.SAFE_WAY_FACT, OUT);
        for (int i = 0; i < 6; i++) {                      // each way ends at once, still in lava
            ticks(br, 12);
            for (int id = 1; id <= port.started.size(); id++)
                if (port.started.get(id - 1).chain().contains("goto")) port.done(id, "done");
        }
        ticks(br, 12);
        assertEquals(3, starts("goto"), port.started.toString());
        assertEquals("goal.a", br.runningDesire().id);
        assertTrue(port.told.stream().anyMatch(l -> l.endsWith("3 ways out did not help, carrying on")), port.told.toString());
        bb.fact(Brain.BODY_FACT, Body.calm(12));          // calm resets the tries
        ticks(br, 2);
        bb.fact(Brain.BODY_FACT, LAVA);
        ticks(br, 1);
        assertEquals(4, starts("goto"));
    }
}
