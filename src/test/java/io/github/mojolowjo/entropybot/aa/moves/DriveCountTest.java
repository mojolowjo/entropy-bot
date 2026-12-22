package io.github.mojolowjo.entropybot.aa.moves;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off Baritone, step 0: the seconds driven by our nav and by Baritone, per kind of step. */
class DriveCountTest {
    @Test void theSecondsPerKind_mostBaritoneFirst() {
        DriveCount c = new DriveCount();
        Step walk = new Step.Walk(1, 2, 3, 0), stand = new Step.AwaitPaths(30);
        for (int i = 0; i < 40; i++) c.tick(walk, DriveCount.By.OURS);
        for (int i = 0; i < 20; i++) c.tick(walk, DriveCount.By.BARITONE);
        for (int i = 0; i < 60; i++) c.tick(stand, DriveCount.By.NEITHER);
        for (int i = 0; i < 100; i++) c.tick(null, DriveCount.By.BARITONE);
        assertEquals("ours 2 s, Baritone 6 s, neither 3 s | no step 0/5/0, Walk 2/1/0, AwaitPaths 0/0/3", c.words());
    }

    @Test void nothingRunsAndNothingDrives_isNotCounted() {
        DriveCount c = new DriveCount();
        c.tick(null, DriveCount.By.NEITHER);
        assertEquals("ours 0 s, Baritone 0 s, neither 0 s", c.words());
        c.tick(null, DriveCount.By.OURS);
        c.clear();
        assertEquals(0, c.seconds(DriveCount.By.OURS));
    }
}
