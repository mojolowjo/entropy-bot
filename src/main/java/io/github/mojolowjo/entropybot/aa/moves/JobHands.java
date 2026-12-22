package io.github.mojolowjo.entropybot.aa.moves;

import java.util.ArrayList;
import java.util.List;

/**
 * Backbone step 3 (BARITONE_BACKBONE.md, owner: "AA is the driver, Baritone is the car"): the hands of the small
 * building jobs (shelter, dig-out, place / pick up a table or furnace, restore, farm planting). A job asks for one
 * thing at a time, every tick, by the same call: break this cell, or right-click this face with this item. The first
 * call starts it on the fork's {@code BurrowProcess.startJob} (Baritone's look, click handling, tool and item choice),
 * the next ones follow it: RUNNING, then DONE once, or FAILED once with the stage, the block and the guard's verdict
 * on the cell. A different request replaces the running one. Decides nothing: the job chose the cell, took its
 * leases and keeps its own tries. Pure (no game classes): JUnit runs it on a fake hand. Never throws.
 */
public final class JobHands {
    /** Warnings (pure class: the game's log is set by {@link #get()}; tests print). */
    static volatile java.util.function.Consumer<String> warn = System.err::println;
    public enum State { RUNNING, DONE, FAILED }

    /** {@code cell}: on DONE, the cell the fork worked on when it says (placeNear: the cell it chose), else null. */
    public record Result(State state, String why, int[] cell) {
        public Result(State state, String why) { this(state, why, null); }
        public boolean running() { return state == State.RUNNING; }
        public boolean done() { return state == State.DONE; }
        public boolean failed() { return state == State.FAILED; }
    }

    /** One right-click on block {@code on} with item {@code item} (null = the hand); Baritone picks the face it sees. */
    public record Click(int[] on, String item) {}

    /** What JobHands asks Baritone for. The real one is {@code hands.OwnHand}. */
    public interface Hand {
        void start(List<int[]> dig, List<Click> clicks, int timeoutTicks);

        /**
         * Builder placements: Baritone's BuilderProcess builds these cells, each with its item from the bag (a
         * schematic leg); it picks the stand spot, the face, the look and the click. Status / cancel then follow it.
         */
        void startBuild(List<int[]> cells, List<String> items, int timeoutTicks, boolean replace);

        /**
         * one-planner: put one block item near me: the fork's {@code IBuilderProcess.placeNear} picks the cell within
         * {@code radius} (free, reachable, the guard allowing), the stand, the face and the click; the mod names no cell.
         * Status / cancel then follow it; no cell fits: FAILED at once with the fork's reason.
         */
        default void startPlaceNear(String item, int radius, int timeoutTicks) { throw new UnsupportedOperationException("these hands cannot place near"); }

        /**
         * 0.39.z62 item 1a: as above with a constraint: {@code keepClear} - cells a later step of the chain uses (a strip's
         * first tunnel cells, a walk's first path cells), refused by the leg's cell check, so Baritone picks another cell.
         * The mod still names no cell to place on. Hands without it ignore the constraint.
         */
        default void startPlaceNear(String item, int radius, int timeoutTicks, List<int[]> keepClear) { startPlaceNear(item, radius, timeoutTicks); }

        /**
         * Use block {@code on} with whatever is in hand (a table, furnace, chest, bed): the fork's
         * {@code IInteractProcess.use} gets within reach, looks, clicks; DONE when a menu opened or the block changed,
         * FAILED with the fork's reason. Status / cancel then follow it.
         */
        default void startUse(int[] on) { throw new UnsupportedOperationException("these hands cannot use a block"); }

        /** A higher temporary Baritone process (a reflex goal, the pause, a danger burrow) holds control now. */
        boolean reflexActive();

        /** RUNNING / DONE / FAILED of the last start, with its line. */
        Car.Status status();

        void cancel(String why);

        /** "; guard on &lt;block&gt; at x y z: allowed / refused: why" for this action ("break" / "place") on the cell, or "". */
        String verdict(String action, int[] cell);

