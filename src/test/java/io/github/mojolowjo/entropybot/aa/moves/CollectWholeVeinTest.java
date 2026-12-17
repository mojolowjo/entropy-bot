package io.github.mojolowjo.entropybot.aa.moves;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 11 (coal game 2026-12-17, runs/todo-07a/05-coal-b 00:52:00-00:52:07): "collect 35 coal" at -16 22 -62 - Baritone's
 * vein had a vein of 17, broke one, "none in view (12 of 17 blocks of the vein not in view, left)", the step failed "short
 * by 34 of 35" and the near-collect fact held the vein; 01:02:01 "collect 34 coal" at 97 69 -4 got 0 of 34. The fix: a
 * short vein end with blocks of the vein still known is a price fact on the next block (walk to an exposed one, a covered
 * mark and a dig to a buried one); the vein is held only when a later round gains nothing, at the round cap, or when a dig
 * to it is refused. Hand numbers: a fake vein of 17 in a row along x under stone, 5 taken a round: 5 + 5 + 5 + 2 = 17 in 4
 * rounds.
 */
class CollectWholeVeinTest {
    @BeforeEach
    void clear() {
        FactChange.clear();
        Tuning.reset();
    }

    @AfterEach
    void after() {
        FactChange.clear();
        Tuning.reset();
        TestData.clear();
    }

    /** A fake world: ore at the {@code ore} cells, air at the {@code air} cells, stone everywhere else (all loaded). */
    static final class World implements CollectHand.VeinWorld {
        final Set<String> ore = new HashSet<>(), air = new HashSet<>();

        static String k(int x, int y, int z) { return x + "," + y + "," + z; }

        @Override public Boolean vein(int x, int y, int z) { return ore.contains(k(x, y, z)); }
        @Override public Boolean open(int x, int y, int z) { return air.contains(k(x, y, z)) || y > 70; }

        /** The vein takes this cell: air now. */
        void take(int[] c) {
            ore.remove(k(c[0], c[1], c[2]));
            air.add(k(c[0], c[1], c[2]));
        }
    }

    /** The cover marks the store took. */
    static final class Marks implements CollectHand.Cover {
        final List<String> marked = new ArrayList<>();

        @Override public boolean mark(int x, int y, int z, String why) { return marked.add(x + " " + y + " " + z); }
    }

    /** The 05-coal-b vein: 17 ore cells in a row from -16 22 -62 along x, all under stone, the bot standing in air at -17 22 -62. */
    static World vein17() {
        World w = new World();
        for (int i = 0; i < 17; i++) w.ore.add(World.k(-16 + i, 22, -62));
        w.air.add(World.k(-17, 22, -62));
        w.air.add(World.k(-17, 23, -62));
        return w;
    }

    static final int[] FEET = {-17, 22, -62};

    @Test
    void aShortEndWithKnownBlocksLeft_isAPriceFactOnTheNextBlock_noNearCollect() {
        World w = vein17();
        Marks m = new Marks();
        VeinRounds r = new VeinRounds();
        w.take(new int[]{-16, 22, -62});       // the one in view went; the next (-15) is now exposed (its face on the taken cell)
        Step.Collect spot = new Step.Collect("coal", 35, new int[]{-16, 22, -62});
        String why = CollectHand.veinShort(spot, "none in view (12 of 17 blocks of the vein not in view, left)", FEET, "collect 35 coal", 1, 35, w, m, r);
        assertNotNull(why);
        FactChange.Fact f = FactChange.take();
        assertTrue(f.price(), "a price fact, no strike: " + f.key());
        assertEquals("price vein next -15 22 -62", f.key().replace(FactChange.PRICE, "price "), f.key());
        assertTrue(why.contains("took 1") && why.contains("16 known blocks of the vein left: walking to -15 22 -62 next (round 2 of at most 12)"), why);
        assertTrue(m.marked.isEmpty(), "an exposed block is no cover mark");
    }

