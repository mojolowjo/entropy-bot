package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Brain plan 6 step 1: aa want parts (m0j 2026-11-28: ask back on ties, furnace recipes add fuel, -raw goes to raw items). */
class PartsTest {
    static final String M = "minecraft:";

    static MapFixtures vanilla() {
        MapFixtures f = new MapFixtures().raw(M + "cobblestone", M + "blackstone", M + "oak_log", M + "birch_log", M + "coal",
                M + "charcoal", M + "raw_iron", M + "sand");
        f.r(M + "furnace", M + "furnace", 1, 8, M + "cobblestone/" + M + "blackstone");
        f.r(M + "oak_planks", M + "oak_planks", 4, M + "oak_log");
        f.r(M + "birch_planks", M + "birch_planks", 4, M + "birch_log");
        f.r(M + "stick", M + "stick", 4, 2, M + "oak_planks/" + M + "birch_planks");
        f.r(M + "torch", M + "torch", 4, M + "coal/" + M + "charcoal", M + "stick");
        f.r(M + "chest", M + "chest", 1, 8, M + "oak_planks/" + M + "birch_planks");
        f.recipes.add(RecipeData.smelting(M + "iron_ingot", M + "iron_ingot", 1, List.of(M + "raw_iron")));
        f.recipes.add(RecipeData.smelting(M + "glass", M + "glass", 1, List.of(M + "sand")));
        f.r(M + "bucket", M + "bucket", 1, 3, M + "iron_ingot");
        return f;
    }

    static Map<String, Integer> wants(Object... kv) {
        Map<String, Integer> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(M + kv[i], (Integer) kv[i + 1]);
        return m;
    }

    @Test
    void furnaceIsEightCobblestone() {
        var a = Parts.of(vanilla().build(), M + "furnace", 1, Map.of(), false, 0);
        assertNull(a.err());
        assertFalse(a.asks());
        assertEquals(wants("cobblestone", 8), a.wants());
        assertTrue(a.text().startsWith("parts for 1 furnace (1 craft"), a.text());
    }

    @Test
    void torchesCountByBatch() {
        RecipeMap map = vanilla().build();
        assertEquals(wants("coal", 4, "stick", 4), Parts.of(map, M + "torch", 16, Map.of(), false, 0).wants());
        var three = Parts.of(map, M + "torch", 3, Map.of(), false, 0);
        assertEquals(wants("coal", 1, "stick", 1), three.wants());
        assertTrue(three.text().contains("makes 4"), three.text());
    }

    @Test
    void anyPlanksTakesWhatTheBagHolds() {
        var a = Parts.of(vanilla().build(), M + "chest", 1, Map.of(M + "birch_planks", 3), false, 0);
        assertEquals(wants("birch_planks", 8), a.wants(), "the bag's planks are taken first, the rest is the same kind");
    }

    @Test
    void furnaceRecipesAddFuel() {
        RecipeMap map = vanilla().build();
        assertEquals(wants("raw_iron", 1, "coal", 1), Parts.of(map, M + "iron_ingot", 1, Map.of(), false, 0).wants());
        assertEquals(wants("raw_iron", 9, "coal", 2), Parts.of(map, M + "iron_ingot", 9, Map.of(), false, 0).wants());
        assertEquals(wants("raw_iron", 8, "charcoal", 1),
                Parts.of(map, M + "iron_ingot", 8, Map.of(M + "charcoal", 5), false, 0).wants());
    }

    @Test
    void onlyFurnaceRecipesBurnFuel() {
        MapFixtures f = vanilla();
        f.recipes.add(new RecipeData(M + "stone_bricks_cut", "minecraft:stonecutting", M + "stone_bricks", 1, 0, 0, true, List.of(List.of(M + "cobblestone"))));
        f.recipes.add(new RecipeData(M + "iron_blast", "minecraft:blasting", M + "iron_nugget", 1, 0, 0, true, List.of(List.of(M + "raw_iron"))));
        RecipeMap map = f.build();
        assertEquals(wants("cobblestone", 4), Parts.of(map, M + "stone_bricks", 4, Map.of(), false, 0).wants());
        assertEquals(wants("raw_iron", 2, "coal", 1), Parts.of(map, M + "iron_nugget", 2, Map.of(), false, 0).wants());
    }

    @Test
    void rawGoesDownToRawItems() {
        RecipeMap map = vanilla().build();
        // torch 16: 4 coal + 4 sticks; 4 sticks = 1 craft = 2 planks = 1 craft of planks = 1 log
        assertEquals(wants("coal", 4, "oak_log", 1), Parts.of(map, M + "torch", 16, Map.of(), true, 0).wants());
        // bucket: 3 ingots = 3 raw iron + fuel for 3 smelts
        assertEquals(wants("raw_iron", 3, "coal", 1), Parts.of(map, M + "bucket", 1, Map.of(), true, 0).wants());
        // planks in the bag are used before logs
        assertEquals(wants("oak_log", 1), Parts.of(map, M + "chest", 1, Map.of(M + "oak_planks", 5), true, 0).wants());
        assertTrue(Parts.of(map, M + "chest", 1, Map.of(M + "oak_planks", 8), true, 0).wants().isEmpty());
    }

    @Test
    void tiedWaysAskThenPick() {
        MapFixtures f = vanilla();
        f.r(M + "glass_jar", M + "glass_jar", 1, 3, M + "glass");
        f.r(M + "glass_jar_b", M + "glass_jar", 1, 3, M + "cobblestone");
        RecipeMap map = f.build();
        var ask = Parts.of(map, M + "glass_jar", 1, Map.of(), false, 0);
        assertNull(ask.err());
        // 3 glass = 3 raw + 3 smelts, 3 cobblestone = 3 raw + 1 craft: different steps, the cobblestone wins outright
        assertFalse(ask.asks(), ask.text());

        MapFixtures g = vanilla();
        g.r(M + "lamp_a", M + "lamp", 1, M + "coal", M + "stick");
        g.r(M + "lamp_b", M + "lamp", 1, M + "charcoal", M + "stick");
        RecipeMap m2 = g.build();
        var q = Parts.of(m2, M + "lamp", 2, Map.of(), false, 0);
        assertTrue(q.asks(), q.text());
        assertEquals(2, q.ways().size());
        assertTrue(q.text().contains("1) 1 coal, 1 stick; 2) 1 charcoal, 1 stick"), q.text());
        assertEquals(wants("charcoal", 2, "stick", 2), Parts.of(m2, M + "lamp", 2, Map.of(), false, 2).wants());
        assertNotNull(Parts.of(m2, M + "lamp", 2, Map.of(), false, 3).err());
    }

    @Test
    void sameInputsTwiceIsOneWay() {
        MapFixtures f = vanilla();
        f.r(M + "furnace_copy", M + "furnace", 1, 8, M + "cobblestone/" + M + "blackstone");
        assertFalse(Parts.of(f.build(), M + "furnace", 1, Map.of(), false, 0).asks());
    }

    @Test
    void noRecipeAndDeadEndsAreSaid() {
        MapFixtures f = vanilla();
        f.r(M + "a", M + "a", 1, M + "b");
        f.r(M + "b", M + "b", 1, M + "a");
        RecipeMap map = f.build();
        var cobble = Parts.of(map, M + "cobblestone", 1, Map.of(), false, 0);
        assertEquals("cobblestone has no recipe: aa want cobblestone gets it", cobble.err());
        var loop = Parts.of(map, M + "a", 1, Map.of(), false, 0);
        assertNotNull(loop.err());
        assertTrue(loop.err().contains("loop"), loop.err());
    }
}
