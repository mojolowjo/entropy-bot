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
import io.github.mojolowjo.entropybot.aa.moves.Step;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment 6d (m0j 2026-12-16): "by default lets have it come back to me", else the spot, else the main chest. */
class BackHelperTest {
    @AfterEach
    void reset() { Tuning.reset(); }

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

    private long starts(String text) { return port.started.stream().filter(t -> t.chain().contains(text)).count(); }

    Brain line() {
        Brain br = new Brain("brain", "t", AaDesires.back());
        br.add(order("goal.a"));
        bb.in.pos = new int[]{100, 12, 100};                // at the bottom of a mine
        ticks(br, 2);
        assertEquals("goal.a", br.runningDesire().id);
        return br;
    }

    @Test
    void theLastOrderMet_comesBackToM0j() {
        Brain br = line();
        bb.fact(AaDesires.BACK_FACT, new AaDesires.BackTo(0, 64, 0, "you", 3));
        br.remove("goal.a", "goal reached");
        ticks(br, 2);
        assertEquals(Brain.BACK_HELPER, br.runningDesire().id, port.started.toString());
        assertEquals(1, starts("goto 0 64 0"));
        assertEquals(List.of("orders done: coming back to you"), port.told);
        bb.in.pos = new int[]{2, 64, 0};                    // there
        ticks(br, 3);
        assertNull(br.stack().helper());
        assertEquals(1, starts("goto 0 64 0"), "once");
    }

    @Test
    void aCancelOrSkip_staysPut_andNowhereKnown_saysSo() {
        Brain br = line();
        bb.fact(AaDesires.BACK_FACT, new AaDesires.BackTo(0, 64, 0, "you", 3));
        br.remove("goal.a", "aa cancel");
        ticks(br, 3);
        assertEquals(0, starts("goto"));
        Brain br2 = line();
        bb.fact(AaDesires.BACK_FACT, null);
        br2.remove("goal.a", "goal reached");
        ticks(br2, 2);
        assertEquals(0, starts("goto"));
        assertTrue(port.told.get(port.told.size() - 1).startsWith("orders done; staying here: nowhere to come back to"), port.told.toString());
    }

    @Test
    void c2_aFullBagTwoStepEndsWithNothingGained_holdsTheOrder() {
        Brain br = new Brain("brain", "t", AaDesires.back());
        br.add(order("goal.cobble"));
        br.add(order("goal.b"));
        boolean[] end = {false};
        br.stepEnd = b -> end[0];
        ticks(br, 2);
        bb.in.freeSlots = 0;
        bb.in.bag = java.util.Map.of("minecraft:cobblestone", 2304);
        end[0] = true; ticks(br, 1); end[0] = false; ticks(br, 1);   // one step end full: noted
        assertTrue(port.told.isEmpty(), port.told.toString());
        end[0] = true; ticks(br, 2);                                  // the next: full, nothing gained
        assertEquals("order goal.cobble: my bag is full and nothing more fits; held 5 min, the next order runs (empty my bag, or aa skip)",
                port.told.get(0));
        assertEquals("goal.b", br.runningDesire().id);
    }

    @Test
    void q7_theLineCleansUpFirst_thenComesBack() {
        Brain br = new Brain("brain", "t", AaDesires.clean(), AaDesires.back());
        br.add(order("goal.a"));
        bb.in.pos = new int[]{100, 70, 100};                // on top of the pillar it built
        ticks(br, 2);
        bb.fact(AaDesires.BACK_FACT, new AaDesires.BackTo(0, 64, 0, "you", 3));
        bb.fact(AaDesires.CLEAN_FACT, 32);
        br.remove("goal.a", "goal reached");
        ticks(br, 2);
        assertEquals(Brain.CLEAN_HELPER, br.runningDesire().id, port.started.toString());
        assertEquals(1, starts("restore placed 32"));
        assertEquals(List.of("orders done: cleaning up first"), port.told);
        int id = port.started.size();
        bb.fact(AaDesires.CLEAN_FACT, null);
        port.done(id, "done");
        ticks(br, 3);
        assertEquals(Brain.BACK_HELPER, br.runningDesire().id, port.started.toString());
        assertEquals(1, starts("goto 0 64 0"));
    }
}
