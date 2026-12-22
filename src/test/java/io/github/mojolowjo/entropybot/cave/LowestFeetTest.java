package io.github.mojolowjo.entropybot.cave;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** off-baritone step 1a: the lowest level the feet can be on. */
class LowestFeetTest {
    private static Integer of(Integer... unbreakable) { return LowestFeet.of(-64, 320, Set.of(unbreakable)::contains); }

    @Test
    void flatBedrockGivesTheLevelOverIt() { assertEquals(-63, of(-64)); }

    @Test
    void raggedBedrockGivesTheFirstClearPairOfLayers() { assertEquals(-59, of(-64, -63, -62, -61, -60)); }

    @Test
    void noUnbreakableBlockStillNeedsAFloor() { assertEquals(-63, of()); }

    @Test
    void anUnbreakableBlockHigherUpChangesNothing() { assertEquals(-59, of(-64, -63, -62, -61, -60, 12)); }

    @Test
    void noLevelIsNotKnown() { assertNull(LowestFeet.of(0, 8, y -> true)); }

    @Test
    void notKnownHoldsNothing() {
        assertEquals(-64, LowestFeet.hold(-64, null));
        assertEquals(-59, LowestFeet.hold(-64, -59));
        assertEquals(16, LowestFeet.hold(16, -59));
    }
}
