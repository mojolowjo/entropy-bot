package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Judgment step 6a (stress test B1): hearts falling with no known cause send the bot back along its own trail. Hand
 * numbers: judge.lossHp 3 in judge.lossWindowS 6 s, steady 3 s, keepHp 4; senses every 0.5 s.
 */
class HeartLossTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    long t = 1_000_000;
    final HeartLoss h = new HeartLoss();

    /** Walk east along x at y 64, one cell a sense, health steady, from x0 to x1. */
    void walk(int x0, int x1, float hp) {
        for (int x = x0; x <= x1; x++) {
            h.sample(t, hp, x, 64, 0, false);
            t += 500;
        }
    }

    @Test
    void theModdedSaw_heartsFallWithNoKnownCause_backToTheLastSteadyCell() {
        walk(0, 20, 20);                                    // 10 s of steady walking: x 0..20
        // B1: at x 21 a saw (or cactus, berry bush, radiation...) takes 1 a sense; no list knows it
        h.sample(t, 19, 21, 64, 0, false); t += 500;
        assertFalse(h.check(t).fires(), "1 health is not yet the rule");
        h.sample(t, 18, 21, 64, 0, false); t += 500;
        h.sample(t, 17, 21, 64, 0, false);
        DeathLine.Verdict v = h.check(t);
        assertEquals(DeathLine.Call.HURT, v.call());
        assertEquals(DeathLine.Move.BACK_TO_STEADY, v.move());
        // the cells of the 3 s before the first drop (x 15..20) may be next to it: the way back is x 14
        assertArrayEquals(new int[]{14, 64, 0}, h.steadySpot());
        assertTrue(v.why().startsWith("losing hearts and I don't know why (3.0 health in 6 s, health 17.0)"), v.why());
        assertEquals(1, h.hazards().size(), "the cell is marked once per run of losses");
        assertEquals(21, h.hazards().get(0).x());
        h.check(t);
        assertEquals(1, h.hazards().size());
    }

    @Test
    void aKnownCauseIsTheDeathLinesOwn_notThisRule() {
        walk(0, 10, 20);
        for (int i = 0; i < 6; i++) { h.sample(t, 19 - i, 11, 64, 0, true); t += 500; }   // lava, fire, drowning, starving, a fall
        assertFalse(h.check(t).fires());
        assertEquals(0.0, h.unknownLoss());
    }

    @Test
    void slowLossOutsideTheWindowDoesNotFire_butAnyLossAtTheKeptHeartsDoes() {
        walk(0, 10, 20);
        float hp = 20;
        for (int i = 0; i < 5; i++) {                      // 1 health every 7 s: never 3 in 6 s
            hp -= 1;
            h.sample(t, hp, 11, 64, 0, false);
            assertFalse(h.check(t).fires(), "at " + hp);
            for (int k = 0; k < 14; k++) { t += 500; h.sample(t, hp, 11, 64, 0, false); }
        }
        HeartLoss low = new HeartLoss();
        low.sample(t, 5, 0, 64, 0, false);
        low.sample(t + 500, 4, 0, 64, 0, false);            // judge.keepHp: one unknown point is enough
        assertTrue(low.check(t + 500).fires());
        assertEquals(DeathLine.Move.NONE, low.check(t + 500).move(), "no trail yet: say it");
    }

    @Test
    void healthHoldingAgainEndsIt_andTheHazardExpires() {
        walk(0, 10, 20);
        h.sample(t, 18, 11, 64, 0, false); t += 500;
        h.sample(t, 16, 11, 64, 0, false);
        assertTrue(h.check(t).fires());
        for (int i = 0; i < 13; i++) { t += 500; h.sample(t, 16, 5, 64, 0, false); }   // back at x 5, 6.5 s steady
        assertFalse(h.check(t).fires());
        assertEquals(1, h.hazards().size());
        t += (long) (HeartLoss.hazardS() * 1000) + 1000;
        h.sample(t, 16, 5, 64, 0, false);
        assertTrue(h.hazards().isEmpty());
    }

    @Test
    void review_oneWayBackPerRun_andATeleportStartsTheTrailAgain() {
        walk(0, 20, 20);
        h.sample(t, 18, 21, 64, 0, false); t += 500;
        h.sample(t, 16, 21, 64, 0, false);
        DeathLine.Verdict v = h.check(t);
        assertTrue(v.why().endsWith("back to 14 64 0"), v.why());
        for (int x = 20; x >= 14; x--) { t += 500; h.sample(t, 16, x, 64, 0, false); assertTrue(x == 14 || h.check(t).fires()); }
        assertFalse(h.check(t).fires(), "at the steady cell the run is over: no walking further back");
        t += 500;
        h.sample(t, 16, 500, 64, 500, false);              // a teleport (or a respawn)
        assertNull(h.steadySpot());
    }
}
