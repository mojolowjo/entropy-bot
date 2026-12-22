package io.github.mojolowjo.entropybot.io;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** todo 4: the cap on data files per fingerprint. */
class CacheFilesTest {
    private static Path put(Path dir, String name, int minutesAgo) throws Exception {
        Path p = Files.writeString(dir.resolve(name), "x");
        Files.setLastModifiedTime(p, FileTime.from(Instant.now().minusSeconds(60L * minutesAgo)));
        return p;
    }

    @Test
    void onlyTheLeastRecentlyUsedOfTheKindGoes(@TempDir Path dir) throws Exception {
        List<Path> books = new ArrayList<>();
        for (int i = 0; i < 9; i++) books.add(put(dir, "lootbook-000000000000000" + i + ".json", 10 * i));
        List<Path> others = List.of(put(dir, "lootbook-override.json", 999), put(dir, "worldgen-0000000000000001.json", 999), put(dir, "lootbook-0000000000000001.json.tmp", 999));
        List<String> log = new ArrayList<>();
        CacheFiles.used(books.get(8), "lootbook-", ".json", 8, log::add);     // the oldest is the one in use
        for (int i = 0; i < 9; i++) assertEquals(i != 7, Files.exists(books.get(i)), "file " + i + " " + log);
        for (Path p : others) assertTrue(Files.exists(p), p.toString());
        assertEquals(1, log.size(), log.toString());
        log.clear();
        CacheFiles.used(books.get(8), "lootbook-", ".json", 0, log::add);
        assertEquals(List.of(books.get(8)), CacheFiles.list(dir, "lootbook-", ".json"), "a cap of 0 keeps the one in use");
        assertEquals(7, log.size(), "one line each: " + log);
    }
}
