package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.craft.RecipeData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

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
        Files.writeString(dir.resolve("recipe-map.txt"), "not a map");
        List<String> log = new ArrayList<>();
        var rt = new RecipeMapRuntime(Runnable::run, dir, log::add);
        var f = RecipeMapTest.iron();
        rt.offer(f.recipes, f.raw);
        assertTrue(log.get(0).contains("does not read"), log.toString());
        assertTrue(log.get(1).startsWith("recipe map: built"), log.toString());
        assertEquals(9.0, rt.map().price("block").raw(), 1e-9);
    }

    @Test
    void loadThenPatchFromDisk(@TempDir Path dir) {
        var f = RecipeMapTest.iron();
        List<String> log = new ArrayList<>();
        var first = new RecipeMapRuntime(Runnable::run, dir, log::add);
        assertEquals(RecipeMapRuntime.LOADING, first.waiting("block"));
        first.offer(f.recipes, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: built"), log.toString());
        assertNull(first.waiting("block"));

        log.clear();
        var again = new RecipeMapRuntime(Runnable::run, dir, log::add);      // the next join, same server
        again.offer(f.recipes, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: loaded from disk"), log.toString());

        log.clear();
        List<RecipeData> next = new ArrayList<>(f.recipes);
        next.removeIf(r -> r.id().equals("block_plain"));
        var changed = new RecipeMapRuntime(Runnable::run, dir, log::add);    // a script changed one recipe
        changed.offer(next, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: patched"), log.toString());
        assertEquals("block_triple", changed.map().price("block").recipe());

        log.clear();
        changed.offer(next, f.raw);
        assertEquals(List.of("recipe map: unchanged (" + next.size() + " recipes)"), log);
    }

    // ---- todo 4: one file per fingerprint ----

    private static final Consumer<RecipeMapRuntime> A = rt -> rt.offer(RecipeMapTest.iron().recipes, RecipeMapTest.iron().raw);
    private static final Consumer<RecipeMapRuntime> B = without("block_plain"), C = without("block_mixed");

    /** Another server's data: iron with one recipe gone. */
    private static Consumer<RecipeMapRuntime> without(String id) {
        return rt -> {
            List<RecipeData> l = new ArrayList<>(RecipeMapTest.iron().recipes);
            l.removeIf(r -> r.id().equals(id));
            rt.offer(l, RecipeMapTest.iron().raw);
        };
    }

    private static Path fileOf(Path dir, Consumer<RecipeMapRuntime> data) {
        var rt = new RecipeMapRuntime(Runnable::run, null, s -> { });
        data.accept(rt);
        return dir.resolve(MapStore.fileName(rt.map().fingerprint));
    }

    private static List<String> join(Path dir, Consumer<RecipeMapRuntime> data) {
        List<String> log = new ArrayList<>();
        data.accept(new RecipeMapRuntime(Runnable::run, dir, log::add));
        return log;
    }

    private static long count(List<String> log, String start) { return log.stream().filter(l -> l.startsWith("recipe map: " + start)).count(); }

    private static void age(Path file, int minutes) throws Exception {
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().minusSeconds(60L * minutes)));
    }

    @Test
    void backToAServerLoadsItsFile(@TempDir Path dir) throws Exception {
        List<String> log = new ArrayList<>();
        var rt = new RecipeMapRuntime(Runnable::run, dir, log::add);
        A.accept(rt);
        String a = Files.readString(fileOf(dir, A));
        B.accept(rt);
        assertEquals(1, count(log, "built"), log.toString());
        assertEquals(1, count(log, "patched"), log.toString());
        assertEquals(a, Files.readString(fileOf(dir, A)), "B did not touch A's file");
        log.clear();
        A.accept(rt);
        assertEquals(1, log.size(), log.toString());
        assertEquals(1, count(log, "loaded from disk"), log.toString());
        assertEquals("block_plain", rt.map().price("block").recipe());
        for (var data : List.of(B, A)) {                    // the next session
            List<String> l = join(dir, data);
            assertEquals(1, l.size(), l.toString());
            assertEquals(1, count(l, "loaded from disk"), l.toString());
        }
    }

    @Test
    void aBadFileOfItsOwnIsSaidAndRebuilt(@TempDir Path dir) throws Exception {
        join(dir, A);
        join(dir, B);
        Path a = fileOf(dir, A), b = fileOf(dir, B);
        String good = Files.readString(a);
        int prices = good.indexOf("\np\t"), lastRecipe = good.lastIndexOf("\nr\t");
        Map<String, String> bad = new LinkedHashMap<>();
        bad.put("not a map", "does not read");
        bad.put("", "does not read");
        bad.put(good.substring(0, lastRecipe + 1), "does not match its recipes");      // half-written
        bad.put(good.substring(0, prices + 1), "has a way but no price");
        bad.put(Files.readString(b), "another fingerprint than its name");             // renamed
        for (var e : bad.entrySet()) {
            Files.writeString(a, e.getKey());
            List<String> log = join(dir, A);
            assertTrue(log.get(0).contains(e.getValue()) && log.get(0).contains(a.getFileName().toString()), e.getValue() + ": " + log);
            assertTrue(log.get(1).startsWith("recipe map: built"), log.toString());
            assertEquals(good, Files.readString(a), "written again");
        }
    }

    @Test
    void aBadFileIsNoPatchBase(@TempDir Path dir) throws Exception {
        join(dir, A);
        Path a = fileOf(dir, A);
        String good = Files.readString(a);
        Files.writeString(a, good.substring(0, good.indexOf("\np\t") + 1));
        List<String> log = join(dir, B);
        assertTrue(log.get(0).contains("not used"), log.toString());
        assertEquals(1, count(log, "built"), log.toString());
    }

    @Test
    void theOldSingleFileMovesOver(@TempDir Path dir) throws Exception {
        Path old = dir.resolve(MapStore.OLD_FILE);
        String text = MapStore.write(RecipeMapTest.iron().build());
        Files.writeString(old, text);
        List<String> b = join(dir, B);
        assertEquals(1, count(b, "patched"), "another fingerprint: only a patch base: " + b);
        assertEquals(1, count(join(dir, A), "loaded from disk"));
        assertEquals(text, Files.readString(fileOf(dir, A)), "saved under the new name");
        assertEquals(text, Files.readString(old), "left alone");
        Files.writeString(old, "not a map");
        List<String> again = join(dir, A);
        assertEquals(1, again.size(), "the old file is not read again: " + again);
    }

    @Test
    void theCapRemovesTheLeastRecentlyUsed(@TempDir Path dir) throws Exception {
        Tuning.set("data.cacheFiles", 2);
        try {
            Path a = fileOf(dir, A), b = fileOf(dir, B), c = fileOf(dir, C), old = dir.resolve(MapStore.OLD_FILE);
            join(dir, A);
            join(dir, B);
            Files.writeString(old, MapStore.write(RecipeMapTest.iron().build()));
            age(old, 90);
            age(a, 60);
            age(b, 30);
            join(dir, A);                                   // A is older by writing, newer by use
            List<String> log = join(dir, C);
            assertTrue(Files.exists(a) && Files.exists(c) && Files.exists(old), log.toString());
            assertFalse(Files.exists(b), log.toString());
            assertEquals(1, log.stream().filter(l -> l.contains(b.getFileName() + " removed")).count(), log.toString());
        } finally {
            Tuning.reset();
        }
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

    /** A pack with a loop that makes more than it takes (review): its map loads on the next join, it is not built each time. */
    @Test
    void aMapWithAMultiplyingLoopLoads(@TempDir Path dir) {
        var f = RecipeMapTest.iron();
        List<RecipeData> rs = new ArrayList<>(f.recipes);
        rs.add(MapFixtures.shapeless("dup", "double", 3, "ingot"));
        List<String> log = new ArrayList<>();
        var first = new RecipeMapRuntime(Runnable::run, dir, log::add);
        first.offer(rs, f.raw);
        assertFalse(first.map().multiplying.isEmpty());
        log.clear();
        var again = new RecipeMapRuntime(Runnable::run, dir, log::add);
        again.offer(rs, f.raw);
        assertTrue(log.get(0).startsWith("recipe map: loaded from disk"), log.toString());
        RecipeMapPatchTest.assertSameMap(first.map(), again.map(), "loaded");
    }
}
