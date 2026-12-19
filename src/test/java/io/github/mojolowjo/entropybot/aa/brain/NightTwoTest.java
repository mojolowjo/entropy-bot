package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.BuildProgress;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** aa-night2 P0 (normal-2026-10-20): gone reasons on the own predicate, no fight unarmed, the sword, a build's progress. */
class NightTwoTest {
    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    @Test
    void aBuildSpendingBlocksIsProgress() {
        assertTrue(BuildProgress.counts(TaskKind.BASE_BED));
        assertFalse(BuildProgress.counts(TaskKind.DEPOSIT));
        assertFalse(BuildProgress.counts(null));
    }
}