    @Test
    void aBuriedNextBlock_isMarkedCovered_andTheCoveredPriceFactSaysTheDig() {
        World w = vein17();
        Marks m = new Marks();
        Step.Collect spot = new Step.Collect("coal", 34, new int[]{-16, 22, -62});
        // 97 69 -4 shape: nothing taken, every cell of the vein behind stone except the first, whose face is the bot's air
        w.ore.remove(World.k(-16, 22, -62));      // say the first was never ore: the rest has no open face at all
        String why = CollectHand.veinShort(spot, "none in view", FEET, "collect 34 coal", 0, 34, w, m, new VeinRounds());
        FactChange.Fact f = FactChange.take();
        assertTrue(f.price() && f.key().endsWith("covered -15 22 -62"), f.key());
        assertEquals(List.of("-15 22 -62"), m.marked);
        assertTrue(why.contains("16 known blocks of the vein left behind stone: digging to -15 22 -62 next"), why);
    }

    @Test
    void aShortEndWithNoKnownBlockLeft_holdsNothing_andRePrices() {
        World w = new World();
        Step.Collect spot = new Step.Collect("coal", 6, new int[]{60, 63, 187});
        String why = CollectHand.veinShort(spot, "cluster 6 blocks: picked up 1 of 6", FEET, "collect 6 coal", 1, 6, w, new Marks(), new VeinRounds());
        FactChange.Fact f = FactChange.take();
        assertTrue(f.price(), f.key());
        assertFalse(f.key().startsWith("source"), "no near-collect hold");
        assertTrue(why.contains("no known block of the vein at 60 63 187 left"), why);
    }

    @Test
    void aFakeVeinOf17_fiveInViewARound_isTakenWholeInFourRounds_noHoldNoStrike() {
        World w = vein17();
        Marks m = new Marks();
        VeinRounds r = new VeinRounds();
        int[] at = {-16, 22, -62};
        int got = 0, rounds = 0;
        while (true) {
            // the vein takes up to 5 of the cells nearest the priced spot (what is in view from there)
            List<int[]> left = CollectHand.veinLeft(w, at, Tuning.i("collect.veinReach"));
            int[] from = at;
            left.sort(java.util.Comparator.comparingDouble(c -> VeinRounds.dist(c, from)));
            int took = Math.min(5, left.size());
            for (int i = 0; i < took; i++) w.take(left.get(i));
            got += took;
            rounds++;
            if (got >= 17) break;
            Step.Collect spot = new Step.Collect("coal", 17 - got + took, at);
            String why = CollectHand.veinShort(spot, "none in view", at, "collect coal", took, 17 - got + took, w, m, r);
            FactChange.Fact f = FactChange.take();
            assertNotNull(f, why);
            assertTrue(f.price(), "round " + rounds + ": no strike, no hold: " + f.key() + " - " + why);
            String[] p = f.key().split(" ");
            int n = p.length;
            at = new int[]{Integer.parseInt(p[n - 3]), Integer.parseInt(p[n - 2]), Integer.parseInt(p[n - 1])};   // the planner's next spot
            assertTrue(rounds < 10, "bounded");
        }
        assertEquals(17, got);
        assertEquals(4, rounds, "5 + 5 + 5 + 2");
    }

    @Test
    void aLaterRoundThatGainedNothing_holdsTheVein_withTheNumbers() {
        World w = vein17();
        VeinRounds r = new VeinRounds();
        Step.Collect first = new Step.Collect("coal", 35, new int[]{-16, 22, -62});
        w.take(new int[]{-16, 22, -62});
        CollectHand.veinShort(first, "none in view", FEET, "collect 35 coal", 1, 35, w, new Marks(), r);
        FactChange.take();
        Step.Collect second = new Step.Collect("coal", 34, new int[]{-15, 22, -62});
        String why = CollectHand.veinShort(second, "none in view", FEET, "collect 34 coal", 0, 34, w, new Marks(), r);
        FactChange.Fact f = FactChange.take();
        assertEquals("source " + NeedChain.nearKey("coal", new int[]{-15, 22, -62}), f.key(), why);
        assertTrue(why.contains("vein at -16 22 -62 held after 2 rounds: last round gained 0 (none in view), 16 known blocks left, 1 taken"), why);
        assertEquals(0, r.size(), "forgotten once held");
    }

