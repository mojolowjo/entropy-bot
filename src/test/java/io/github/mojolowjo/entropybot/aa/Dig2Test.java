package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.moves.FactChange;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** job-dig2 (run JAU 05:38:39-05:38:44): a dig leg's not-known end is marked as such. */
class Dig2Test {
    @Test
    void notKnownFactIsMarked() {
        assertTrue(new FactChange.Fact(FactChange.NOT_KNOWN + FactChange.bandKey(16, 16), "x").notKnown());
        assertFalse(new FactChange.Fact("source strip iron_ore|16|west", "x").notKnown());
    }
}
