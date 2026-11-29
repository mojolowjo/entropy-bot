package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.map.RecipeMap.Why;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The bottom-up recipe map (brain plan 5b): m0j's cases first. */
class RecipeMapTest {
    /** m0j: double and triple ingots with breakdown loops, and three ways to the block. */
    static MapFixtures iron() {
        return new MapFixtures().raw("ingot")
                .r("double", "double", 1, 2, "ingot")
                .r("double_break", "ingot", 2, "double")
                .r("triple", "triple", 1, 3, "ingot")
                .r("triple_break", "ingot", 3, "triple")
                .r("block_plain", "block", 1, 9, "ingot")
                .r("block_mixed", "block", 1, 4, "double", "ingot")
                .r("block_triple", "block", 1, 3, "triple")
                .r("block_break", "ingot", 9, "block");
    }

    @Test
    void ironAlwaysNineIngotsPlainRecipeWithEmptyBag() {
        RecipeMap m = iron().build();
        assertNull(MapBuilder.check(m));
        assertEquals(9.0, m.price("block").raw(), 1e-9);
        assertEquals("block_plain", m.price("block").recipe(), "1 craft beats 4");
        assertEquals(1.0, m.price("block").steps(), 1e-9);
        assertTrue(m.price("ingot").isRaw(), "the breakdowns never beat the raw ingot");
        assertEquals(2.0, m.price("double").raw(), 1e-9);
        assertEquals(3.0, m.price("triple").raw(), 1e-9);
        assertTrue(m.deadEnds().isEmpty());
        assertTrue(m.multiplying().isEmpty());
        assertEquals("block_plain", m.pick("block", Map.of()).recipe());
    }

    @Test
    void ironBagDecidesTheWay() {
        RecipeMap m = iron().build();
        var three = m.pick("block", Map.of("triple", 3));
        assertEquals("block_triple", three.recipe());
        assertEquals(0.0, three.rawSpend(), 1e-9);
        var four = m.pick("block", Map.of("double", 4));
        assertEquals("block_mixed", four.recipe());
        assertEquals(1.0, four.rawSpend(), 1e-9, "only the one ingot is left to get");
        var nine = m.pick("block", Map.of("ingot", 9));
        assertEquals("block_plain", nine.recipe());
    }

    @Test
    void pureLoopIsANamedDeadEnd() {
        RecipeMap m = new MapFixtures().r("a", "a", 1, "b").r("b", "b", 1, "a").build();
        assertNull(m.price("a"));
        assertNull(m.price("b"));
        assertEquals(Why.LOOP, m.deadEnd("a").why());
        assertEquals(Why.LOOP, m.deadEnd("b").why());
        assertEquals("a loop with no raw way in (a, b)", m.why("a"));
    }

    @Test
    void selfOnlyNoSourceAndNeedsAreSaid() {
        RecipeMap m = new MapFixtures().raw("x")
                .r("self", "c", 1, "c")
                .r("e", "e", 1, "f")
                .r("g", "g", 1, "c", "x")
                .r("a", "a", 1, "b").r("b", "b", 1, "a").r("h", "h", 1, "a", "x")
                .build();
        assertEquals(Why.LOOP, m.deadEnd("c").why(), "made only from itself");
        assertEquals(Why.NO_SOURCE, m.deadEnd("f").why());
        assertEquals(Why.NEEDS, m.deadEnd("e").why());
        assertEquals("needs f, no recipe and no raw source", m.why("e").replace("f: ", ""));
        assertEquals("needs c, a loop with no raw way in (c)", m.why("g"));
        assertEquals("needs a, a loop with no raw way in (a, b)", m.why("h"));
        assertNull(MapBuilder.check(m));
    }

    @Test
    void loopWithARawWayInIsPriced() {
        RecipeMap m = new MapFixtures().raw("x").r("a", "a", 1, "b").r("b", "b", 1, "a").r("a2", "a", 1, "x").build();
        assertEquals(1.0, m.price("a").raw(), 1e-9);
        assertEquals(1.0, m.price("b").raw(), 1e-9);
        assertEquals("a2", m.price("a").recipe());
        assertNull(MapBuilder.check(m));
    }

    /** m0j: overshoot on purpose (200 levels, past any search depth), and every level breaks back down: a loop at each step. */
    @Test
    void longChainWithALoopAtEveryLevel() {
        int levels = 200;
        MapFixtures f = new MapFixtures().raw("l0", "dust");
        for (int i = 1; i <= levels; i++) {
            f.r("up" + i, "l" + i, 1, "l" + (i - 1), "dust");
            f.r("down" + i, "l" + (i - 1), 1, "l" + i);
        }
        RecipeMap m = f.build();
        assertNull(MapBuilder.check(m));
        for (int i = 1; i <= levels; i++) {
            assertEquals(i + 1.0, m.price("l" + i).raw(), 1e-9, "level " + i);
            assertEquals("up" + i, m.price("l" + i).recipe());
        }
        assertTrue(m.price("l0").isRaw());
        assertTrue(m.deadEnds().isEmpty());
    }

