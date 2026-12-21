package io.github.mojolowjo.entropybot.aa.brain;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Test tooling: the game-play clock is the wall clock by default and 50 ms a client tick with clock.gameTicks 1. */
class GameClockTest {
    @AfterEach
    void clear() {
        GameClock.testWall(null);
        Tuning.reset();
    }

    @Test
    void theWallClockByDefault_ticksWhenSwitched_neverBackwards() {
        long[] wall = {1_000_000};
        GameClock.testWall(() -> wall[0]);
        GameClock.tick();
        assertFalse(GameClock.ticking());
        wall[0] += 700;
        assertEquals(1_000_700, GameClock.ms(), "off: the wall clock");

        Tuning.set("clock.gameTicks", 1);
        GameClock.tick();                                  // the switch, and its first tick
        assertTrue(GameClock.ticking());
        assertEquals(1_000_700 + 50, GameClock.ms());
        for (int i = 0; i < 199; i++) GameClock.tick();   // 200 ticks in all: 10 s of game play
        wall[0] += 1000;                                   // in one wall second (tick rate 200)
        assertEquals(1_000_700 + 10_000, GameClock.ms(), "10 s of game play, whatever the wall says");

        Tuning.set("clock.gameTicks", 0);
        GameClock.tick();
        assertFalse(GameClock.ticking());
        assertEquals(1_000_700 + 10_000, GameClock.ms(), "switched off: continuous, the 9 s gained are kept");
        wall[0] += 500;
        assertEquals(1_000_700 + 10_500, GameClock.ms(), "and the wall clock's pace again");
        assertTrue(GameClock.line().contains("kept from a ticking spell"), GameClock.line());
    }

    /** A wait for the server's answer is stretched by the rate the client REACHES, never more than the rate asked. */
    @Test
    void anAnswerWaitFollowsTheMeasuredRate() {
        long[] wall = {5_000_000};
        GameClock.testWall(() -> wall[0]);
        assertEquals(30, GameClock.latencyTicks(30), "20 a second: unchanged");
        GameClock.clientRate = 200;
        assertEquals(300, GameClock.latencyTicks(30), "nothing measured yet: the rate asked");
        GameClock.tick();                                  // the window starts
        for (int i = 0; i < 40; i++) GameClock.tick();    // a heavy second: 40 ticks
        wall[0] += 1000;
        GameClock.tick();                                  // the second is full: 41 ticks counted
        assertEquals(41.0, GameClock.measuredRate(), 0.01);
        assertEquals(62, GameClock.latencyTicks(30), "30 ticks at 20 a second = 1.5 s = 62 ticks at 41 a second, not 300");
        for (int i = 0; i < 9; i++) GameClock.tick();     // a second at 10 ticks: slower than the game's own 20
        wall[0] += 1000;
        GameClock.tick();
        assertEquals(30, GameClock.latencyTicks(30), "under 20 a second: never shorter than written");
    }

    /** Save points: a loaded game's clock goes on from the saved time, in both modes and across a switch. */
    @Test
    void aLoadedClock_goesOnFromTheSavedTime() {
        long[] wall = {9_000_000};
        GameClock.testWall(() -> wall[0]);
        GameClock.restore(1_000_000);
        wall[0] += 300;
        assertEquals(1_000_300, GameClock.ms(), "behind the wall clock, at its pace");
        Tuning.set("clock.gameTicks", 1);
        GameClock.tick();
        assertEquals(1_000_350, GameClock.ms(), "the switch is continuous");
        GameClock.restore(2_000_000);
        GameClock.tick();
        assertEquals(2_000_050, GameClock.ms());
        Tuning.set("clock.gameTicks", 0);
        GameClock.tick();
        assertEquals(2_000_050, GameClock.ms(), "and back to the wall's pace, still behind it");
    }
}
