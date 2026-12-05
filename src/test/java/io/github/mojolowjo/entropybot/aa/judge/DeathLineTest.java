package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.judge.DeathLine.Body;
import io.github.mojolowjo.entropybot.aa.judge.DeathLine.Call;
import io.github.mojolowjo.entropybot.aa.judge.DeathLine.Move;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 4: the death line's rule, with hand-computed numbers from the game's damage rules. */
class DeathLineTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    static Body water(float hp, int air, int waterAbove) {
        return new Body(hp, air, 300, true, waterAbove, false, false, false, false, 0, -1, false);
    }

    @Test
    void calmIsNone() {
        assertFalse(DeathLine.at(Body.calm(20)).fires());
        assertFalse(DeathLine.at(null).fires());
    }

    @Test
    void lavaAlwaysFiresAndFireBlockToo() {
        var v = DeathLine.at(new Body(20, 300, 300, false, -1, true, false, true, false, 0, -1, false));
        assertEquals(Call.LAVA, v.call());
        assertEquals(Move.OUT_OF_HEAT, v.move());
        assertEquals(Call.FIRE, DeathLine.at(new Body(20, 300, 300, false, -1, false, true, true, false, 0, -1, false)).call());
    }

    /** Burning off the fire block: 8 s x 1 = 8; with keepHp 4, health 12 fires, 12.5 does not. Nothing to do: say it. */
    @Test
    void burningFiresOnlyWhenTheBurnWouldLeaveUnderTheKeep() {
        assertFalse(DeathLine.at(new Body(12.5f, 300, 300, false, -1, false, false, true, false, 0, -1, false)).fires());
        var v = DeathLine.at(new Body(12, 300, 300, false, -1, false, false, true, false, 0, -1, false));
        assertEquals(Call.FIRE, v.call());
        assertEquals(Move.NONE, v.move());
    }

    /** 6 water cells above: 6 / 2 = 3 s x 1.25 = 3.75 + 3 margin = 6.75 s; air 140 ticks = 7 s calm, 130 = 6.5 s fires. */
    @Test
    void airFiresWhenTheSwimUpNoLongerFits() {
        assertFalse(DeathLine.at(water(20, 140, 6)).fires());
        var v = DeathLine.at(water(20, 130, 6));
        assertEquals(Call.AIR, v.call());
        assertEquals(Move.UP_TO_AIR, v.move());
        assertTrue(v.why().startsWith("air 6.5 s, the way up needs 6.8 s (6 water above)"), v.why());
    }

    @Test
    void airWithNoAirStraightUpUsesTheBlindLineAndZeroAirAlwaysFires() {
        assertFalse(DeathLine.at(water(20, 170, -1)).fires());      // 8.5 s > 8
        assertEquals(Call.AIR, DeathLine.at(water(20, 160, -1)).call());
        assertEquals(Call.AIR, DeathLine.at(water(20, 0, 1)).call());
        assertTrue(DeathLine.at(water(20, 0, 1)).why().startsWith("drowning"));
    }

    /** Fall damage = blocks past 3, rounded up: 10 + 13 = 23 blocks = 20 damage = dead at 20 health; into water none. */
    @Test
    void aKillingFallIsSaidWithNoMove() {
        assertEquals(0, DeathLine.fallDamage(3));
        assertEquals(1, DeathLine.fallDamage(3.2));
        var v = DeathLine.at(new Body(20, 300, 300, false, -1, false, false, false, true, 10, 13, false));
        assertEquals(Call.FALL, v.call());
        assertEquals(Move.NONE, v.move());
        assertFalse(DeathLine.at(new Body(20, 300, 300, false, -1, false, false, false, true, 10, 12, false)).fires());
        assertFalse(DeathLine.at(new Body(20, 300, 300, false, -1, false, false, false, true, 10, 13, true)).fires());
    }

    /** The route's drop setting (fall = setting + 1): health 20 keeps the default 3; health 4.5 with keep 4 -> 2. */
    @Test
    void maxDropKeepsTheHeartsTheLandingMustLeave() {
        assertEquals(3, DeathLine.maxDrop(3, 20));
        assertEquals(3, DeathLine.maxDrop(3, 5));       // fall 4 = 1 damage, leaves 4
        assertEquals(2, DeathLine.maxDrop(3, 4.5f));    // fall 3 = free
        assertEquals(2, DeathLine.maxDrop(3, 1));
        Tuning.set("judge.keepHp", 0);
        assertEquals(3, DeathLine.maxDrop(3, 1));
    }

    @Test
    void lavaComesBeforeAir() {
        assertEquals(Call.LAVA, DeathLine.at(new Body(20, 0, 300, true, 2, true, false, true, false, 0, -1, false)).call());
    }
}
