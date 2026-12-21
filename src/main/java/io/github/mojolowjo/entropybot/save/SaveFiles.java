package io.github.mojolowjo.entropybot.save;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.function.Predicate;

/**
 * Save points: a folder copied file by file. A file whose size and time are the last save's own is linked to that save's
 * copy (one file on disk, two names), so a rolling save costs only what changed. A save's files are never written again: a
 * replay copies them out. Pure (JUnit: SaveFilesTest). Loader notes: none.
 */
public final class SaveFiles {
    private SaveFiles() {}

    /** What a copy cost: bytes copied, files copied, files linked. */
    public record Cost(long bytes, int copied, int linked) {
        public Cost plus(Cost o) { return new Cost(bytes + o.bytes, copied + o.copied, linked + o.linked); }
    }

    /** {@code from} into {@code to}; {@code before}: the same folder of the save before, or null; {@code skip}: relative paths left out. */
    public static Cost copy(Path from, Path to, Path before, Predicate<Path> skip) throws IOException {
        long[] bytes = {0};
        int[] n = {0, 0};
        Files.createDirectories(to);
        Files.walkFileTree(from, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                Path rel = from.relativize(d);
                if (!d.equals(from) && skip.test(rel)) return FileVisitResult.SKIP_SUBTREE;
                Files.createDirectories(to.resolve(rel.toString()));
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Path rel = from.relativize(f);
                if (skip.test(rel)) return FileVisitResult.CONTINUE;
                Path out = to.resolve(rel.toString()), old = before == null ? null : before.resolve(rel.toString());
                if (old != null && same(old, a) && link(out, old)) {
                    n[1]++;
                    return FileVisitResult.CONTINUE;
                }
                Files.copy(f, out, StandardCopyOption.COPY_ATTRIBUTES);
                bytes[0] += a.size();
                n[0]++;
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFileFailed(Path f, IOException e) throws IOException {
                if (e instanceof java.nio.file.NoSuchFileException) return FileVisitResult.CONTINUE;      // a writer's temp file, renamed meanwhile
                throw e;
            }
        });
        return new Cost(bytes[0], n[0], n[1]);
    }

    private static boolean same(Path old, BasicFileAttributes a) throws IOException {
        if (!Files.exists(old)) return false;
        BasicFileAttributes o = Files.readAttributes(old, BasicFileAttributes.class);
        return o.size() == a.size() && micros(o) == micros(a);
    }

    /** A copied file's time keeps microseconds, the original's has nanoseconds. */
    private static long micros(BasicFileAttributes a) { return a.lastModifiedTime().to(java.util.concurrent.TimeUnit.MICROSECONDS); }

    private static boolean link(Path out, Path old) {
        try {
            Files.createLink(out, old);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;                       // no links on this disk: copied instead
        }
    }

    /** A save's folder and all in it gone. */
    public static void delete(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        Files.walkFileTree(dir, new SimpleFileVisitor<>() {
            @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                Files.delete(f);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                if (e != null) throw e;
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    /** The last {@code bytes} of a text file, from the first whole line. */
    public static String tail(Path f, int bytes) throws IOException {
        try (var ch = Files.newByteChannel(f)) {
            long at = Math.max(0, ch.size() - bytes);
            ch.position(at);
            var buf = java.nio.ByteBuffer.allocate((int) (ch.size() - at));
            while (buf.hasRemaining() && ch.read(buf) >= 0) { /* until full */ }
            String s = new String(buf.array(), 0, buf.position(), java.nio.charset.StandardCharsets.UTF_8);
            return at == 0 ? s : s.substring(s.indexOf('\n') + 1);
        }
    }
}
