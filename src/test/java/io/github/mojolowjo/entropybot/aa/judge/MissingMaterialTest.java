package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import io.github.mojolowjo.entropybot.craft.map.MapBuilder;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 6c (m0j 2026-12-16): no iron found = the orders that CRAFT with iron are skipped; "get iron" stays. */
class MissingMaterialTest {
    static List<String> c(String... alts) { return List.of(alts); }

    /** m0j's own line: 3 iron pickaxes, 1 bucket, 1 iron chestplate, compass, leather boots (+ "get iron"). */
    static RecipeMap vanillaBits() {
        List<RecipeData> r = List.of(
                RecipeData.smelting("ingot_from_raw", "minecraft:iron_ingot", 1, List.of("minecraft:raw_iron")),
                RecipeData.shapeless("planks", "minecraft:oak_planks", 4, List.of(c("minecraft:oak_log"))),
                RecipeData.shapeless("stick", "minecraft:stick", 4, List.of(c("minecraft:oak_planks"), c("minecraft:oak_planks"))),
                RecipeData.shapeless("pick", "minecraft:iron_pickaxe", 1, List.of(c("minecraft:iron_ingot"), c("minecraft:iron_ingot"),
                        c("minecraft:iron_ingot"), c("minecraft:stick"), c("minecraft:stick"))),
                RecipeData.shapeless("bucket", "minecraft:bucket", 1, List.of(c("minecraft:iron_ingot"), c("minecraft:iron_ingot"), c("minecraft:iron_ingot"))),
                RecipeData.shapeless("chest", "minecraft:iron_chestplate", 1, java.util.Collections.nCopies(8, c("minecraft:iron_ingot"))),
                RecipeData.shapeless("compass", "minecraft:compass", 1, List.of(c("minecraft:iron_ingot"), c("minecraft:iron_ingot"),
                        c("minecraft:iron_ingot"), c("minecraft:iron_ingot"), c("minecraft:redstone"))),
                RecipeData.shapeless("boots", "minecraft:leather_boots", 1, List.of(c("minecraft:leather"), c("minecraft:leather"),
                        c("minecraft:leather"), c("minecraft:leather"))));
        return MapBuilder.build(r, Map.of("minecraft:raw_iron", 1.0, "minecraft:oak_log", 1.0, "minecraft:redstone", 1.0, "minecraft:leather", 1.0));
    }

    @Test
    void theStopReasonNamesTheMaterial() {
        assertEquals("minecraft:iron_ore", MissingMaterial.of("stopped at step 3 (explore 5 until minecraft:iron_ore): the explore ended, none seen"));
        assertEquals("minecraft:raw_iron", MissingMaterial.of("no way to get it: playbook: here: raw_iron ends in an explore (no known source for minecraft:raw_iron)"));
        assertEquals("#c:ores/iron", MissingMaterial.of("no source of #c:ores/iron seen and no cave known (an explore: no price)"));
        assertNull(MissingMaterial.of("stopped at step 2 (goto 4 64 9): no path"));
        assertNull(MissingMaterial.of(null));
    }

    @Test
    void m0jsLine_theIronCraftsGo_getIronAndLeatherBootsStay() {
        RecipeMap map = vanillaBits();
        Set<String> iron = Set.of("minecraft:iron_ore", "minecraft:raw_iron");   // the ore and what it drops (the adapter's loot read)
        assertTrue(MissingMaterial.craftsWith(map, "minecraft:iron_pickaxe", iron));
        assertTrue(MissingMaterial.craftsWith(map, "minecraft:bucket", iron));
        assertTrue(MissingMaterial.craftsWith(map, "minecraft:iron_chestplate", iron));
        assertTrue(MissingMaterial.craftsWith(map, "minecraft:compass", iron));
        assertFalse(MissingMaterial.craftsWith(map, "minecraft:leather_boots", iron));
        assertFalse(MissingMaterial.craftsWith(map, "minecraft:iron_ingot", iron), "get iron: smelted, not crafted with it");
        assertFalse(MissingMaterial.craftsWith(map, "minecraft:raw_iron", iron));
    }
}
