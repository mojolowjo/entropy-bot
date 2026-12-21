package io.github.mojolowjo.entropybot.save;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import static org.junit.jupiter.api.Assertions.*;

/** Save points: an unchanged file is one file on disk for two saves; a changed one is its own. */
class SaveFilesTest {
    @TempDir Path dir;

    @Test
    void unchangedIsLinked_changedIsCopied_skippedIsLeftOut() throws Exception {
        Path from = Files.createDirectories(dir.resolve("w/region")).getParent();
        Files.writeString(from.resolve("region/a"), "aaaa");
        Files.writeString(from.resolve("region/b"), "bbbb");
        Files.writeString(from.resolve("session.lock"), "x");
        var one = SaveFiles.copy(from, dir.resolve("1"), null, r -> r.toString().equals("session.lock"));
        assertEquals(new SaveFiles.Cost(8, 2, 0), one);
        assertFalse(Files.exists(dir.resolve("1/session.lock")));

        Files.writeString(from.resolve("region/b"), "BBBB");
        Files.setLastModifiedTime(from.resolve("region/b"), FileTime.fromMillis(5_000));
        var two = SaveFiles.copy(from, dir.resolve("2"), dir.resolve("1"), r -> r.toString().equals("session.lock"));
        assertEquals(new SaveFiles.Cost(4, 1, 1), two);
        assertEquals("bbbb", Files.readString(dir.resolve("1/region/b")), "the older save keeps its own");
        assertEquals("BBBB", Files.readString(dir.resolve("2/region/b")));

        SaveFiles.delete(dir.resolve("1"));
        assertEquals("aaaa", Files.readString(dir.resolve("2/region/a")), "the older one gone: the newer still whole");
    }

    @Test
    void theTail_startsAtAWholeLine() throws Exception {
        Path f = dir.resolve("log");
        Files.writeString(f, "one\ntwo\nthree\n");
        assertEquals("three\n", SaveFiles.tail(f, 8));
        assertEquals("one\ntwo\nthree\n", SaveFiles.tail(f, 999));
    }
}