        /** The LookBehavior target this tick (a job that clicks by position itself, the clear engine). */
        void look(double x, double y, double z);
    }


    /** Lost-control restarts (a pause or a cancel from elsewhere) before a request fails. */
    static int retriesMax() { return (int) io.github.mojolowjo.entropybot.aa.brain.Tuning.need("hands.retries"); }

    /**
     * Ticks a caller waits for a running build / click before it counts a try: twice a builder leg's limit (a reflex
     * pause in between resumes the leg within that).
     */
    public static long waitTicks() { return (long) (20 * io.github.mojolowjo.entropybot.aa.brain.Tuning.need("hands.waitS")); }

    private static JobHands live;

    /** The game's one: our own hands (off-baritone step 5). */
    public static synchronized JobHands get() {
        if (live == null) {
            live = new JobHands(io.github.mojolowjo.entropybot.commands.HandsLive.hand());
            warn = line -> io.github.mojolowjo.entropybot.Quiet.line(line.replaceFirst("^\\[entropybot\\] ", ""));
        }
        return live;
    }

    /** Review 4: leaving the world ends the running request (no clicks resumed in the next world) and forgets the hands. */
    public static synchronized void leftWorld() {
        if (live != null) live.stop("left the world");
        live = null;
    }

    private final Hand hand;
    private String key, who = "", action = "break";
    /** The request has its end (DONE / FAILED): no longer busy, the result waits for its own caller's next call. */
    private boolean finished;
    private Result result;
    private List<int[]> cells = List.of();
    private int[] verdictCell;
    private List<int[]> dig = List.of();
    private List<Click> clicks = List.of();
    private int timeout, retries;
    private Runnable onDone;
    private String lastFailWhy;
    private List<int[]> lastFailCells = List.of();

    private final java.util.function.LongSupplier clock;
    private long startedMs;
    private boolean buildReplace;

    public JobHands(Hand hand) {
        this(hand, io.github.mojolowjo.entropybot.aa.brain.GameClock::ms);
    }

    /** With a clock (JUnit): a reflex pause resumes the request until twice its time limit has passed on this clock. */
    public JobHands(Hand hand, java.util.function.LongSupplier clock) {
        this.hand = hand;
        this.clock = clock;
    }

    /** Break cell x y z (until air) for {@code who}; {@code timeoutTicks} for it. */
    public Result dig(int[] cell, int timeoutTicks, String who) {
        return request("dig " + c(cell), List.of(cell.clone()), List.of(), timeoutTicks, who, null, "break", cell);
    }

    /** Right-click block {@code on} with {@code item} (Baritone picks the face); {@code onDone} runs once when the world changed. */
    public Result click(int[] on, String item, int timeoutTicks, String who, Runnable onDone) {
        Click k = new Click(on.clone(), item);
        // the face (so the cell a block lands in) is the fork's pick: the verdict cell comes from its status
        return request("click " + c(on) + " " + item, List.of(), List.of(k), timeoutTicks, who, onDone, "place", on.clone());
    }

    /**
     * Use block {@code on} with the empty or held hand (a bed, a crafting table, a chest) through the fork's
     * InteractProcess (owner 2026-10-22: block interaction is Baritone's, apart from the placing hand): it stands within
     * reach, looks and clicks; called every tick until DONE (a menu opened or the block changed) or FAILED with the
     * fork's reason ("no stand within reach", "no face visible from ...", "clicked N times, nothing opened", ...).
     */
    public synchronized Result use(int[] on, String who) {
        String ks = "use " + c(on);
        // owner 2026-10-22: no mod clock on the use; the fork's InteractProcess ends it (arrival, no path, stuck, gone)
        int t = NO_CLOCK;
        if (key != null && ks.equals(key)) return request(ks, List.of(), List.of(), t, who, null, "place", null);
        if (key != null && !finished) return new Result(State.RUNNING, "waiting: my hands are busy with " + key + (this.who.isEmpty() ? "" : " for " + this.who));
        clear();
        key = ks;
        this.who = who == null ? "" : who;
        dig = List.of();
        clicks = List.of();
        useCell = on.clone();
        startedMs = clock.getAsLong();
        timeout = t;
        onDone = null;
        action = "place";
        verdictCell = null;
        retries = 0;
        cells = List.of(useCell);
        Result r = start();
        if (r.failed()) {
            Result f = r;
            clear();
            return f;
        }
        return r;
    }