    @Test
    void theRoundCap_holdsTheVeinOnce() {
        Tuning.set("collect.veinRounds", 2);
        World w = vein17();
        VeinRounds r = new VeinRounds();
        w.take(new int[]{-16, 22, -62});
        CollectHand.veinShort(new Step.Collect("coal", 35, new int[]{-16, 22, -62}), "none in view", FEET, "collect 35 coal", 1, 35, w, new Marks(), r);
        assertTrue(FactChange.take().price());
        w.take(new int[]{-15, 22, -62});
        String why = CollectHand.veinShort(new Step.Collect("coal", 34, new int[]{-15, 22, -62}), "none in view", FEET, "collect 34 coal", 1, 34, w, new Marks(), r);
        assertTrue(FactChange.take().key().startsWith("source near collect"), why);
        assertTrue(why.contains("held after 2 rounds: collect.veinRounds 2 reached"), why);
    }

    @Test
    void aRefusedDigToAVeinBlock_holdsTheVeinOnce_withTheReason() {
        World w = vein17();
        VeinRounds r = new VeinRounds();
        w.ore.remove(World.k(-16, 22, -62));
        CollectHand.veinShort(new Step.Collect("coal", 34, new int[]{-16, 22, -62}), "none in view", FEET, "collect 34 coal", 0, 34, w, new Marks(), r);
        FactChange.take();
        assertTrue(CollectHand.digRefused(r, -15, 22, -62, "error: keep-out at -15 23 -62"));
        FactChange.Fact f = FactChange.take();
        assertTrue(f.key().startsWith("source near collect coal"), f.key());
        assertTrue(f.text().contains("the dig to -15 22 -62 was refused (error: keep-out at -15 23 -62)"), f.text());
        assertFalse(CollectHand.digRefused(r, -15, 22, -62, "again"), "held once");
    }

    @Test
    void offSwitch_theFirstShortEndHoldsTheVeinAsBefore() {
        Tuning.set("collect.veinKeepsGoing", 0);
        World w = vein17();
        Step.Collect spot = new Step.Collect("coal", 35, new int[]{-16, 22, -62});
        assertNull(CollectHand.veinShort(spot, "none in view", FEET, "collect 35 coal", 1, 35, w, new Marks(), new VeinRounds()));
        assertNull(FactChange.take(), "nothing said: the old end runs");
        String old = CollectHand.veinNoneInView(spot, "none in view", FEET, "collect 35 coal", 1, 35);
        assertNotNull(old);
        assertEquals("source " + NeedChain.nearKey("coal", spot.at()), FactChange.take().key());
    }

    @Test
    void anotherEndOrTheWantMet_isNotThisRule() {
        World w = vein17();
        Step.Collect spot = new Step.Collect("coal", 3, new int[]{-16, 22, -62});
        assertNull(CollectHand.veinShort(spot, "none in view", FEET, "collect 3 coal", 3, 3, w, new Marks(), new VeinRounds()), "the want met");
        assertNull(CollectHand.veinShort(spot, "blocked by lava", FEET, "collect 3 coal", 1, 3, w, new Marks(), new VeinRounds()), "another end");
        assertNull(FactChange.take());
    }

    // ---- addendum 1: the walk before the vein ----

