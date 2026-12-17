package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 11 (coal game 2026-12-17: "collect 34 coal" at 97 69 -4 priced as 34 open faces, the vein behind stone gave 0):
 * a vein's blocks with no open face are each charged one cover break (the exposed ones taken first). Hand numbers: 34
 * blocks, 2 exposed: 32 cover breaks of stone.
 */
class VeinPriceTest {
    @AfterEach
    void clear() {
        TestData.clear();
        Tuning.reset();
    }

    /** The planner: a vein of 34 with 2 exposed is priced dearer than one with all 34 exposed, the note says how many were charged. */
    @Test
    void aBuriedVein_isPricedDearerThanAnOpenOne_andTheNoteSaysHowMany() {
        ScenariosTest.world("wooden", "stone");
        NeedChain.Spot open = new NeedChain.Spot(0, 40, 20, 20, "minecraft:coal_ore", 34).withOpen(34);
        NeedChain.Spot buried = new NeedChain.Spot(0, 40, 20, 20, "minecraft:coal_ore", 34).withOpen(2);
        Map<String, Integer> bag = Map.of("minecraft:stone_pickaxe", 1);
        NeedChain.Chain a = NeedChain.resolve("coal", 34, ScenariosTest.w(bag, true, true, Map.of("coal", List.of(open))));
        var t = NeedChain.trace();
        NeedChain.Chain b = NeedChain.traced(t, () -> NeedChain.resolve("coal", 34, ScenariosTest.w(bag, true, true, Map.of("coal", List.of(buried)))));
        assertTrue(a.ok() && b.ok(), a.why() + " / " + b.why());
        assertTrue(b.seconds() > a.seconds(), a.seconds() + " vs " + b.seconds());
        assertTrue(t.lines(0).stream().anyMatch(l -> l.contains("2 of 34 blocks exposed, 32 charged a cover break")), String.join("\n", t.lines(0)));
        Tuning.set("collect.veinKeepsGoing", 0);
        NeedChain.Chain off = NeedChain.resolve("coal", 34, ScenariosTest.w(bag, true, true, Map.of("coal", List.of(buried))));
        assertEquals(a.seconds(), off.seconds(), 1e-9, "off: priced as before");
    }

    /** Review: a covered spot's own block is paid by its dig, not charged again; unknown exposure charges nothing (rule 15). */
    @Test
    void buriedOf_coveredSpotNotTwice_unknownNothing() {
        NeedChain.Spot sp = new NeedChain.Spot(0, 40, 20, 20, "minecraft:coal_ore", 10).withOpen(0);
        assertEquals(10, NeedChain.buriedOf(sp, 10, false));
        assertEquals(9, NeedChain.buriedOf(sp.covered(3, "minecraft:stone"), 10, false));
        assertEquals(0, NeedChain.buriedOf(new NeedChain.Spot(0, 40, 20, 20, "minecraft:coal_ore", 10), 10, false));
        assertEquals(0, NeedChain.buriedOf(sp, 10, true), "a tree is no vein");
    }
}