    private int[] useCell;

    /** The use's timeout: none (a reflex pause resumes it whenever it ends). */
    public static final int NO_CLOCK = -1;   // structural: a marker, not a limit

    /**
     * Builder placements: put block item {@code item} into cell x y z as a one-block schematic leg (Baritone picks
     * where to stand, the face and the click); {@code onDone} runs once when the block is there.
     */
    public Result build(int[] cell, String item, int timeoutTicks, String who, Runnable onDone) {
        return build(List.of(cell.clone()), List.of(item), timeoutTicks, who, onDone, false);
    }

    /**
     * A few-block schematic leg (a shell, a seal): cells.get(i) gets items.get(i). {@code replace}: the job asks for
     * cells holding a block to be broken first (else such a cell fails the leg at its start).
     */
    public synchronized Result build(List<int[]> cells, List<String> items, int timeoutTicks, String who, Runnable onDone, boolean replace) {
        StringBuilder k = new StringBuilder("build");
        for (int i = 0; i < cells.size(); i++) k.append(i == 0 ? " " : ", ").append(c(cells.get(i))).append(' ').append(items.get(i));
        String ks = k.toString();
        if (key != null && ks.equals(key)) return request(ks, List.of(), List.of(), timeoutTicks, who, onDone, "place", cells.get(0));
        if (key != null && !finished) return new Result(State.RUNNING, "waiting: my hands are busy with " + key + (who.isEmpty() ? "" : " for " + who));
        clear();
        key = ks;
        this.who = who == null ? "" : who;
        dig = List.of();
        clicks = List.of();
        buildCells = List.copyOf(cells);
        buildItems = List.copyOf(items);
        buildReplace = replace;
        startedMs = clock.getAsLong();
        timeout = timeoutTicks;
        this.onDone = onDone;
        action = "place";
        verdictCell = cells.get(0);
        retries = 0;
        this.cells = buildCells;
        Result r = start();
        if (r.failed()) {
            Result f = r;
            clear();
            return f;
        }
        return r;
    }

    private List<int[]> buildCells;
    private List<String> buildItems;
    private String nearItem;
    private int nearRadius;
    /** 0.39.z62 item 1a: the cells the running place-near keeps free (empty: none). */
    private List<int[]> nearKeep = List.of();

    /**
     * one-planner: place block item {@code item} near me within {@code radius} (the fork picks the cell, the stand and
     * the face); called every tick until DONE or FAILED. FAILED carries the fork's reason ("no cell within 3 blocks",
     * "cannot reach: ...").
     */
    public synchronized Result placeNear(String item, int radius, int timeoutTicks, String who) {
        return placeNear(item, radius, timeoutTicks, who, List.of());
    }

    /** 0.39.z62 item 1a: as above, keeping {@code keepClear} free (a constraint for Baritone's pick, {@link Hand#startPlaceNear(String, int, int, List)}). */
    public synchronized Result placeNear(String item, int radius, int timeoutTicks, String who, List<int[]> keepClear) {
        String ks = "place " + item + " near me";
        if (key != null && ks.equals(key)) return request(ks, List.of(), List.of(), timeoutTicks, who, null, "place", null);
        if (key != null && !finished) return new Result(State.RUNNING, "waiting: my hands are busy with " + key + (this.who.isEmpty() ? "" : " for " + this.who));
        clear();
        key = ks;
        this.who = who == null ? "" : who;
        dig = List.of();
        clicks = List.of();
        nearItem = item;
        nearRadius = radius;
        nearKeep = keepClear == null ? List.of() : List.copyOf(keepClear);
        startedMs = clock.getAsLong();
        timeout = timeoutTicks;
        onDone = null;
        action = "place";
        verdictCell = null;
        retries = 0;
        cells = List.of();
        Result r = start();
        if (r.failed()) {
            Result f = r;
            clear();
            return f;
        }
        return r;
    }

