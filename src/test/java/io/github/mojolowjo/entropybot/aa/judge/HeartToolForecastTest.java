package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 5: hearts and the pickaxe in the forecast, hand-computed from the game's rules. */
class HeartToolForecastTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    static JudgeFacts body(float hp, int food, int carried, double drain) {
        return new JudgeFacts(0, food, 0f, hp, carried, 600, false, false, false, drain, true);
    }

    static JudgeFacts tool(int left, double wear, double workLeftS) {
        return new JudgeFacts(0, 20, 5f, 20, 10, workLeftS, false, false, false, 0.01, true, left, wear);
    }

    /** Review: a drain not measured yet is no peaceful world: the game's fact says hunger drains. */
    @Test
    void heartsCountBeforeAnyDrainIsMeasured() {
        var f = new JudgeFacts(0, 20, 0f, 8, 0, 600, false, false, false, Double.NaN, true, -1, Double.NaN, true);
        assertEquals(HeartForecast.Call.WAIT, HeartForecast.at(f).call());
    }

    @Test
    void peacefulAndHealthyNeedNothing() {
        assertEquals(HeartForecast.Call.NONE, HeartForecast.at(body(4, 10, 0, Double.NaN)).call());
        assertEquals(HeartForecast.Call.NONE, HeartForecast.at(body(12, 10, 0, 0.01)).call());
    }

    /** Health 8 to 18 at 4 s each = 40 s; health 2 = 64 s, capped at 60. */
    @Test
    void lowHeartsWaitEatThenWaitOrSayIt() {
        var w = HeartForecast.at(body(8, 18, 0, 0.01));
        assertEquals(HeartForecast.Call.WAIT, w.call());
        assertEquals(40, w.waitS(), 1e-9);
        assertEquals(60, HeartForecast.at(body(2, 20, 0, 0.01)).waitS(), 1e-9);
        assertEquals(HeartForecast.Call.EAT_WAIT, HeartForecast.at(body(8, 12, 6, 0.01)).call());   // 12 + 6 = 18: regeneration
        var shortFood = HeartForecast.at(body(8, 12, 5, 0.01));                                       // 17: one bite heals nothing
        assertEquals(HeartForecast.Call.LOW, shortFood.call());
        assertTrue(shortFood.why().contains("too little food"), shortFood.why());
        var low = HeartForecast.at(body(8, 12, 0, 0.01));
        assertEquals(HeartForecast.Call.LOW, low.call());
        assertTrue(low.why().endsWith("I cannot heal"), low.why());
    }

    /** Wear 0.5 a second: the next 60 s x 1.25 use 37.5. 30 left = new now; 100 left with 600 s of work (375) = short. */
    @Test
    void aPickaxeIsMadeWhenTheNextStretchWouldBreakIt() {
        assertEquals(ToolForecast.Call.NEW_TOOL, ToolForecast.at(tool(30, 0.5, 600)).call());
        assertEquals(ToolForecast.Call.SHORT, ToolForecast.at(tool(100, 0.5, 600)).call());
        assertEquals(ToolForecast.Call.NONE, ToolForecast.at(tool(400, 0.5, 600)).call());
        assertEquals(ToolForecast.Call.NONE, ToolForecast.at(tool(30, Double.NaN, 600)).call());
        assertEquals(ToolForecast.Call.NONE, ToolForecast.at(tool(-1, 0.5, 600)).call());
    }

    @Test
    void wearIsMeasuredOnlyOverLongEnoughAndWithoutANewPickaxe() {
        assertEquals(0.5, ToolForecast.wear(100, 70, 60), 1e-9);
        assertTrue(Double.isNaN(ToolForecast.wear(100, 90, 10)));       // under judge.wearMinS 30
        assertTrue(Double.isNaN(ToolForecast.wear(100, 131, 60)));      // a new one came in
    }
}
