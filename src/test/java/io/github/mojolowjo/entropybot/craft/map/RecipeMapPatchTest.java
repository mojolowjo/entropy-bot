package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** m0j: after random recipe changes the patched map must equal a fresh full build, every time. */
class RecipeMapPatchTest {
    static void assertSameMap(RecipeMap full, RecipeMap patched, String what) {
        Set<String> items = new TreeSet<>(full.prices().keySet());
        items.addAll(patched.prices().keySet());
        for (String it : items)
            assertTrue(MapBuilder.close(full.price(it), patched.price(it)), what + ": " + it + " full " + full.price(it) + " patched " + patched.price(it));
        assertEquals(full.deadEnds().keySet(), patched.deadEnds().keySet(), what + ": dead ends");
        for (String it : full.deadEnds().keySet()) assertEquals(full.why(it), patched.why(it), what + ": why " + it);
        assertEquals(full.fingerprint(), patched.fingerprint(), what + ": fingerprint");
    }

    @Test
    void randomPatchesEqualFullBuilds() {
        for (long seed = 1; seed <= 40; seed++) {
            int items = 600, rawItems = 60;
            MapFixtures f = MapFixtures.random(seed, items, rawItems, 1500);
            RecipeMap old = MapBuilder.build(f.recipes, f.raw);
            assertTrue(old.multiplying().isEmpty());
            Random rnd = new Random(seed * 7919);
            int[] mass = massOf(seed, items, rawItems);
            List<RecipeData> next = new ArrayList<>(f.recipes);
            int changes = 1 + rnd.nextInt(seed % 5 == 0 ? 200 : 8);
            for (int c = 0; c < changes; c++) {
                switch (rnd.nextInt(3)) {
                    case 0 -> { if (!next.isEmpty()) next.remove(rnd.nextInt(next.size())); }
                    case 1 -> next.add(MapFixtures.randomRecipe(rnd, "new" + seed + "_" + c, items, rawItems, mass));
                    default -> {      // the same id, other contents
                        if (next.isEmpty()) break;
                        int i = rnd.nextInt(next.size());
                        next.set(i, MapFixtures.randomRecipe(rnd, next.get(i).id(), items, rawItems, mass));
                    }
                }
            }
            java.util.Map<String, Double> raw = new java.util.HashMap<>(f.raw);
            if (seed % 3 == 0) raw.put("i" + rnd.nextInt(rawItems), 1.0 + rnd.nextInt(5));    // a raw cost moves too
            if (seed % 4 == 0) raw.remove("i" + rnd.nextInt(rawItems));                       // or one stops being raw
            RecipeMap full = MapBuilder.build(next, raw);
            var p = MapBuilder.patch(old, next, raw, 5_000_000_000L);
            assertSameMap(full, p.map(), "seed " + seed + " (" + changes + " changes, " + p.region().size() + " items re-priced)");
            assertNull(MapBuilder.check(p.map()));
        }
    }

    @Test
    void patchOnTheIronCaseRemovingThePlainRecipe() {
        RecipeMap old = RecipeMapTest.iron().build();
        List<RecipeData> next = new ArrayList<>(old.recipes());
        next.removeIf(r -> r.id().equals("block_plain"));
        var p = MapBuilder.patch(old, next, old.raw(), 1_000_000_000L);
        assertEquals("block_triple", p.map().price("block").recipe(), "4 crafts now beat 5");
        assertTrue(p.region().contains("block"));
        assertTrue(p.region().contains("ingot"), "the block breaks down into ingots: downstream through the loop");
        assertSameMap(MapBuilder.build(next, old.raw()), p.map(), "iron");
    }

    @Test
    void patchCutsAWayInAndALoopBecomesADeadEnd() {
        MapFixtures f = new MapFixtures().raw("x").r("a", "a", 1, "b").r("b", "b", 1, "a").r("a2", "a", 1, "x").r("c", "c", 1, "b").r("z", "z", 1, 2, "x");
        RecipeMap old = f.build();
        assertNotNull(old.price("b"));
        List<RecipeData> next = new ArrayList<>(old.recipes());
        next.removeIf(r -> r.id().equals("a2"));
        var p = MapBuilder.patch(old, next, old.raw(), 1_000_000_000L);
        assertFalse(p.region().contains("z"), "an item the change cannot reach is kept");
        assertNull(p.map().price("a"), "reset, not adjusted: a and b must not keep their old cost through each other");
        assertNull(p.map().price("b"));
        assertEquals("needs b, a loop with no raw way in (a, b)", p.map().why("c"));
    }

    @Test
    void rawChangesArePatchedToo() {
        RecipeMap old = RecipeMapTest.iron().build();
        var dearer = java.util.Map.of("ingot", 2.0);
        var p = MapBuilder.patch(old, old.recipes(), dearer, 1_000_000_000L);
        assertEquals(18.0, p.map().price("block").raw(), 1e-9);
        assertSameMap(MapBuilder.build(old.recipes(), dearer), p.map(), "dearer ingot");
        // a new recipe for a raw item takes it off the raw list (RawItems): the patch follows
        java.util.Map<String, Double> none = java.util.Map.of("nugget", 1.0);
        List<RecipeData> next = new ArrayList<>(old.recipes());
        next.add(MapFixtures.shapeless("from_nuggets", "ingot", 1, 9, "nugget"));
        var q = MapBuilder.patch(old, next, none, 1_000_000_000L);
        assertEquals(81.0, q.map().price("block").raw(), 1e-9);
        assertSameMap(MapBuilder.build(next, none), q.map(), "ingot no longer raw");
    }

    private static int[] massOf(long seed, int items, int rawItems) {
        // the same masses MapFixtures.random drew (its first draws)
        Random rnd = new Random(seed);
        int[] mass = new int[items];
        for (int i = 0; i < items; i++) mass[i] = i < rawItems ? 1 + rnd.nextInt(3) : 1 + rnd.nextInt(20);
        return mass;
    }
}