    private synchronized Result request(String k, List<int[]> d, List<Click> cl, int t, String w, Runnable done, String act, int[] vc) {
        if (key != null && k.equals(key)) {
            if (!finished) {
                Result r = poll();
                if (!r.running()) clear();      // the caller has it now
                return r;
            }
            Result r = result;                // review 5: read once by its caller, then gone (no cache across requests)
            clear();
            return r;
        }
        // review 3: another caller's request still runs: this one waits (never cancels it)
        if (key != null && !finished) return new Result(State.RUNNING, "waiting: my hands are busy with " + key + (who.isEmpty() ? "" : " for " + who));
        clear();
        key = k;
        who = w == null ? "" : w;
        dig = d;
        clicks = cl;
        timeout = t;
        onDone = done;
        action = act;
        verdictCell = vc;
        retries = 0;
        startedMs = clock.getAsLong();
        List<int[]> all = new ArrayList<>(d);
        for (Click x : cl) {
            // the face is the fork's pick: the clicked block and every cell beside it count as touched
            int[] o = x.on();
            all.add(o);
            for (int[] dd : new int[][]{{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}}) all.add(new int[]{o[0] + dd[0], o[1] + dd[1], o[2] + dd[2]});
        }
        cells = all;
        Result r = start();
        if (r.failed()) {
            Result f = r;
            clear();
            return f;
        }
        return r;
    }

    private Result start() {
        try {
            if (useCell != null) hand.startUse(useCell);
            else if (nearItem != null) {
                if (nearKeep.isEmpty()) hand.startPlaceNear(nearItem, nearRadius, timeout);
                else hand.startPlaceNear(nearItem, nearRadius, timeout, nearKeep);
            }
            else if (buildCells != null) hand.startBuild(buildCells, buildItems, timeout, buildReplace);
            else hand.start(dig, clicks, timeout);
        } catch (RuntimeException e) {
            return finish(new Result(State.FAILED, key + ": start: " + e));
        }
        return new Result(State.RUNNING, "started " + key + (who.isEmpty() ? "" : " for " + who));
    }

    private Result poll() {
        Car.Status s;
        try {
            s = hand.status();
        } catch (RuntimeException e) {
            s = Car.Status.failed("status: " + e);
        }
        if (s == null) s = Car.Status.failed("the hand gave no status");
        String why = s.why() == null ? "" : s.why();
        lastWhy = why;                           // 0.39.z56 item 1: the step probe's "waiting" (no string built here)
        return switch (s.state()) {
            case RUNNING -> new Result(State.RUNNING, why);
            case DONE -> {
                Runnable r = onDone;
                onDone = null;
                if (r != null) {
                    try {
                        r.run();
                    } catch (RuntimeException e) {
                        // no silent failure: the job's own "when done" step broke, so the request is FAILED with why
                        warn.accept("[entropybot] job hands: " + key + " done, but its done step failed: " + e);
                        yield finish(new Result(State.FAILED, "gave up at " + key + ": done, but its done step failed: " + e));
                    }
                }
                yield finish(new Result(State.DONE, why, s.cell()));
            }
            case FAILED -> {
                if (s.lostControl()) {
                    // a reflex (or the pause, a burrow) took Baritone: a pause, resumed while within twice the time limit
                    boolean reflex = false;
                    try { reflex = hand.reflexActive(); } catch (RuntimeException e) { warn.accept("[entropybot] job hands: reflex check for " + key + ": " + e); }
                    String k = key;
                    if (reflex && timeout == NO_CLOCK) {
                        Result r = start();
                        yield r.failed() ? r : new Result(State.RUNNING, "paused by a reflex, resumed " + k + " after: " + why);
                    }
                    if (reflex && clock.getAsLong() - startedMs <= (long) (io.github.mojolowjo.entropybot.aa.brain.Tuning.need("hands.reflexResume") * timeout * 50)) {
                        Result r = start();
                        yield r.failed() ? r : new Result(State.RUNNING, "paused by a reflex, resumed " + k + " after: " + why);
                    }
                    if (retries < retriesMax()) {
                        retries++;
                        Result r = start();
                        yield r.failed() ? r : new Result(State.RUNNING, "restarted " + k + " (" + retries + "/" + retriesMax() + ") after: " + why);
                    }
                }
                String v = "";
                int[] vc = s.cell() != null ? s.cell() : verdictCell;
                try { v = vc == null ? "" : hand.verdict(action, vc); } catch (RuntimeException e) { v = "; guard verdict unknown (" + e + ")"; warn.accept("[entropybot] job hands: verdict for " + key + ": " + e); }
                yield finish(new Result(State.FAILED, "gave up at " + key + ": " + why + (v == null ? "" : v)));
            }
        };
    }

