package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * AA v0 P5 (AA_PLAN 9, 12): the tree's slot, the owner's job adopted, the brain's desires. m0j 2026-12-16: the old ladder,
 * the idle options and their scenarios went with the old brain; the brain is the task stack (JudgeScenariosTest).
 */
class AaTreeTest {
    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Tracer tracer = new Tracer();
    final Blackboard bb = new Blackboard(clock, port, tracer);
    final AaTree tree = AaTree.build();

    @AfterEach
    void clear() { io.github.mojolowjo.entropybot.aa.brain.TestData.clear(); }

    /** With no order the brain starts nothing (the food need is a helper, never a task of its own). */
    @Test
    void withNoOrderNothingStarts() {
        bb.in.food = 2;
        bb.in.hungerDrains = true;
        for (int i = 0; i < 20; i++) {
            clock.advance(5000);
            tree.tick(bb);
        }
        assertTrue(port.started.isEmpty(), "nothing starts: " + port.started);
        assertEquals("none", tree.driver());
    }

    @Test
    void theOwnersJobIsAdoptedAndNeverPreempted() {
        bb.in.otherJob = "travel (going to 1 2 3)";
        assertEquals(Status.RUNNING, tree.tick(bb));
        assertEquals("owner", tree.driver());
        assertFalse(tree.preemptForOwner(bb, "goto"), "an owner task is never preempted");
        bb.in.otherJob = null;
        assertEquals(Status.SUCCESS, tree.tick(bb));
        assertTrue(port.started.isEmpty(), "nothing of AA's starts: " + port.started);
    }

    @Test
    void mermaidAndNodeIds() {
        String m = tree.mermaid();
        assertTrue(m.startsWith("graph TD\n"));
        assertTrue(m.contains("root --> slot"), m);
        assertTrue(m.contains("slot --> brain"), m);
        assertTrue(m.contains("brain --> needs_food"), m);
        assertTrue(m.contains("brain --> judge_safe"), m);
        assertTrue(m.contains("brain --> judge_heal"), m);
        assertEquals("no guard (the death line decides)", tree.dangerWhy());
    }
}
