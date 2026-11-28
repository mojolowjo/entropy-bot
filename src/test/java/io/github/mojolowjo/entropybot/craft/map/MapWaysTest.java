package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.craft.RecipeData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Brain plan 6 step 1: the planner's recipes trimmed by the recipe map, and the switch back to the old search. */
class MapWaysTest {
    @AfterEach
    void clean() {
        RecipeMaps.use(null, null);
        TestData.clear();
        Tuning.reset();
    }

    static String m(String s) { return "minecraft:" + s; }

    /** m0j's iron case in the planner's own recipe form, and the same recipes for the map. */
    static TestData ironData() {
        return new TestData().recipe("double", 1, "ingot", "ingot").recipe("ingot", 2, "double")
                .recipe("triple", 1, "ingot", "ingot", "ingot").recipe("ingot", 3, "triple")
                .recipe("block", 1, "ingot", "ingot", "ingot", "ingot", "ingot", "ingot", "ingot", "ingot", "ingot")
                .recipe("block", 1, "double", "double", "double", "double", "ingot")
                .recipe("block", 1, "triple", "triple", "triple")
                .recipe("ingot", 9, "block");
    }

    static RecipeMap ironMap() {
        MapFixtures f = new MapFixtures();
        f.raw.put(m("ingot"), 1.0);
        f.recipes.add(MapFixtures.shapeless("double", m("double"), 1, 2, m("ingot")));
        f.recipes.add(MapFixtures.shapeless("double_break", m("ingot"), 2, m("double")));
        f.recipes.add(MapFixtures.shapeless("triple", m("triple"), 1, 3, m("ingot")));
        f.recipes.add(MapFixtures.shapeless("triple_break", m("ingot"), 3, m("triple")));
        f.recipes.add(MapFixtures.shapeless("block_plain", m("block"), 1, 9, m("ingot")));
        f.recipes.add(MapFixtures.shapeless("block_mixed", m("block"), 1, 4, m("double"), m("ingot")));
        f.recipes.add(MapFixtures.shapeless("block_triple", m("block"), 1, 3, m("triple")));
        f.recipes.add(MapFixtures.shapeless("block_break", m("ingot"), 9, m("block")));
        return f.build();
    }

    private static int first(RecipeMaps.Trim t) { return t.keep().get(0); }

    @Test
    void theBagPutsItsWayFirst() {
        ironData().install();
        RecipeMap map = ironMap();
        List<ItemWorth.Recipe> rs = ItemWorth.recipes(m("block"), ItemWorth.CRAFT);
        assertEquals(3, rs.size());
        assertEquals(9, rs.get(first(RecipeMaps.trim(map, m("block"), rs, Map.of(), 4))).inputs().size(), "empty bag: the plain 9");
        assertEquals(3, rs.get(first(RecipeMaps.trim(map, m("block"), rs, Map.of(m("triple"), 3), 4))).inputs().size(), "3 triples: the triple way");
        assertEquals(5, rs.get(first(RecipeMaps.trim(map, m("block"), rs, Map.of(m("double"), 4), 4))).inputs().size(), "4 doubles: the mixed way");
        var one = RecipeMaps.trim(map, m("block"), rs, Map.of(), 1);
        assertEquals(1, one.keep().size());
        assertEquals(2, one.dropped().size(), "the cut ways are said: " + one.dropped());
        var tied = RecipeMaps.trim(map, m("block"), rs, Map.of(m("triple"), 3, m("ingot"), 9), 1);
        assertEquals(2, tied.keep().size(), "a way tied with the last kept stays (both cost nothing to get here)");
    }

    @Test
    void aRecipeTheMapCannotPriceIsKeptAfterThePricedOnes() {
        new TestData().recipe("thing", 1, "loop_a").recipe("thing", 1, "x").recipe("loop_a", 1, "loop_b").recipe("loop_b", 1, "loop_a").install();
        MapFixtures f = new MapFixtures();
        f.raw.put(m("x"), 1.0);
        f.recipes.add(MapFixtures.shapeless("t1", m("thing"), 1, m("loop_a")));
        f.recipes.add(MapFixtures.shapeless("t2", m("thing"), 1, m("x")));
        f.recipes.add(MapFixtures.shapeless("la", m("loop_a"), 1, m("loop_b")));
        f.recipes.add(MapFixtures.shapeless("lb", m("loop_b"), 1, m("loop_a")));
        RecipeMap map = f.build();
        List<ItemWorth.Recipe> rs = ItemWorth.recipes(m("thing"), ItemWorth.CRAFT);
        var t = RecipeMaps.trim(map, m("thing"), rs, Map.of(), 1);
        assertEquals(2, t.keep().size(), "a chest or a trade may still give loop_a: the planner judges it");
        assertEquals(List.of(m("x")), rs.get(t.keep().get(0)).inputs(), "the priced way first");
        assertEquals(List.of(m("loop_a")), rs.get(t.keep().get(1)).inputs());
        assertTrue(t.dropped().isEmpty());
    }

    @Test
    void aRecipeTheMapDoesNotHoldIsKeptLast() {
        ironData().recipe("block", 1, "gold").install();
        List<ItemWorth.Recipe> rs = ItemWorth.recipes(m("block"), ItemWorth.CRAFT);
        var t = RecipeMaps.trim(ironMap(), m("block"), rs, Map.of(), 1);
        assertEquals(2, t.keep().size());
        assertEquals(List.of(m("gold")), rs.get(t.keep().get(1)).inputs());
    }

    @Test
    void noMapOrRebuildingMeansTheOldSearch() {
        ironData().install();
        List<ItemWorth.Recipe> rs = ItemWorth.recipes(m("block"), ItemWorth.CRAFT);
        assertNull(RecipeMaps.trim(m("block"), rs, Map.of(), 4), "no runtime");
        List<String> log = new ArrayList<>();
        List<Runnable> jobs = new ArrayList<>();
        RecipeMaps.use(new RecipeMapRuntime(jobs::add, null, log::add), log::add);
        assertNull(RecipeMaps.trim(m("block"), rs, Map.of(), 4), "map loading");
        assertNull(RecipeMaps.trim(m("block"), rs, Map.of(), 4));
        assertEquals(1, log.stream().filter(l -> l.startsWith(RecipeMapRuntime.LOADING)).count(), "said once: " + log);
    }

    /** Through the planner: with 3 triples in the bag the chain crafts the block from them; off, the same as no map. */
    @Test
    void thePlannerFollowsTheMapAndTheSwitchTurnsItOff() {
        ironData().install();
        RecipeMapRuntime rt = new RecipeMapRuntime(Runnable::run, null, s -> { });
        RecipeMap map = ironMap();
        rt.offer(map.recipes(), map.raw());
        Map<String, Integer> bag = new HashMap<>(Map.of(m("triple"), 3));
        NeedChain.World w = new NeedChain.World(bag, true, x -> null);
        NeedChain.Chain none = NeedChain.resolve(m("block"), 1, w);
        RecipeMaps.use(rt, null);
        NeedChain.Chain on = NeedChain.resolve(m("block"), 1, w);
        assertNotNull(on.steps(), on.why());
        assertTrue(on.why().startsWith("block <- craft: 3 triple"), on.why());
        Tuning.set("recipeMap.on", 0);
        NeedChain.Chain off = NeedChain.resolve(m("block"), 1, w);
        assertEquals(String.valueOf(none.steps()) + none.why(), String.valueOf(off.steps()) + off.why(), "off is the old search");
    }
}
