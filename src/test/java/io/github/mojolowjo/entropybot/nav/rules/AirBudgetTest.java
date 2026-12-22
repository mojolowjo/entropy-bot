package io.github.mojolowjo.entropybot.nav.rules;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 3: a breath in ticks, by the game's rules (1 unit a tick, respiration skips some; 4 back a tick in air). */
class AirBudgetTest {
    @Test void aPlainBodyHasTwelveSecondsPastItsReserve() {
        AirBudget b = AirBudget.of(300, 300, 0, 3);
        assertEquals(240, b.full(), 1e-9);                                    // 300 - 60
        assertEquals(240, b.now(), 1e-9);
        assertEquals(300, b.toNone(), 1e-9);
        assertTrue(b.isFull());
        assertEquals(60, b.fillTicks(240), 1e-9);                             // 240 units at 4 a tick
        assertEquals(40, b.gained(10), 1e-9);
    }

    /** Respiration n skips a loss with chance 1 - 1/(n+1): 3 levels last four times as long, and fill as fast. */
    @Test void respirationStretchesTheBreath() {
        assertEquals(480, AirBudget.of(300, 300, 1, 3).full(), 1e-9);
        AirBudget b = AirBudget.of(300, 300, 3, 3);
        assertEquals(960, b.full(), 1e-9);
        assertEquals(60, b.fillTicks(960), 1e-9);
    }

    @Test void theReserveIsNeverCountedAndNothingGoesUnderZero() {
        AirBudget b = AirBudget.of(40, 300, 0, 3);
        assertEquals(0, b.now(), 1e-9);
        assertEquals(40, b.toNone(), 1e-9);
        assertEquals(0, AirBudget.of(-20, 300, 0, 3).toNone(), 1e-9);
    }

    /** What a kept price is dropped on: not the air left. */
    @Test void theAirLeftIsNotAFixedPart() {
        assertEquals(AirBudget.of(300, 300, 0, 3).fixed(), AirBudget.of(20, 300, 0, 3).fixed());
        assertNotEquals(AirBudget.of(300, 300, 0, 3).fixed(), AirBudget.of(300, 300, 1, 3).fixed());
    }
}
