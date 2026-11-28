package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.*;

/** The saved map and the background runtime: load at once, patch from disk, full rebuild when a patch fails. */
class RecipeMapStoreTest {
    @Test
    void writeReadKeepsEverything() {
        RecipeMap m = MapFixtures.random(3, 500, 50, 1200).build();
        RecipeMap back = MapStore.read(MapStore.write(m));
        RecipeMapPatchTest.assertSameMap(m, back, "round trip");
        for (String it : m.prices().keySet()) assertEquals(m.price(it), back.price(it), it);
        assertEquals(m.recipes(), back.recipes());
    }

    @Test
    void cellLinesRoundTrip() {
        for (RecipeData r : List.of(
                new RecipeData("none", "x:t", "a", 1, 0, 0, true, List.of()),
                new RecipeData("one_empty", "x:t", "a", 1, 0, 0, true, List.of(List.of())),
                RecipeData.shaped("shaped", "a", 2, 2, 2, List.of(List.of("b", "c"), List.of(), List.of(), List.of("d")))))
            assertEquals(r, MapStore.parse(MapStore.line(r)), r.id());
    }

    @Test
    void fingerprintIgnoresOrder() {
        var f = RecipeMapTest.iron();
        List<RecipeData> shuffled = new ArrayList<>(f.recipes);
        Collections.reverse(shuffled);
        assertEquals(MapStore.fingerprint(f.recipes, f.raw), MapStore.fingerprint(shuffled, f.raw));
        shuffled.remove(0);
        assertNotEquals(MapStore.fingerprint(f.recipes, f.raw), MapStore.fingerprint(shuffled, f.raw));
    }

    @Test
    void badFileIsSaidAndRebuilt(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("recipe-map.txt");
        Files.writeString(file, "not a map");
        List<String> log = new ArrayList<>();
        var rt = new RecipeMapRuntime(Runnable::run, file, log::add);
        var f = RecipeMapTest.iron();
        rt.offer(f.recipes, f.raw);
        assertTrue(log.get(0).contains("does not read"), log.toString());
        assertTrue(log.get(1).startsWith("recipe map: built"), log.toString());
        assertEquals(9.0, rt.map().price("block").raw(), 1e-9);
    }

    @Test
    void loadThenPatchFromDisk(@TempDir Path dir) {
        Path file = dir.resolve("recipe-map.txt");
        var f = RecipeMapTest.iron();
        List<String> log = new ArrayList<>();
        var first = new RecipeMapRuntime(Runnable::run, file, log::add);
        assertEquals(RecipeMapRuntime.LOADING, first.waiting("block"));
        first.offer(f.recipes, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: built"), log.toString());
        assertNull(first.waiting("block"));

        log.clear();
        var again = new RecipeMapRuntime(Runnable::run, file, log::add);      // the next join, same server
        again.offer(f.recipes, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: loaded from disk"), log.toString());

        log.clear();
        List<RecipeData> next = new ArrayList<>(f.recipes);
        next.removeIf(r -> r.id().equals("block_plain"));
        var changed = new RecipeMapRuntime(Runnable::run, file, log::add);    // a script changed one recipe
        changed.offer(next, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: patched"), log.toString());
        assertEquals("block_triple", changed.map().price("block").recipe());

        log.clear();
        changed.offer(next, f.raw);
        assertEquals(List.of("recipe map: unchanged (" + next.size() + " recipes)"), log);
    }

    @Test
    void failedPatchRebuildsAndOnlyTouchedOrdersWait() {
        var f = RecipeMapTest.iron();
        f.raw("other");
        f.r("other_thing", "thing", 1, "other");
        List<String> log = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        RecipeMapRuntime[] rt = new RecipeMapRuntime[1];
        rt[0] = new RecipeMapRuntime(Runnable::run, null, line -> {
            log.add(line);
            if (line.contains("patch failed")) {
                seen.add("block:" + rt[0].waiting("block"));
                seen.add("thing:" + rt[0].waiting("thing"));
            }
        });
        rt[0].offer(f.recipes, f.raw);
        // a loop that makes more than it takes lands on the ingot: the patch fails its check, a full build follows
        List<RecipeData> next = new ArrayList<>(f.recipes);
        next.add(MapFixtures.shapeless("dup", "double", 3, "ingot"));
        rt[0].offer(next, f.raw);
        assertTrue(log.stream().anyMatch(l -> l.contains("patch failed")), log.toString());
        assertEquals(List.of("block:" + RecipeMapRuntime.REBUILDING, "thing:null"), seen);
        assertTrue(log.get(log.size() - 2).startsWith("recipe map: built"), log.toString());
        assertTrue(log.get(log.size() - 1).contains("makes more than it takes"), log.toString());
        assertNull(rt[0].waiting("block"), "the rebuilt map answers again");
    }

    @Test
    void anOlderBuildsResultIsDropped() {
        List<Runnable> jobs = new ArrayList<>();
        Executor later = jobs::add;
        List<String> log = new ArrayList<>();
        var rt = new RecipeMapRuntime(later, null, log::add);
        var f = RecipeMapTest.iron();
        rt.offer(f.recipes, f.raw);
        List<RecipeData> next = new ArrayList<>(f.recipes);
        next.removeIf(r -> r.id().equals("block_plain"));
        rt.offer(next, f.raw);
        jobs.get(0).run();
        assertTrue(log.get(0).contains("older build"), log.toString());
        assertNull(rt.map());
        jobs.get(1).run();
        assertEquals("block_triple", rt.map().price("block").recipe());
    }
}
