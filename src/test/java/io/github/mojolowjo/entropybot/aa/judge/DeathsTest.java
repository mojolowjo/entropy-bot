package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment 9 (m0j Q6 + decision 6): carry on after a cheap death, ask after a costly one, stop at the second on one order. */
class DeathsTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    @Test
    void cheapDeath_carriesOn_secondOnTheSameOrder_stops() {
        Deaths d = new Deaths();
        Deaths.Verdict v = d.died("goal.iron", 40, 0, "fell from a high place");
        assertEquals(Deaths.Call.CARRY_ON, v.call());
        assertEquals("died (fell from a high place); carrying on with goal.iron from what I have", v.why());
        assertEquals(Deaths.Call.STOP, d.died("goal.iron", 40, 0, null).call());
        assertEquals(Deaths.Call.CARRY_ON, d.died("goal.coal", 40, 0, null).call(), "deaths count per order");
    }

    @Test
    void b7_aLongWalkBackOrLostGear_asks() {
        Deaths d = new Deaths();
        Deaths.Verdict v = d.died("goal.diamond", 3000, 0, "lava");
        assertEquals(Deaths.Call.ASK, v.call());
        assertTrue(v.why().startsWith("died (lava); the way back is 3000 blocks. Go back on?"), v.why());
        assertEquals(Deaths.Call.ASK, new Deaths().died("goal.a", 20, 2, null).call());
        assertEquals(Deaths.Call.ASK, new Deaths().died("goal.a", -1, 0, null).call(), "another dimension");
        assertEquals(Deaths.Call.CARRY_ON, new Deaths().died(null, 3000, 3, null).call(), "no order: nothing to ask about");
    }
}