    /** Rerun C 05:27:45: the walk ended at -17 22 -63, out of the goal of -16 23 -62, 2 m off: the vein starts from there. */
    @Test
    void aWalkThatEnded2mFromTheVein_startsTheVein() {
        World w = new World();
        for (int i = 0; i < 29; i++) w.ore.add(World.k(-16 + i % 6, 23 + i / 6, -62));
        Step.Collect spot = new Step.Collect("coal", 29, new int[]{-16, 23, -62});
        assertTrue(CollectHand.nearVein(spot, new int[]{-17, 22, -63}, w));
        assertFalse(CollectHand.nearVein(spot, new int[]{-40, 22, -63}, w), "24 m off: not near");
        Tuning.set("collect.veinKeepsGoing", 0);
        assertFalse(CollectHand.nearVein(spot, new int[]{-17, 22, -63}, w), "off: the goal test alone, as before");
    }

    /** Rerun C 05:26:02: the walk to 0 38 -39 ended 10 m short (CALC_FAILED), the vein known: a price fact, no hold. */
    @Test
    void aWalk10mShort_withKnownBlocks_isAPriceFact_noHold() {
        World w = new World();
        for (int i = 0; i < 5; i++) w.ore.add(World.k(i, 38, -39));
        w.air.add(World.k(0, 39, -39));               // the priced block's top is open
        Step.Collect spot = new Step.Collect("coal", 29, new int[]{0, 38, -39});
        VeinRounds r = new VeinRounds();
        String why = CollectHand.veinWalkEnd(spot, new int[]{9, 36, -42}, "collect 29 coal", "CALC_FAILED 1 ticks ago", w, new Marks(), r);
        FactChange.Fact f = FactChange.take();
        assertTrue(f.price(), f.key() + " - " + why);
        assertTrue(why.contains("took 0 (the walk to the priced spot ended 10 m from it (CALC_FAILED 1 ticks ago))") && why.contains("5 known blocks of the vein left"), why);
        assertFalse(why.contains("walking to 0 38 -39 next"), "not the spot the walk could not reach: " + why);
        // a second short walk in a row: the hold, with its numbers
        String again = CollectHand.veinWalkEnd(spot, new int[]{9, 36, -42}, "collect 29 coal", "CALC_FAILED 1 ticks ago", w, new Marks(), r);
        FactChange.Fact h = FactChange.take();
        assertEquals("source " + NeedChain.nearKey("coal", spot.at()), h.key(), again);
        assertTrue(again.contains("vein at 0 38 -39 held after 2 rounds: two rounds in a row gained 0") && again.contains("5 known blocks left, 0 taken"), again);
    }

    /** One short walk after a round that gained blocks is no hold (twice in a row only). */
    @Test
    void aShortWalkAfterAGainingRound_isNoHold() {
        World w = vein17();
        VeinRounds r = new VeinRounds();
        w.take(new int[]{-16, 22, -62});
        w.take(new int[]{-15, 22, -62});
        CollectHand.veinShort(new Step.Collect("coal", 35, new int[]{-16, 22, -62}), "none in view", FEET, "collect 35 coal", 2, 35, w, new Marks(), r);
        assertTrue(FactChange.take().price());
        String why = CollectHand.veinWalkEnd(new Step.Collect("coal", 33, new int[]{-14, 22, -62}), new int[]{-30, 22, -62}, "collect 33 coal", null, w, new Marks(), r);
        assertTrue(FactChange.take().price(), why);
    }

    /** Off: the old walk-short hold. */
    @Test
    void offSwitch_aShortWalkHoldsAsBefore() {
        Tuning.set("collect.veinKeepsGoing", 0);
        Step.Collect spot = new Step.Collect("coal", 29, new int[]{0, 38, -39});
        CollectHand.veinWalkEnd(spot, new int[]{9, 36, -42}, "collect 29 coal", "CALC_FAILED", vein17(), new Marks(), new VeinRounds());
        assertEquals("source " + NeedChain.nearKey("coal", spot.at()), FactChange.take().key());
    }
}
