package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** BRAIN_PLAN B1: the stuck watchdog and the why lines (picking, interrupts and margins went with the old brain, m0j 2026-12-16). */
class AaBrainTest {
    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Tracer tracer = new Tracer();
    final Blackboard bb = new Blackboard(clock, port, tracer);
    final double[] s = new double[4];

    Desire d(int i, String id, Desire.Kind k) {
        return new Desire(id, k, RunJob.of(id + ".job", TaskKind.WAIT, java.util.List.of(new io.github.mojolowjo.entropybot.aa.moves.Step.Obtain("do " + id, 1)), "brain"), b -> s[i]).cost(0);
    }

    String last() { return port.started.get(port.started.size() - 1).chain(); }


    @Test
    void stuckWatchdogHaltsCoolsDownAndTheNextRuns() {
        // a node that answers RUNNING with no task (a planner wait that never ends): only the brain's watchdog sees it
        io.github.mojolowjo.entropybot.aa.core.Node hang = new io.github.mojolowjo.entropybot.aa.core.Node("a.hang", "hangs") {
            @Override protected Status run(Blackboard b) { return Status.RUNNING; }
        };
        Brain br = new Brain("brain", "t", new Desire("a", Desire.Kind.OWNER, hang, b -> s[0]), d(1, "b", Desire.Kind.OWNER));
        s[0] = 40;
        s[1] = 20;
        br.tick(bb);
        for (int i = 0; i < 40; i++) {          // small-2: no move and no bag change: a stall after 40 s
            clock.advance(1000);
            br.tick(bb);
        }
        clock.advance(1000);
        assertEquals(Status.FAILURE, br.tick(bb));
        assertTrue(br.reason().startsWith("stuck: a"), br.reason());
        assertEquals(1, br.stuck);
        assertEquals(1, port.incidents.size());
        assertEquals(1, br.streak("a"));
        br.tick(bb);
        assertEquals("obtain 1 do b", last(), "a cools down; b runs");
        assertEquals(0, tracer.counts.pointless);
    }

    @Test
    void pauseHoldsTheWholeLineAndResumeRunsItAgain() {
        // m0j 2026-12-16: "a pause should pause the whole chain of orders"; aa skip drops one (the running one by default)
        Brain br = new Brain("brain", "t", d(0, "a", Desire.Kind.OWNER), d(1, "b", Desire.Kind.OWNER));
        s[0] = 40;
        s[1] = 40;
        br.tick(bb);
        assertEquals("obtain 1 do a", last());
        assertEquals("a", br.headOrder());
        br.pause("aa pause");
        int started = port.started.size();
        for (int i = 0; i < 5; i++) {
            clock.advance(1000);
            br.tick(bb);
        }
        assertEquals(started, port.started.size(), "nothing starts while paused");
        assertTrue(br.reason().startsWith("paused"), br.reason());
        assertEquals(java.util.List.of("a", "b"), br.stack().orders(), "the orders keep their places");
        br.resume();
        clock.advance(1000);
        br.tick(bb);
        assertEquals("obtain 1 do a", last(), "a runs again first");
        assertTrue(br.remove(br.headOrder(), "aa skip"));
        clock.advance(1000);
        br.tick(bb);
        assertEquals("obtain 1 do b", last(), "skipped: b runs");
    }

    @Test
    void progressKeepsTheWatchdogQuiet() {
        Brain br = new Brain("brain", "t", d(0, "a", Desire.Kind.OWNER));
        s[0] = 40;
        br.tick(bb);
        for (int i = 0; i < 400; i++) {
            clock.advance(1000);
            bb.in.pos = new int[]{i, 64, 0};
            port.progress.put(1L, (long) i);
            assertEquals(Status.RUNNING, br.tick(bb));
        }
        assertEquals(0, br.stuck);
    }


    /** AA_ROUND2 6: a modded item in the bag is progress, and its rise clears a NO_ITEM failure. */
    @Test
    void aModdedItemInTheBagIsProgressAndClearsNoItem() {
        // a node with no task (only the brain's watchdog looks at it)
        io.github.mojolowjo.entropybot.aa.core.Node busy = new io.github.mojolowjo.entropybot.aa.core.Node("a.busy", "busy") {
            @Override protected Status run(Blackboard b) { return Status.RUNNING; }
        };
        Brain br = new Brain("brain", "t", new Desire("a", Desire.Kind.OWNER, busy, b -> s[0]));
        s[0] = 40;
        bb.in.pos = new int[]{0, 64, 0};
        br.tick(bb);
        for (int i = 0; i < 400; i++) {
            clock.advance(1000);
            bb.in.bag = java.util.Map.of("osmium_ore", i);       // only the modded count moves
            assertEquals(Status.RUNNING, br.tick(bb));
        }
        assertEquals(0, br.stuck);
        var m = new io.github.mojolowjo.entropybot.aa.Options.OptionMemory();
        bb.in.bag = java.util.Map.of("dirt", 3);
        m.failed("k", "I have no osmium", clock.now(), bb.in);
        assertTrue(m.blocked("k", clock.now()));
        bb.in.bag = java.util.Map.of("dirt", 3, "osmium_ingot", 1);
        assertEquals(1, m.sweep(bb.in).size());
        assertFalse(m.blocked("k", clock.now()));
    }


    @Test
    void whyLinesShowScores() {
        Brain br = new Brain("brain", "t", d(0, "a", Desire.Kind.OWNER), d(1, "b", Desire.Kind.OWNER));
        s[0] = 40;
        s[1] = -1;
        br.tick(bb);
        assertTrue(br.whyLines(5).get(1).startsWith("a OWNER 40"), br.whyLines(5).toString());
        assertTrue(br.whyLines(5).get(2).contains("not wanted"), br.whyLines(5).toString());
    }
}