    @Test
    void wideItemFindsTheOneCheapWayOfFifty() {
        MapFixtures f = new MapFixtures().raw("x");
        for (int k = 0; k < 50; k++) f.r("w" + k, "wide", 1, k == 37 ? 1 : 5 + k, "x");
        StringBuilder any = new StringBuilder();
        for (int k = 0; k < 50; k++) {
            f.r("plank" + k, "plank" + k, 1, k == 41 ? 1 : 3, "x");
            any.append(k == 0 ? "" : "/").append("plank").append(k);
        }
        f.r("stick", "stick", 1, 2, any.toString());
        RecipeMap m = f.build();
        assertEquals("w37", m.price("wide").recipe());
        assertEquals(1.0, m.price("wide").raw(), 1e-9);
        assertEquals(2.0, m.price("stick").raw(), 1e-9);
        assertEquals("plank41", m.price("stick").picks().get(0), "names the exact item for \"any plank\"");
    }

    @Test
    void loopThatMakesMoreThanItTakesStopsAndIsSaid() {
        RecipeMap m = new MapFixtures().raw("a").r("dup", "b", 2, "a").r("back", "a", 1, "b").build();
        assertFalse(m.multiplying().isEmpty());
        assertNotNull(MapBuilder.check(m));
        assertThrows(MapBuilder.Failed.class, () -> MapBuilder.patch(m, m.recipes(), m.raw(), 1_000_000_000L));
    }

    @Test
    void tenThousandRandomRecipesBuildWellUnderASecond() {
        MapFixtures f = MapFixtures.random(42, 4000, 300, 9_960);
        for (int k = 0; k < 20; k++) f.r("loopa" + k, "la" + k, 1, "lb" + k).r("loopb" + k, "lb" + k, 2, "la" + k);  // 20 loops with no way in
        long best = Long.MAX_VALUE;
        RecipeMap m = null;
        for (int t = 0; t < 3; t++) {
            long t0 = System.nanoTime();
            m = MapBuilder.build(f.recipes, f.raw);
            best = Math.min(best, System.nanoTime() - t0);
        }
        assertTrue(best < 1_000_000_000L, "built in " + best / 1_000_000 + " ms");
        assertTrue(m.multiplying().isEmpty(), "the generator keeps mass");
        assertNull(MapBuilder.check(m));
        assertTrue(m.prices().size() > 2000, "most items get a price: " + m.prices().size());
        assertTrue(m.deadEnds().values().stream().anyMatch(d -> d.why() == RecipeMap.Why.LOOP), "some loops have no raw way in");
        int all = m.prices().size() + m.deadEnds().size();
        assertEquals(10_000, f.recipes.size());
        assertTrue(all >= 3000, "every item gets a price or a named dead end: " + all);
    }

    @Test
    void rawItemsFromRecipesAndLoot() {
        var f = new MapFixtures()
                .r("ingot_smelt", "iron_ingot", 1, "raw_iron")
                .r("raw_block", "raw_iron_block", 1, 9, "raw_iron")
                .r("raw_break", "raw_iron", 9, "raw_iron_block")
                .r("planks", "oak_planks", 4, "oak_log");
        var loot = java.util.List.of(
                new io.github.mojolowjo.entropybot.aa.brain.LootBook.Source(io.github.mojolowjo.entropybot.aa.brain.LootBook.Kind.BLOCK, "minecraft:iron_ore", "minecraft:raw_iron", 1, 1, false, null),
                new io.github.mojolowjo.entropybot.aa.brain.LootBook.Source(io.github.mojolowjo.entropybot.aa.brain.LootBook.Kind.BLOCK, "minecraft:raw_iron_block", "minecraft:raw_iron_block", 1, 1, false, null),
                new io.github.mojolowjo.entropybot.aa.brain.LootBook.Source(io.github.mojolowjo.entropybot.aa.brain.LootBook.Kind.BLOCK, "minecraft:oak_planks", "minecraft:oak_planks", 1, 1, false, null));
        // the fixtures' ids are bare; the loot book's are namespaced: name the recipes the same way here
        var recipes = new java.util.ArrayList<io.github.mojolowjo.entropybot.craft.RecipeData>();
        for (var r : f.recipes) {
            var cells = new java.util.ArrayList<java.util.List<String>>();
            for (var c : r.cells()) cells.add(c.stream().map(s -> "minecraft:" + s).toList());
            recipes.add(io.github.mojolowjo.entropybot.craft.RecipeData.shapeless(r.id(), "minecraft:" + r.output(), r.outCount(), cells));
        }
        Map<String, Double> raw = RawItems.of(recipes, loot);
        assertEquals(Map.of("minecraft:raw_iron", 1.0, "minecraft:oak_log", 1.0), raw, "a placed block that drops itself is not a source");
        RecipeMap m = MapBuilder.build(recipes, raw);
        assertEquals(1.0, m.price("minecraft:iron_ingot").raw(), 1e-9);
        assertEquals(9.0, m.price("minecraft:raw_iron_block").raw(), 1e-9);
        assertEquals(0.25, m.price("minecraft:oak_planks").raw(), 1e-9);
    }
}
