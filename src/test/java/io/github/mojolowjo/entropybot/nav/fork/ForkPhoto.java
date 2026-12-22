package io.github.mojolowjo.entropybot.nav.fork;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Off Baritone, step 9h: the answers our Baritone fork (1.11.3-entropy) gave to the cases of the "matches the fork" tests,
 * kept in {@code src/test/resources/fork-photo/<name>.txt.gz}, so those tests go on without the jar.
 *
 * <p><b>A photo, not a truth.</b> It says what the fork did on the day it was taken. Where ours is better on purpose, do not
 * touch the .gz: add a line to {@code fork-photo/<name>.changes.txt} (plain text, tab between the parts):
 * <pre>where &lt;TAB&gt; our answer now &lt;TAB&gt; the reason</pre>
 * A failed test prints its differences as such lines, with the fork's answer where the reason goes; {@code *} in the first two
 * parts stands for any text. A line that no
 * longer covers a difference fails the test, so the list never holds dead entries.
 *
 * <p>The file: '#' lines say what it is; a '=' line gives the next answer number its text; every other line is a row, its
 * key, a tab, and the numbers of its answers ({@code number*count} for a run). One answer may hold several parts split by
 * '|' (the test names them). While the fork's jar is in {@code libs/}, {@code nav/forkjar/ForkPhotoTest} checks that the
 * photo is still what the fork says; {@code ./gradlew test --tests '*ForkPhotoTest*' -PforkPhoto} takes it anew.
 */
public final class ForkPhoto {
    private ForkPhoto() {}

    static final Path RESOURCES = Path.of("src/test/resources/fork-photo");

    /** Stands where the reason goes in a printed difference; never a reason itself. */
    private static final String FORK_WAS = "(the fork:";

    /** Takes one row of answers after the other. */
    public interface Rows { void row(String key, List<String> answers) throws Exception; }

    /** A test's cases, asked of one side (ours or the fork): gives its rows, always in the same order. */
    public interface Cases { void ask(Rows out) throws Exception; }

    /** What the answers of a row are: where answer {@code i} was asked, and the names of its parts. */
    public record Names(IntFunction<String> at, String... parts) {}

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\t", "\\t"); }

    /** Writes the photo from the fork's side. */
    public static void take(String name, String about, Cases fork) throws Exception {
        Files.createDirectories(RESOURCES);
        // the gzip header Java writes holds no time stamp, so the same answers give the same file
        try (OutputStream o = Files.newOutputStream(RESOURCES.resolve(name + ".txt.gz"));
             Writer w = new OutputStreamWriter(new GZIPOutputStream(o) {{ def.setLevel(9); }}, StandardCharsets.UTF_8)) {
            w.write("# A PHOTO of what the Baritone fork 1.11.3-entropy answered, not a truth. See nav/fork/ForkPhoto.java.\n# " + about + "\n");
            Map<String, Integer> number = new HashMap<>();
            fork.ask((key, answers) -> {
                StringBuilder row = new StringBuilder(esc(key)).append('\t');
                for (int i = 0, n; i < answers.size(); i += n) {
                    String a = answers.get(i);
                    n = 1;
                    while (i + n < answers.size() && answers.get(i + n).equals(a)) n++;
                    Integer id = number.get(a);
                    if (id == null) {
                        id = number.size();
                        number.put(a, id);
                        w.write("=" + esc(a) + "\n");
                    }
                    if (i > 0) row.append(' ');
                    row.append(id);
                    if (n > 1) row.append('*').append(n);
                }
                w.write(row.append('\n').toString());
            });
        }
    }

    /** What a comparison saw. */
    public record Seen(long rows, long answers, int changed) {}

    private record Change(String line, Pattern where, Pattern answer, boolean[] used) {}

    private static Pattern glob(String s) {
        return Pattern.compile("\\Q" + s.replace("*", "\\E.*\\Q") + "\\E", Pattern.DOTALL);
    }

