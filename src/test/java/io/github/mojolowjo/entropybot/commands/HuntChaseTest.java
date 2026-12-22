package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.commands.HuntChase.Act;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone 2g: the way to a moving animal is searched once per 2 blocks it moves, and an animal no walk reaches is left out. */
class HuntChaseTest {
    @Test
    void aWalkingCow_isSearchedForOncePerTwoBlocks() {
        HuntChase c = new HuntChase();
        int asked = 0;
        for (int i = 0; i <= 100; i++) if (c.next(7, new int[]{i / 10, 64, 0}, true, null) == Act.ASK) asked++;   // 10 blocks in 101 looks
        assertEquals(4, asked, "at 0, 3, 6 and 9: more than 2 from the last search");
        assertTrue(c.of(7));
        assertTrue(c.stop() && !c.stop() && !c.of(7));
    }

    @Test
    void arrivedButOutOfReach_onceMoreBesideIt_thenLeftOut() {
        HuntChase c = new HuntChase();
        int[] at = {5, 64, 5};
        assertEquals(Act.ASK, c.next(7, at, false, null));
        assertEquals(2, c.near());
        assertEquals(Act.GO_ON, c.next(7, at, true, null));
        assertEquals(Act.ASK, c.next(7, at, false, null));
        assertEquals(1, c.near());
        assertEquals(Act.SKIP, c.next(7, at, false, null));
        assertTrue(c.out(7) && c.words().contains("out of reach"), c.words());
    }

    @Test
    void noWay_leavesItOut_andTheNextOneIsAskedFor() {
        HuntChase c = new HuntChase();
        assertEquals("", c.words());
        c.next(7, new int[]{5, 64, 5}, false, null);
        assertEquals(Act.SKIP, c.next(7, new int[]{5, 64, 5}, false, "no way (every way seen) at 0 64 0"));
        assertTrue(c.out(7) && !c.out(8));
        assertTrue(c.words().contains("no way (every way seen)"), c.words());
        assertEquals(Act.ASK, c.next(8, new int[]{5, 64, 6}, false, null));
    }
}
