package io.github.mojolowjo.entropybot.nav.steer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scenario library (m0j 2026-11-29: "save simulated scenarios so all it has to do is find one that is similar"): the
 * try that got there, kept by the {@link Scene} fingerprint of the spot it started from. The steerer asks the book
 * first; the ghost still runs that one try, and only a try that reaches the target in it is used, so a stale or wrong
 * entry costs one try and a fallback to the full search. An entry that misses {@code maxMisses} times in a row is
 * dropped. Filled from every steer that reaches its target (later also the scripted moves and the owner's recorded
 * jumps, the plan's next steps).
 *
 * <p>Lines for the file ({@link #lines}, {@link #read}): {@code key \t first \t switchAt \t then \t uses}, choices by
 * name ({@link Choice#OPTIONS}, {@link Choice#THEN}); a line that does not read is skipped and counted.
 *
 * <p>Pure (JUnit: ScenarioBookTest). Loader notes: none; the file is DriveLive's.
 */
public final class ScenarioBook {
    /** One kept try: what to hold, how often it was used, and misses in a row. */
    static final class Entry {
        Option option;
        int uses, misses;

        Entry(Option option, int uses) {
            this.option = option;
            this.uses = uses;
        }
    }

    private final Map<String, Entry> entries = new HashMap<>();
    private final int maxMisses, maxEntries;
    private long hits, misses, added, skipped;
    private boolean changed;

    public ScenarioBook(int maxMisses, int maxEntries) {
        this.maxMisses = maxMisses;
        this.maxEntries = maxEntries;
    }

    /** The kept try for this spot, or null. */
    public Option get(String key) {
        Entry e = key == null ? null : entries.get(key);
        return e == null ? null : e.option;
    }

    /** The kept try reached the target again. */
    public void hit(String key) {
        Entry e = entries.get(key);
        if (e == null) return;
        hits++;
        e.uses++;
        e.misses = 0;
        changed = true;
    }

    /** The kept try did not reach the target this time; dropped after maxMisses in a row. */
    public void miss(String key) {
        Entry e = entries.get(key);
        if (e == null) return;
        misses++;
        if (++e.misses >= maxMisses) entries.remove(key);
        changed = true;
    }

    /** A try that reached the target from this spot (a new spot, or a better-known one replaced). */
    public void put(String key, Option o) {
        if (key == null) return;
        Entry e = entries.get(key);
        if (e != null) {
            if (!e.option.equals(o)) {
                e.option = o;
                e.misses = 0;
                changed = true;
            }
            return;
        }
        if (entries.size() >= maxEntries) return;                              // full: the book keeps what it has
        entries.put(key, new Entry(o, 0));
        added++;
        changed = true;
    }

    public int size() { return entries.size(); }

    /** Changed since the last {@link #saved}. */
    public boolean changed() { return changed; }

    public void saved() { changed = false; }

    public String status() {
        return String.format(Locale.ROOT, "scenario book: %d kept, %d hits, %d misses, %d added this session%s", entries.size(), hits, misses, added,
                skipped > 0 ? ", " + skipped + " unreadable lines skipped" : "");
    }

    public long hits() { return hits; }
    public long misses() { return misses; }
    public long added() { return added; }

    /** The book as file lines. */
    public List<String> lines() {
        List<String> out = new ArrayList<>(entries.size());
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            Option o = e.getValue().option;
            out.add(e.getKey() + "\t" + o.first().name() + "\t" + (o.single() ? -1 : o.switchAt()) + "\t" + o.then().name() + "\t" + e.getValue().uses);
        }
        return out;
    }

    /** Reads file lines into the book. */
    public void read(List<String> lines) {
        for (String l : lines) {
            String[] f = l.split("\t");
            if (f.length < 5) {
                skipped++;
                continue;
            }
            Choice first = byName(f[1]), then = byName(f[3]);
            int at;
            try {
                at = Integer.parseInt(f[2]);
                if (first == null || then == null) throw new NumberFormatException("no such choice: " + f[1] + " / " + f[3]);
                Option o = at < 0 ? Option.of(first) : new Option(first, at, then);
                if (entries.size() < maxEntries) entries.put(f[0], new Entry(o, Integer.parseInt(f[4])));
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
