package io.github.mojolowjo.entropybot.aa.moves;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off Baritone, step 0: the seconds driven by our nav and by Baritone, per kind of step, in the form the counting script reads. */
class DriveCountTest {
    @Test void theSecondsPerKind_mostBaritoneFirst() {
        DriveCount c = new DriveCount();
        Step walk = new Step.Walk(1, 2, 3, 0), stand = new Step.AwaitPaths(30);
        for (int i = 0; i < 40; i++) c.tick(walk, DriveCount.By.NAV, true);
        for (int i = 0; i < 20; i++) c.tick(walk, DriveCount.By.BARITONE, true);
        for (int i = 0; i < 60; i++) c.tick(stand, DriveCount.By.NONE, true);
        for (int i = 0; i < 80; i++) c.tick(new Step.PlaceNear("minecraft:furnace"), DriveCount.By.NONE, true);
        for (int i = 0; i < 100; i++) c.tick(null, DriveCount.By.BARITONE, true);
        for (int i = 0; i < 40; i++) c.tick(null, DriveCount.By.NONE, true);
        assertEquals("driver seconds: nav 2, baritone 6, hands 4, none 3, hold 2 | no-step nav 0 baritone 5 | Walk nav 2 baritone 1", c.words());
    }

    @Test void nothingRunsAndNothingDrives_isNotCounted() {
        DriveCount c = new DriveCount();
        c.tick(null, DriveCount.By.NONE, false);
        assertEquals("driver seconds: nav 0, baritone 0, hands 0, none 0, hold 0", c.words());
        c.tick(null, DriveCount.By.NAV, true);
        c.clear();
        assertEquals(0, c.seconds(DriveCount.By.NAV));
    }
}
