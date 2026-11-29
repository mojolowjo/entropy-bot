package io.github.mojolowjo.entropybot.nav.steer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scenario library (m0j 2026-11-29: "save simulated scenarios so all it has to do is find one that is similar";
 * "anything the hitbox touches should be saved"): the tries that got there, kept by the {@link Scene} key of the spot
 * they started from (the target's offset and the body), each with the blocks its hitbox touched and their kinds. A
 * kept try matches a spot when every block it touched is the same kind here; the blocks it never touched do not count.
 * The steerer runs the matching tries first (most used first); the ghost still runs each, and only one that reaches
 * the target in it is used, so a stale or wrong entry costs one try and a fallback to the full search. An entry that
 * misses {@code maxMisses} times in a row is dropped. A key keeps at most {@code perKey} tries; a new one then takes
 * the place of the least used.
 *
 * <p>Lines for the file ({@link #lines}, {@link #read}): {@code key \t first \t switchAt \t then \t uses \t cells},
 * choices by name ({@link Choice#OPTIONS}, {@link Choice#THEN}), cells as {@code packed:kind} with commas, one line
 * per kept try; a line that does not read (an older file's 5-field lines) is skipped and counted.
 *
 * <p>Pure (JUnit: ScenarioBookTest). Loader notes: none; the file is DriveLive's.
 */
public final class ScenarioBook {
    /** One kept try: what to hold, the blocks it touched (packed turned offsets) and their kinds, uses, misses in a row. */
    public static final class Entry {
        final String key;
        Option option;
        final int[] cells, kinds;
        int uses, misses;

        Entry(String key, Option option, int[] cells, int[] kinds, int uses) {
            this.key = key;
            this.option = option;
            this.cells = cells;
            this.kinds = kinds;
            this.uses = uses;
        }

        public Option option() { return option; }

        boolean matches(Scene.Spot s) {
            for (int i = 0; i < cells.length; i++) if (s.kindAt(cells[i]) != kinds[i]) return false;
            return true;
        }

        boolean sameCells(int[] c, int[] k) {
            return Arrays.equals(cells, c) && Arrays.equals(kinds, k);
        }
    }

    private final Map<String, List<Entry>> entries = new HashMap<>();
    private final int maxMisses, maxEntries, perKey;
    private int size;
    private long hits, misses, added, skipped;
    private boolean changed;

    public ScenarioBook(int maxMisses, int maxEntries, int perKey) {
        this.maxMisses = maxMisses;
        this.maxEntries = maxEntries;
        this.perKey = perKey;
    }

    /** The kept tries that match this spot, most used first. */
    public List<Entry> find(Scene.Spot s) {
        List<Entry> out = new ArrayList<>();
        if (s == null) return out;
        List<Entry> l = entries.get(s.key);
        if (l == null) return out;
        for (Entry e : l) if (e.matches(s)) out.add(e);
        out.sort((a, b) -> Integer.compare(b.uses, a.uses));
        return out;
    }

    /** The kept try reached the target again. */
    public void hit(Entry e) {
        hits++;
        e.uses++;
        e.misses = 0;                                                          // review: a hit alone does not rewrite the file
    }

    /** The kept try did not reach the target this time; dropped after maxMisses in a row. */
    public void miss(Entry e) {
        misses++;
        if (++e.misses >= maxMisses) {
            List<Entry> l = entries.get(e.key);
            if (l != null && l.remove(e)) {
                size--;
                if (l.isEmpty()) entries.remove(e.key);
            }
        }
        changed = true;
    }

    /**
     * A try that reached the target from this spot, with the world cells its hitbox touched (x, y, z triples). Kept
     * unless the same try with the same cells is there already, or a cell is too far to pack.
     */
    public void put(Scene.Spot s, Option o, int[] touched) {
        if (s == null || touched == null) return;
        int[][] ck = s.cellsOf(touched);
        if (ck == null) return;
        sortCells(ck);
        List<Entry> l = entries.computeIfAbsent(s.key, k -> new ArrayList<>());
        for (Entry e : l) {
            if (e.sameCells(ck[0], ck[1])) {
                if (!e.option.equals(o)) {                                     // the same blocks, a better-known try now
                    e.option = o;
                    e.misses = 0;
                    changed = true;
                }
                return;
            }
        }
        if (l.size() >= perKey) {                                              // full for this key: the least used goes
            Entry least = l.get(0);
            for (Entry e : l) if (e.uses < least.uses) least = e;
            l.remove(least);
            size--;
        } else if (size >= maxEntries) {
            if (l.isEmpty()) entries.remove(s.key);
            return;                                                            // full: the book keeps what it has
        }
        l.add(new Entry(s.key, o, ck[0], ck[1], 0));
        size++;
        added++;
        changed = true;
    }

    /** The cells in packed order, so the same blocks compare equal however the try touched them. */
    private static void sortCells(int[][] ck) {
        int n = ck[0].length;
        long[] pk = new long[n];
        for (int i = 0; i < n; i++) pk[i] = (long) ck[0][i] << 32 | (ck[1][i] & 0xFFFFFFFFL);
        Arrays.sort(pk);
        for (int i = 0; i < n; i++) {
            ck[0][i] = (int) (pk[i] >> 32);
            ck[1][i] = (int) pk[i];
        }
    }

    public int size() { return size; }

    /** Changed since the last {@link #saved}. */
    public boolean changed() { return changed; }

    public void saved() { changed = false; }

    /** A write failed: write again next time. */
    public void unsaved() { changed = true; }

    public String status() {
        return String.format(Locale.ROOT, "scenario book: %d kept for %d spots, %d hits, %d misses, %d added this session%s", size, entries.size(), hits, misses, added,
                skipped > 0 ? ", " + skipped + " unreadable lines skipped" : "");
    }

    public long hits() { return hits; }
    public long misses() { return misses; }
    public long added() { return added; }

    /** The book as file lines. */
    public List<String> lines() {
        List<String> out = new ArrayList<>(size);
        for (List<Entry> l : entries.values()) {
            for (Entry e : l) {
                Option o = e.option;
                StringBuilder c = new StringBuilder();
                for (int i = 0; i < e.cells.length; i++) {
                    if (i > 0) c.append(',');
                    c.append(e.cells[i]).append(':').append(e.kinds[i]);
                }
                out.add(e.key + "\t" + o.first().name() + "\t" + (o.single() ? -1 : o.switchAt()) + "\t" + o.then().name() + "\t" + e.uses + "\t" + c);
            }
        }
        return out;
    }

    /** Reads file lines into the book. */
    public void read(List<String> lines) {
        for (String l : lines) {
            String[] f = l.split("\t");
            if (f.length != 6) {
                skipped++;
                continue;
            }
            Choice first = byName(f[1]), then = byName(f[3]);
            try {
                int at = Integer.parseInt(f[2]);
                if (first == null || then == null) throw new NumberFormatException("no such choice: " + f[1] + " / " + f[3]);
                Option o = at < 0 ? Option.of(first) : new Option(first, at, then);
                String[] cs = f[5].isEmpty() ? new String[0] : f[5].split(",");
                int[] cells = new int[cs.length], kinds = new int[cs.length];
                for (int i = 0; i < cs.length; i++) {
                    int colon = cs[i].indexOf(':');
                    if (colon < 0) throw new NumberFormatException("no kind in " + cs[i]);
                    cells[i] = Integer.parseInt(cs[i].substring(0, colon));
                    kinds[i] = Integer.parseInt(cs[i].substring(colon + 1));
                }
                List<Entry> list = entries.computeIfAbsent(f[0], k -> new ArrayList<>());
                if (size < maxEntries && list.size() < perKey) {
                    list.add(new Entry(f[0], o, cells, kinds, Integer.parseInt(f[4])));
                    size++;
                } else if (list.isEmpty()) {
                    entries.remove(f[0]);
                }
            } catch (NumberFormatException e) {
                skipped++;
            }
        }
    }

    static Choice byName(String n) {
        for (Choice c : Choice.OPTIONS) if (c.name().equals(n)) return c;
        for (Choice c : Choice.THEN) if (c.name().equals(n)) return c;
        return Choice.STILL.name().equals(n) ? Choice.STILL : null;
    }
}