    private Result finish(Result r) {
        if (r.failed()) {
            lastFailWhy = r.why();
            lastFailCells = cells;
        }
        finished = true;
        result = r;
        onDone = null;
        return r;
    }

    private void clear() {
        key = null;
        finished = false;
        result = null;
        onDone = null;
        cells = List.of();
        buildCells = null;
        buildItems = null;
        nearItem = null;
        nearKeep = List.of();
        useCell = null;
    }

    /** 0.39.z56 item 1: the hand's last status words for the running request (the fork's own reason). */
    private volatile String lastWhy = "";

    /**
     * 0.39.z56 item 1 (run O: the craft's walk to the table said nothing for 180 s): {the request ("use -34 70 -55 for ..."),
     * the hand's last words} for the step probe; {"idle", "-"} when none runs or the hands were never made. Read only: never
     * makes the hands, never polls.
     */
    public static synchronized String[] peek() {
        JobHands h = live;
        if (h == null) return new String[]{"idle", "-"};
        synchronized (h) {
            if (h.key == null) return new String[]{"idle", "-"};
            return new String[]{h.key + (h.who.isEmpty() ? "" : " for " + h.who) + (h.finished ? " (ended)" : ""), h.finished && h.result != null ? h.result.why() : h.lastWhy};
        }
    }

    /** Once a client tick: follows a running request so its end (and onDone) is seen without the caller. */
    public synchronized void tick() {
        if (key != null && !finished) poll();
    }

    /** True while a request runs that touches cell x y z (its break cell, its clicked block or the cell beside). */
    public synchronized boolean busy(int x, int y, int z) {
        if (key == null || finished) return false;
        for (int[] q : cells) if (q[0] == x && q[1] == y && q[2] == z) return true;
        return false;
    }

    /** Ends the running request (the job ended or moved on); nothing when idle. */
    public synchronized void stop(String why) {
        if (key == null) return;
        if (!finished) safeCancel(why);
        clear();
    }

    /**
     * Review 2: a danger move takes Baritone's burrow process: the running request ends FAILED "preempted by ..."
     * (its caller reads that on its next call), never silently.
     */
    public synchronized void preempt(String why) {
        if (key == null || finished) return;
        safeCancel("preempted by " + why);
        finish(new Result(State.FAILED, "gave up at " + key + ": preempted by " + why));
    }

    /** The camera for a job that clicks by position itself: Baritone's LookBehavior target. */
    public void look(double x, double y, double z) {
        try { hand.look(x, y, z); } catch (RuntimeException e) { warn.accept("[entropybot] job hands: look at " + x + " " + y + " " + z + " failed: " + e); }
    }

    public synchronized boolean idle() { return key == null || finished; }

    /** The last failure line of a request that touched cell x y z, or null (a job's own give-up line names it). */
    public synchronized String lastFailure(int x, int y, int z) {
        for (int[] q : lastFailCells) if (q[0] == x && q[1] == y && q[2] == z) return lastFailWhy;
        return null;
    }

    private void safeCancel(String why) {
        try { hand.cancel(why); } catch (RuntimeException e) { warn.accept("[entropybot] job hands: cancel of " + key + " (" + why + ") failed: " + e); }
    }

    private static String c(int[] p) {
        return p[0] + " " + p[1] + " " + p[2];
    }
}
