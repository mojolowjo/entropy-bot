package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.NeedChain.Chain;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 3 (game 2026-12-22 03:53: "burn 11 light_gray_banner <- 66 light_gray_wool <- 66 light_gray_dye <- 66 oxeye_daisy"):
 * a smelt with no fuel in the bag asks for no flower, for a banner burns no longer than its wool.
 */
class FuelRoutesTest {
    @AfterEach
    void clear() { TestData.clear(); Tuning.reset(); }

    static TestData wool(int redBurns) {
        TestData d = ScenariosTest.world("wooden", "stone");
        d.recipe("red_dye", 1, "poppy").recipe("red_wool", 1, "white_wool", "red_dye").recipe("white_wool", 1, "string", "string", "string", "string");
        d.recipe("red_banner", 1, "red_wool", "red_wool", "red_wool", "red_wool", "red_wool", "red_wool", "stick");
        d.fuel("white_wool", 100).fuel("red_wool", redBurns).fuel("red_banner", 300);
        d.tableItems.add(TestData.id("red_banner"));
        return d.install();
    }

    /** The chain for 24 smelts and every word the planner asked a seen source for. */
    static Chain smelt(Map<String, Integer> bag, Set<String> asked) {
        Map<String, Integer> b = new java.util.HashMap<>(bag);
        b.put("minecraft:raw_iron", 24);
        return NeedChain.resolve("iron_ingot", 24, asking(b, Map.of("minecraft:oak_log", List.of(ScenariosTest.tree(10, 40)),
                "minecraft:white_wool", List.of(new NeedChain.Spot(60, 64, 0, 60, "minecraft:white_wool", 200))), asked));
    }

    /** {@link ScenariosTest#w} with a table and a furnace in reach, noting every word a seen source is asked for. */
    static NeedChain.World asking(Map<String, Integer> bag, Map<String, List<NeedChain.Spot>> seen, Set<String> asked) {
        return FakePaths.paths(new NeedChain.World(bag, true, true, x -> { asked.add(x); return ScenariosTest.lookup(seen, x); }, null, null, null, 0));
    }

    @Test
    void noFuelInTheBagAsksForNoFlower() {
        wool(100);
        Set<String> on = new HashSet<>(), off = new HashSet<>();
        Chain c = smelt(Map.of(), on);
        assertTrue(c.ok() && !c.explore(), c.why());
        assertFalse(on.contains("minecraft:poppy"), "no flower asked: " + on);
        assertTrue(c.dropped().stream().anyMatch(x -> x.contains("never cheaper than burning their input")), "said: " + c.dropped());
        Tuning.set("planner.pruneNeverCheaper", 0);
        Chain o = smelt(Map.of(), off);
        assertTrue(off.contains("minecraft:poppy"), "the switch off prices it as before: " + off);
        assertTrue(c.seconds() <= o.seconds() + 1e-6, "never dearer: " + c.seconds() + " vs " + o.seconds() + "\n" + c.why() + "\n" + o.why());
    }

    /** The banner's one stick (0.5 planks) set the wood measure of 300 ticks: planks were left out of their own class. */
    @Test
    void planksBurnThoughABannerTakesLessWood() {
        wool(100);
        Chain c = smelt(Map.of(), new HashSet<>());
        assertTrue(c.why().contains("planks"), c.why());
        assertTrue(c.dropped().stream().noneMatch(x -> x.startsWith("burn 300 ticks: ") && x.contains("_planks ")), "planks stay in: " + c.dropped());
    }

    @Test
    void redWoolInTheBagStillBurns() {
        wool(100);
        Chain c = smelt(Map.of("minecraft:red_wool", 60), new HashSet<>());
        assertTrue(c.why().contains("burn 48 red_wool"), c.why());
    }

    /** A pack (or a reload) where the dyed wool burns longer: the route comes back by itself. */
    @Test
    void newDataBringsTheRouteBack() {
        wool(100);
        Set<String> asked = new HashSet<>();
        smelt(Map.of(), asked);
        assertFalse(asked.contains("minecraft:poppy"));
        wool(3200);
        smelt(Map.of(), asked);
        assertTrue(asked.contains("minecraft:poppy"), "red wool burns longer than white: " + asked);
    }
}
