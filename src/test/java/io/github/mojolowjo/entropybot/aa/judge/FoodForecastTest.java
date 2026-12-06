package io.github.mojolowjo.entropybot.aa.judge;

import org.junit.jupiter.api.Test;

import static io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.*;
import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 3: the food forecast by hand (floor 7, spare 25 %, the next 60 s, eat at 15 or under). */
class FoodForecastTest {
    static JudgeFacts f(int food, float sat, int carried, double workLeftS, double drainPerS) {
        return new JudgeFacts(0, food, sat, 20, carried, workLeftS, false, true, false, drainPerS, true);
    }

    @Test
    void enoughForTheNextStretchAndTheRestSaysNothing() {
        // 1 point per 20 s: the next 60 s use 3 x 1.25 = 3.75; food 14 -> 10.25, over 7; the rest 120 s needs 7.5, held 7 + 10 bag
        assertEquals(NONE, FoodForecast.at(f(14, 0, 10, 120, 0.05)).call());
    }

    @Test
    void underTheFloorSoonWithFoodInTheBagEats() {
        var v = FoodForecast.at(f(10, 0, 5, 600, 0.05));                   // 10 - 3.75 = 6.25 < 7
        assertEquals(EAT, v.call());
        assertTrue(v.why().contains("under the floor 7"), v.why());
    }

    @Test
    void saturationIsUsedFirst() {
        assertEquals(NONE, FoodForecast.at(f(10, 4, 5, 60, 0.05)).call());    // 3.75 comes out of saturation 4
    }

    @Test
    void aFullBarDoesNotEatEvenUnderTheFloorSoon() {
        // a fast drain: 0.5 per s -> 37.5 in the next 60 s; the bar at 18 has no room for a meal (eat at 15 or under)
        assertEquals(NONE, FoodForecast.at(f(18, 0, 20, 60, 0.5)).call());
    }

    @Test
    void underTheFloorSoonWithAnEmptyBagGetsFood() {
        var v = FoodForecast.at(f(8, 0, 0, 300, 1 / 60.0));                  // 8 - 1.25 = 6.75 < 7
        assertEquals(GET_FOOD, v.call());
        assertTrue(v.why().endsWith("no food in the bag"), v.why());
    }

    @Test
    void notEnoughForTheWholeOrderIsShort() {
        // the next 60 s fine (14 - 3.75), the rest 600 s needs 37.5; held 14 + 10 - 7 = 17
        var v = FoodForecast.at(f(14, 0, 10, 600, 0.05));
        assertEquals(SHORT, v.call());
        assertEquals("not enough food to finish: the rest needs about 37.5, I hold 17.0 above the floor 7", v.why());
    }

    @Test
    void noDrainNoCall() {
        assertEquals(NONE, FoodForecast.at(f(2, 0, 0, 600, Double.NaN)).call());
        assertEquals(NONE, FoodForecast.at(f(2, 0, 0, 600, 0)).call());
    }
}
