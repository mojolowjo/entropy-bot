package io.github.mojolowjo.entropybot.clear;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The words of dig: via engine, force, ores; the water, junk and floor words are gone. */
class DigArgsTest {
    @Test
    void theBoxAndTheWordsInAnyOrderAndCase() {
        DigArgs a = DigArgs.parse("0 83 -3 5 83 2 VIA Engine ores force");
        assertArrayEquals(new int[]{0, 83, -3, 5, 83, 2}, a.n());
        assertTrue(a.viaEngine() && a.ores() && a.force());
        assertFalse(DigArgs.parse("0 83 -3 5 83 2").viaEngine());
    }

    @Test
    void viaAloneOrViaSomethingElseIsNoDig() {
        assertNull(DigArgs.parse("0 83 -3 5 83 2 via"));
        assertTrue(DigArgs.parse("0 83 -3 5 83 2 via engine").viaEngine());          // 0.30.0
    }

    @Test
    void theRemovedWordsAreNoDig() {
        assertNull(DigArgs.parse("0 83 -3 5 83 2 via baritone"));
        assertNull(DigArgs.parse("0 83 -3 5 83 2 floor"));
        assertNull(DigArgs.parse("0 83 -3 5 83 2 junk drop"));
        assertNull(DigArgs.parse("0 83 -3 5 83 2 water"));
        assertNull(DigArgs.parse("0 83 -3 5 83 2 water large"));
        assertNull(DigArgs.parse("~ ~ ~ ~ ~ ~"), "no ~ coordinates");
        assertTrue(DigArgs.USAGE.endsWith("[force] [ores] [via engine]"));
    }

    @Test
    void surfaceFormParsesTheWordToo() {
        DigArgs a = DigArgs.parse("0 0 5 5 -3 via engine");
        assertTrue(a.surfaceForm() && a.viaEngine());
    }
}
