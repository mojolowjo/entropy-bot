package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment 8 (stress test D1, m0j decision 5): the neighbour's cows stay; m0j's own pen inside his base may be used. */
class FoodOwnersTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    @Test
    void aPenOutsideM0jsAreasIsSomeonesElse() {
        assertEquals("in a pen outside your areas", FoodOwners.refuse(4, ""));
        assertEquals("in a pen outside your areas", FoodOwners.refuse(3, "no-break"));
        assertNull(FoodOwners.refuse(4, "base"), "m0j's own pen in his base");
        assertNull(FoodOwners.refuse(4, "no-break,work"));
        assertNull(FoodOwners.refuse(2, ""), "a cow by a fence corner in the wild is wild");
        assertNull(FoodOwners.refuse(0, null));
    }
}
