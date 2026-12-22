package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 1e: a walk places cheap filler the order can spare, nothing else. */
class SpareBlocksTest {
    @Test void onlyWhatIsOverTheReserves() {
        assertEquals(52, SpareBlocks.of(true, true, 52, 60), "8 of 60 kept for the furnace");
        assertEquals(64, SpareBlocks.of(true, true, 100, 64), "never more than the stack");
        assertEquals(0, SpareBlocks.of(true, true, 0, 8), "all of it kept");
        assertEquals(64, SpareBlocks.of(true, true, -1, 64), "the reserves are not known: all of it");
    }

    @Test void noTableNoOre() {
        assertEquals(0, SpareBlocks.of(true, false, 5, 5), "a full block that is no filler");
        assertEquals(0, SpareBlocks.of(false, true, 5, 5), "no full block");
    }
}
