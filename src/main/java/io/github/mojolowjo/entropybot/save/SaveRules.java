package io.github.mojolowjo.entropybot.save;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Save points (plans/save-points.md section 6): when to save, which saves stay, what a trouble is called and how often it came.
 * <ul>
 * <li>Rolling: every {@code save.everyS}, and when a walk starts or the plan changed, never two within {@code save.minGapS};
 * the oldest that nothing holds goes past {@code save.keep}.</li>
 * <li>Kept: a trouble keeps the last save made before the step in trouble began, and the one before that. The same trouble
 * (kind, words without numbers, order) again within {@link #SAME_PLACE} blocks only counts up; past {@code save.pinMax}
 * troubles a new one is listed and keeps nothing.</li>
 * <li>The plan changed {@link #FLIPS} times within {@link #FLIP_MS}: a trouble of its own ("plan flips").</li>
 * </ul>
 * Times are the wall clock's: a save costs wall time. Pure (JUnit: SaveRulesTest). Loader notes: none.
 */
public final class SaveRules {
    static final int SAME_PLACE = 16;       // structural: a chunk's width, "the same spot" (design section 6)
    static final int FLIPS = 3;             // structural: plan changes that make a flip (design section 6)
    static final long FLIP_MS = 60_000;     // structural: ... within a minute
    static final long STEP_START_MS = 1_000;   // structural: the save a step's own start asked for is made a tick after it: still the spot before
    static final long SLOW_MS = 500;        // structural: a save that stops the game longer than this is one too many (design section 5)
    static final double SLOW_EVERY_S = 60;  // structural: ... and then the timer's least gap (design section 5)
    static final int NAME_CHARS = 110;      // structural: a trouble's name is a list entry, not the whole reason

    /** The time of a save an earlier game left on disk: no trouble of this game keeps it. */
    public static final long EARLIER = Long.MIN_VALUE;

    /** One save made: its number, when (wall ms), its folder's name. */
    public record Made(int number, long at, String folder) {}

    /** One trouble: its name, where it first came, how often, the numbers of the saves it keeps (the earlier first). */
    public static final class Trouble {
        public final String name, kind, order, why;
        public final int[] at;
        public final long firstAt;
        public int times = 1;
        public final List<Integer> saves = new ArrayList<>();

        Trouble(String name, String kind, String order, String why, int[] at, long firstAt) {
            this.name = name;
            this.kind = kind;
            this.order = order;
            this.why = why;
            this.at = at;
            this.firstAt = firstAt;
        }

        /** "walk failed: move failed (goal.coal): 4 times, first save 12". */
        public String text() {
            return name + ": " + times + (times == 1 ? " time" : " times") + (saves.isEmpty() ? ", no save kept" : ", saves " + saves);
        }
    }

    private final List<Made> made = new ArrayList<>();
    private final Map<Integer, Boolean> pinned = new LinkedHashMap<>();
    private final List<Trouble> troubles = new ArrayList<>();
    private final ArrayDeque<Long> changes = new ArrayDeque<>();
    private long lastTry = Long.MIN_VALUE / 2, stepSince = Long.MIN_VALUE / 2;
    private String asked;
    private boolean slow;

    /** The number the next save gets, going on from what is on disk. */
    private int next = 1;

    /** Saves found on disk when the world was joined ({@code keep}: never rolled away). */
    public void found(Made m, boolean keep) {
        made.add(m);
        if (keep) pinned.put(m.number(), true);
        next = Math.max(next, m.number() + 1);
    }

    public int next() { return next; }

    public List<Made> made() { return List.copyOf(made); }

    public boolean pinned(int number) { return pinned.containsKey(number); }

    public List<Trouble> troubles() { return List.copyOf(troubles); }

    /** Something worth a save is about to happen (a walk starts, the plan changed): the next tick saves unless one is too near. */
    public void ask(String why) { asked = why; }

    /** A step begins now: a trouble in it keeps saves from before this. */
    public void stepBegan(long now) { stepSince = now; }

    /** Why to save now, or null. */
    public String due(long now) {
        if (now - lastTry < (long) (Tuning.get("save.minGapS") * 1000)) return null;              // structural: s to ms
        if (asked != null) return asked;
        double every = slow ? Math.max(SLOW_EVERY_S, Tuning.get("save.everyS")) : Tuning.get("save.everyS");
        return now - lastTry >= (long) (every * 1000) ? "timer" : null;       // structural: s to ms
    }

    /** A save stopped the game for {@code ms}: past {@link #SLOW_MS} the timer goes to {@link #SLOW_EVERY_S} (true the first time). */
    public boolean took(long ms) {
        if (slow || ms <= SLOW_MS) return false;
        slow = true;
        return true;
    }

    /** A save was tried and skipped (no good moment): the next try waits the gap. */
    public void skipped(long now) {
        lastTry = now;
        asked = null;
    }

    /** A save was made; the folders to delete now (the oldest nothing holds, past save.keep). */
    public List<Made> made(Made m, boolean keep) {
        skipped(m.at());
        found(m, keep);
        List<Made> out = new ArrayList<>();
        int rolling = 0;
        for (Made x : made) if (!pinned(x.number())) rolling++;
        for (var it = made.iterator(); it.hasNext() && rolling > Math.max(2, Tuning.i("save.keep")); ) {     // structural: a trouble needs two saves back
            Made x = it.next();
            if (pinned(x.number())) continue;
            it.remove();
            out.add(x);
            rolling--;
        }
        return out;
    }

    /**
     * Trouble at {@code feet} (null: not known). The trouble, new or counted up; its {@link Trouble#saves} were kept now when
     * its count is 1. A trouble of a step ("walk", "step") looks back to before the step began, any other to now.
     */
    public Trouble trouble(String kind, String why, String order, int[] feet, long now) {
        String name = name(kind, why, order);
        for (Trouble t : troubles)
            if (t.name.equals(name) && near(t.at, feet)) {
                t.times++;
                return t;
            }
        Trouble t = new Trouble(name, kind, order, why, feet == null ? null : feet.clone(), now);
        troubles.add(t);
        int holding = 0;
        for (Trouble x : troubles) if (!x.saves.isEmpty()) holding++;
        if (holding >= Tuning.i("save.pinMax")) return t;
        boolean ofStep = kind.equals("walk") || kind.equals("step");
        long before = ofStep ? Math.min(now, stepSince + STEP_START_MS) : now;
        for (int i = made.size() - 1; i >= 0 && t.saves.size() < 2; i--)          // structural: the spot, and how it got there
            if (made.get(i).at() != EARLIER && made.get(i).at() <= before) t.saves.add(0, made.get(i).number());
        if (t.saves.isEmpty() && !made.isEmpty() && made.get(made.size() - 1).at() != EARLIER) t.saves.add(made.get(made.size() - 1).number());   // none before the step: the nearest there is
        for (int n : t.saves) pinned.put(n, true);
        return t;
    }

    /** The plan changed: true when that makes a flip (told once, then counted from none). */
    public boolean planChanged(long now) {
        changes.addLast(now);
        while (!changes.isEmpty() && now - changes.peekFirst() > FLIP_MS) changes.removeFirst();
        if (changes.size() < FLIPS) return false;
        changes.clear();
        return true;
    }

    private static boolean near(int[] a, int[] b) {
        if (a == null || b == null) return a == b;
        return Math.abs(a[0] - b[0]) <= SAME_PLACE && Math.abs(a[1] - b[1]) <= SAME_PLACE && Math.abs(a[2] - b[2]) <= SAME_PLACE;    // structural: x y z
    }

    /** "walk: move failed at # # # (goal.coal)": numbers out, so the same trouble elsewhere has the same name. */
    public static String name(String kind, String why, String order) {
        String w = why == null ? "" : why.replaceAll("-?\\d+(\\.\\d+)?", "#").replaceAll("(# ?,? ?)+", "# ").replaceAll("\\s+", " ").trim();
        if (w.length() > NAME_CHARS) w = w.substring(0, NAME_CHARS).trim();
        return kind + ": " + w + (order == null ? "" : " (" + order + ")");
    }

    /** A save folder's name: "012-153012-walk-to-26-63-35". */
    public static String folder(int number, String clock, String why) {
        String w = why == null ? "" : why.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (w.length() > 40) w = w.substring(0, 40).replaceAll("-+$", "");     // structural: a folder name to read, not the reason
        return String.format(Locale.ROOT, "%03d-%s%s", number, clock, w.isEmpty() ? "" : "-" + w);
    }
}
