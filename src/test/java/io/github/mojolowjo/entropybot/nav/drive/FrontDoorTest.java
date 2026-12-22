package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Front door F3: the walks line of aa nav status counts our walks and each failed walk by our nav's stage. */
class FrontDoorTest {
    @Test void countsWalksAndEachFailure() {
        FrontDoor d = new FrontDoor();
        assertEquals("walks: our nav 0, failed 0", d.status());
        d.ours(); d.ours();
        d.refused("no route"); d.refused("gave up"); d.refused("no route"); d.refused(null);
        assertEquals("walks: our nav 2, failed 4 (gave up 1, no route 2, unknown 1)", d.status());
    }
}