    static List<Change> changes(List<String> lines) {
        List<Change> out = new ArrayList<>();
        for (String l : lines) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] p = l.split("\t");
            assertTrue(p.length == 3 && !p[2].isBlank() && !p[2].startsWith(FORK_WAS), "a changes line is where<TAB>our answer<TAB>your reason: " + l);
            out.add(new Change(l, glob(p[0]), glob(p[1]), new boolean[1]));
        }
        return out;
    }

    /** Asks {@code side} every case and fails where it answers other than the photo and no changes line says why. */
    public static Seen compare(String name, Names names, Cases side) throws Exception {
        Path ch = RESOURCES.resolve(name + ".changes.txt");
        return compare(name, names, side, changes(Files.exists(ch) ? Files.readAllLines(ch) : List.of()));
    }

    /** As {@link #compare(String, Names, Cases)} with no changes allowed: the fork itself against its photo. */
    public static Seen compareExact(String name, Names names, Cases side) throws Exception { return compare(name, names, side, List.of()); }

    static Seen compare(String name, Names names, Cases side, List<Change> changes) throws Exception {
        InputStream in = ForkPhoto.class.getResourceAsStream("/fork-photo/" + name + ".txt.gz");
        assertNotNull(in, "no photo fork-photo/" + name + ".txt.gz");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(in, 1 << 16), StandardCharsets.UTF_8))) {
            return compare(name, names, side, changes, r);
        }
    }

    static Seen compare(String name, Names names, Cases side, List<Change> changes, BufferedReader photo) throws Exception {
        List<String> texts = new ArrayList<>(), diffs = new ArrayList<>();
        long[] n = new long[4];                       // rows, answers, differences, differences a changes line covers
        side.ask((key, answers) -> {
            String line = nextRow(photo, texts);
            assertNotNull(line, "the photo " + name + " ends before the row " + key + ": a case was added; it needs an answer (ForkPhoto)");
            int tab = line.indexOf('\t');
            assertTrue(line.substring(0, tab).equals(esc(key)), "the photo " + name + " has the row " + line.substring(0, tab) + " where the test asks " + key
                    + ": the cases changed (or the game's blocks did)");
            int i = 0;
            for (String run : tab + 1 == line.length() ? new String[0] : line.substring(tab + 1).split(" ")) {
                int star = run.indexOf('*');
                String was = texts.get(Integer.parseInt(star < 0 ? run : run.substring(0, star)));
                for (int k = star < 0 ? 1 : Integer.parseInt(run.substring(star + 1)); k > 0; k--, i++) {
                    assertTrue(i < answers.size(), key + ": the photo has more answers than the " + answers.size() + " given");
                    String now = esc(answers.get(i));
                    if (!was.equals(now)) differ(names, key + " " + names.at().apply(i), was, now, changes, diffs, n);
                }
            }
            assertTrue(i == answers.size(), key + ": the photo has " + i + " answers, the side gave " + answers.size());
            n[0]++;
            n[1] += i;
        });
        String left = nextRow(photo, texts);
        assertTrue(left == null, () -> "the photo " + name + " has rows the test no longer asks, first: " + left.substring(0, left.indexOf('\t')));
        assertTrue(diffs.isEmpty(), () -> n[2] + " answers differ from the photo " + name + " (" + n[1] + " compared), first ones:\n" + String.join("\n", diffs));
        for (Change c : changes) assertTrue(c.used()[0], "fork-photo/" + name + ".changes.txt: this line covers no difference any more, take it out: " + c.line());
        return new Seen(n[0], n[1], (int) n[3]);
    }

    private static void differ(Names names, String where, String was, String now, List<Change> changes, List<String> diffs, long[] n) {
        String[] a = was.split("\\|", -1), b = now.split("\\|", -1);
        boolean parts = a.length == b.length && a.length == names.parts().length;
        for (int i = 0; i < (parts ? a.length : 1); i++) {
            String x = parts ? a[i] : was, y = parts ? b[i] : now, at = parts ? where + " " + names.parts()[i] : where;
            if (x.equals(y)) continue;
            Change c = changes.stream().filter(k -> k.where().matcher(at).matches() && k.answer().matcher(y).matches()).findFirst().orElse(null);
            if (c != null) {
                c.used()[0] = true;
                n[3]++;
                continue;
            }
            n[2]++;
            if (diffs.size() < 25) diffs.add(at + "\t" + cut(y, x) + "\t" + FORK_WAS + " " + cut(x, y) + ")");
        }
    }

    /** A long answer (a whole path) is cut to where the two part, a star at each cut, so the line still works as a changes line. */
    private static String cut(String s, String other) {
        if (s.length() <= 200) return s;
        int from = 0;
        while (from < Math.min(s.length(), other.length()) && s.charAt(from) == other.charAt(from)) from++;
        from = Math.max(0, Math.min(from, s.length()) - 40);
        int to = Math.min(s.length(), from + 200);
        return (from > 0 ? "*" : "") + s.substring(from, to) + (to < s.length() ? "*" : "");
    }

    /** The next row's line; the answer texts before it are added to {@code texts}. Null: the photo ends. */
    private static String nextRow(BufferedReader r, List<String> texts) throws IOException {
        for (String l; (l = r.readLine()) != null; ) {
            if (l.startsWith("=")) texts.add(l.substring(1));
            else if (!l.startsWith("#")) return l;
        }
        return null;
    }
}
