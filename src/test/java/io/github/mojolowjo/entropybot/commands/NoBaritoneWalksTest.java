package io.github.mojolowjo.entropybot.commands;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Off-baritone step 7: no walk is asked of Baritone any more, nor picked up, mined or chopped by it; our nav has them all. */
class NoBaritoneWalksTest {
    private static final List<String> GONE = List.of("getCustomGoalProcess", "getFollowProcess", "getMineProcess", "getExploreProcess", "getGetToBlockProcess", "registerProcess(");

    @Test void noCallIsLeft() throws IOException {
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator) {
                String src = Files.readString(f);
                for (String g : GONE) if (src.contains(g)) bad.add(f + ": " + g);
            }
        }
        assertEquals(List.of(), bad);
    }

    /** "Baritone is idle" was read as "arrived": a walk's own end is asked for now. */
    @Test void idleIsNotReadAsArrived() throws IOException {
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".java"))::iterator)
                if (Files.readString(f).contains("Jobs.idle(")) bad.add(f.toString());
        }
        assertTrue(bad.isEmpty(), bad.toString());
    }
}
