package io.github.mojolowjo.entropybot.io;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Data files kept one per fingerprint in the mod's folder (todo 4): {@code <prefix><16 hex digits><suffix>}, e.g.
 * {@code recipe-map-0123456789abcdef.txt}. A file's last-modified time is its last use; past the cap
 * ({@code data.cacheFiles}) the least recently used go, one log line each. A name of any other form (an override file, the
 * old {@code recipe-map.txt}) is never counted or deleted.
 *
 * <p>Pure (JUnit: CacheFilesTest). Loader notes: none, plain Java.
 */
public final class CacheFiles {
    /** Hex digits of the fingerprint in a file name. */
    public static final int HEX = 16;   // structural: 64 bits, as LootFiles.hash

    private record Used(Path file, FileTime at) {}

    private CacheFiles() {}

    /** The kind's files in {@code dir}, most recently used first. */
    public static List<Path> list(Path dir, String prefix, String suffix) throws IOException {
        if (!Files.isDirectory(dir)) return List.of();
        Pattern name = Pattern.compile(Pattern.quote(prefix) + "[0-9a-f]{" + HEX + "}" + Pattern.quote(suffix));
        List<Used> found = new ArrayList<>();
        try (Stream<Path> st = Files.list(dir)) {
            for (Path p : (Iterable<Path>) st::iterator)
                if (name.matcher(p.getFileName().toString()).matches() && Files.isRegularFile(p)) found.add(new Used(p, Files.getLastModifiedTime(p)));
        }
        found.sort(Comparator.comparing(Used::at).reversed().thenComparing(Used::file));
        return found.stream().map(Used::file).toList();
    }

    /** {@code file} was just loaded or written: marks the use, then removes the least recently used of its kind past {@code cap} (never {@code file} itself). */
    public static void used(Path file, String prefix, String suffix, int cap, Consumer<String> log) {
        try {
            Files.setLastModifiedTime(file, FileTime.from(Instant.now()));
        } catch (IOException e) {
            log.accept("data files: the use of " + file.getFileName() + " is not marked (" + e + ") - it may be removed too early");
        }
        List<Path> all;
        try {
            all = list(file.toAbsolutePath().getParent(), prefix, suffix);
        } catch (IOException | java.io.UncheckedIOException e) {
            log.accept("data files: the folder does not list (" + e + ") - no old " + prefix + "* file removed");
            return;
        }
        int kept = 1;                                   // the one in use
        for (Path p : all) {
            if (p.getFileName().equals(file.getFileName()) || ++kept <= Math.max(1, cap)) continue;
            try {
                if (Files.deleteIfExists(p)) log.accept("data files: " + p.getFileName() + " removed, the least recently used (data.cacheFiles " + cap + ")");
            } catch (IOException e) {
                log.accept("data files: " + p.getFileName() + " not removed (" + e + ")");
            }
        }
    }
}
