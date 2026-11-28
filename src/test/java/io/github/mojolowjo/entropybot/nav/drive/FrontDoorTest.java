package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Front door F3: the walks line of aa nav status counts each car and each fallback by our nav's stage. */
class FrontDoorTest {
    @Test void countsEachCarAndEachFallbackReason() {
        FrontDoor d = new FrontDoor();
        assertEquals("walks: our nav 0, Baritone 0, fallbacks 0", d.status());
        d.ours(); d.ours(); d.baritone();
        d.fallback("no route"); d.fallback("gave up"); d.fallback("no route"); d.fallback(null);
        assertEquals("walks: our nav 2, Baritone 1, fallbacks 4 (gave up 1, no route 2, unknown 1)", d.status());
    }
}
