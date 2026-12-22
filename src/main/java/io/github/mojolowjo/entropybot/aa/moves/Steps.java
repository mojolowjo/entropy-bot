package io.github.mojolowjo.entropybot.aa.moves;

import baritone.api.process.Reserves;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.List;

/**
 * rm-execution: the one state machine that runs an option's typed {@link Step}s. Each step starts on {@link Hands}
 * (Baritone underneath; the item actions through their own job) and is followed every tick: DONE starts the next one,
 * the last DONE ends the run DONE; a step that fails, is refused at its start or runs past its time limit ends the whole
 * run FAILED with its stage and reason, {@code "stopped at step i (<step>): <reason>"}, and {@link #failedKey()} names
 * the option's memory key for Failures. One failure path: no retry, no "try N", no step skipped after a failure.
 * Decides nothing (the option chose the steps). Pure (no game classes): JUnit runs it on fake hands. Never throws.
 * <p>0.39.z61 (design D1 J2): at every step start the reserves of the steps from here ({@link Reservations}, counted, from
 * the plan's own takes carried in {@link Routine#uses}) go to the hands' lease, and the dry run ({@link DryRun}) walks those
 * steps on the bag: a shortage re-plans the order before the step runs. Before a re-plan or a re-price the lease keeps only
 * the orders' reserves (release before repair, said in the re-plan line).
 * <p>0.39.z70 (design D2 3.1, Job A): steps are compared by {@link StepId}, never by their text; a failure parks the run only
 * when its {@link Attempt} equals the last failed one (the honest loop), and every switch logs its {@link PlanDiff}.
 * 0.39.z71 (D2 3.2, Job B): while a step runs, {@link StepMonitor} looks at its {@link StepSignals} every monitor.everyTicks:
 * a stall or "Baritone found no path" re-plans on a typed fact, a done fact seen while the hands still run completes it.
 * Loader notes: none (the fork's
 * {@code baritone.api.process.Reserves} is plain Java).
 */
public final class Steps {
    /** The start of the reason a running step is cancelled with when the plan was priced again (the planner's own cancel, no failure); one source (ScenarioDump reads it). */
    public static final String RE_PRICED = "re-priced: ";

    public enum Phase { IDLE, RUNNING, DONE, FAILED }

    /** What a step asks the game for. The real one is {@code commands/StepHands}; tests use a fake. */
    public interface Hands {
        /** Starts the step; null when it runs, else why it could not start. */
        String start(Step s);

        /** The running step now: RUNNING / DONE / FAILED with its line. */
        Car.Status status(Step s);

        /** Ends the running step (keys, goals, its job). */
        void cancel(String why);

        /**
         * one-planner: the chain for a {@link Step.Obtain} (NeedChain on the facts of the moment); {@link Routine#why}
         * says why there is none (no facts yet, no way at all).
         */
        default Routine routine(Step.Obtain p) { return new Routine(null, "no chain in these hands"); }

        /** 0.39.z30: the fact the step that just failed found changed ({@link FactChange}), taken once; null: none. */
        default FactChange.Fact lastFact() { return FactChange.take(); }

        /**
         * job-planner-stick, review round 3 (w060 04:47:25: "the caving step ... ended - STOPPED (timed out): 10.0 min
         * inside", five of five; steps.stepMaxS and cave.exploreMinutes are the same 600 s and the watch is the end that
         * fires): the fact the running step {@code s} itself says for the step watch's timeout ({@code out}: "timed out
         * after N s"), asked BEFORE its cancel so the step's own state is read (a caving's mined count). The same fact
         * its own minutes end says, so the two ends cannot disagree (rule 23 (2)). Null: the step has none, its source
         * key is the fact as before.
         */
        default FactChange.Fact timedOut(Step s, String out) { return null; }

        /** 0.39.z34: what the step needs from the bag (its own data, {@link StepNeeds#of}). */
        default StepNeeds needs(Step s) { return StepNeeds.of(s); }

        /** 0.39.z34: the bag now; null: these hands have none (nothing is checked). */
        default StepNeeds.Bag bag() { return null; }

        /**
         * deposit-kept, steps (owner's yes 2026-11-16; the simulator on these Steps: "collect cobblestone 8 skipped: 32
         * cobblestone already in the bag", the furnace then made from the -d cobblestone, 24 of 32 in the chest): the bag the
         * skip check, the dry run and a repair judge on - {@link #bag} less what it holds for the OTHER orders' deposits
         * (the planner's own bag, Goals.keptOff: one store). The step's own checks (its tool, what it made) stay on {@link #bag}.
         */
        default StepNeeds.Bag freeBag() { return bag(); }

        /**
         * 0.39.z75 (run AI 20:11:05-20:14:16: three explores "no progress 30 s ... Baritone executing", farthest 0): the facts
         * of a frozen walk or explore at the monitor's no-progress verdict - Baritone's process in control and its state, the
         * path's length and the index on it, the goal, the feet, in fluid, ticks since the last move; null: these hands
         * cannot read them. Written as a probe line behind debug.stepProbe.
         */
        default String stallFacts(Step s) { return null; }

        /**
         * job-refusal-fact (worlds run 3 w072): the breaks the guard refused since the last ask, one text per cell with its
         * count (guard.RefusedBreaks); null: none, or these hands cannot read them.
         */
        default String refusedBreaks() { return null; }

        /** 0.39.z75 review 2: the monitor ended this running explore for no progress ({@code why}); its target is held by position. */
        default void exploreFrozen(Step s, String why) {}

        /**
         * found-fast (owner 2026-11-08, run JBG-T1: ten 30 s stands, one per tree the explore found): the walks still not
         * priced are past their first-answer wait from now - the next price takes them by Baritone's estimate (ranked, not
         * priced, rule 18 as amended), as a served stand does. True: these hands did it (the planner is asked again).
         */
        default boolean pastWait() { return false; }

        /**
         * 0.39.z61 (D1 J2, replaces z38's keep list): the run's reserves to the fork's lease - what the remaining steps use up,
         * counted, and the orders' targets; Baritone places a reserved item only while the bag holds more than the reserves
         * need. Called at every step start (the whole table), with only the orders' reserves before a re-plan, empty at the
         * run's end.
         */
        default void reserve(List<Reserves.Reserve<String>> reserves) {}

        /**
         * D1 ledger (job-d1): the same table, whole, to the one store (Blackboard#reserved, rule 23), every time it is pushed.
         * The table is rebuilt from the plan each time, so the ledger cannot drift from it.
         */
        default void ledger(Reservations table) {}

        /**
         * D1 ledger (job-d1): the chain for an Obtain planned on the bag less {@code later} - the reserves of the steps after
         * it - so a sub-chain that needs a reserved item prices obtaining the shortfall, never takes a later step's count.
         */
        default Routine routine(Step.Obtain p, Reservations later) { return routine(p); }

        /**
         * 0.39.z61 (owner's ruling 1 on D1, option c): the orders' ORDER reserves - the running order's target and every
         * finished order's items (safe from pillaring, usable as ingredients); empty: none.
         */
        default List<Reserves.Reserve<String>> orderReserves() { return List.of(); }

        /**
         * 0.39.z56 item 2a (run O 22:15:20-22:17:43: "probe walk:" lines went on after the iron order stopped, 790 -> 3197):
         * the running step is no longer running - done, failed, refused at its start, cancelled, timed out, no progress,
         * re-planned or the run's end. Called on every one of those paths (more than once is fine); the hands drop what
         * follows the step (the probes' step pointers). Never changes what the step did.
         */
        default void ended(String how) {}

        /**
         * 0.39.z70 (design D2 3.1): the feet cell now ({x, y, z}), read when a step starts - the start cell of its
         * {@link Attempt}; null: not known (these hands, or no player). Rule 15: an unknown cell is never "the same place".
         */
        default int[] feet() { return null; }

        /**
         * 0.39.z78 J6b queue item 14 (run ER 07:37:48: the band leg's cell was the floorless feet's column -10 61 69): the
         * cell Baritone's searches start from - the fork's own reader (PathingBehavior#pathStart: the supporting block when
         * the feet stand off an edge) - the band leg's column; null: not known. These hands: the feet.
         */
        default int[] standStart() { return feet(); }

        /** 0.39.z70: a decision line for the log (the re-plan's plan diff); these hands may drop it (tests). */
        default void log(String line) {}

        /**
         * 0.39.z71 (design D2 3.2): what the game shows about the running step now, for {@link StepMonitor}; null: these
         * hands have no signals - the monitor is off for this run (fake hands, as before).
         */
        default StepSignals signals(Step s) { return null; }

        /** 0.39.z71: a {@code probe monitor:} line (debug.monitorProbe 1); these hands may drop it. */
        default void probe(String line) {}

        /**
         * 0.39.z76 J3-mod item 0 (run AL 21:06:51 "probe stall: process INACTIVE, goal null"; run AK 20:49:42-20:50:10: the goal
         * null 1-5 ticks after each CALC_FAILED, set again by the explore): the car (Baritone) is idle now - no goal, no process
         * in control active, no path executing, no search running - while the running step drives it; Baritone's own reason
         * ({@link #carIdleReason}). Null: the car drives, or the step does not use it now (a wait of its own, a reflex, a craft).
         * Read every tick; {@link Steps} ends the step after steps.carIdleTicks of it.
         */
        default String carIdle(Step s) { return null; }

        /**
         * job-mon (run JAI 00:46-00:52: the chop said "no face in sight" once, then 6 min of silence): what Baritone last said
         * while the step runs - the process in control, its last chat line, its running line count; null: these hands do not
         * know (the monitor's silent rule is then off, the stall rule and the outer watch stay).
         */
        default StepMonitor.Said said(Step s) { return null; }
    }

    /** 0.39.z76 J3-mod item 0: ticks the car may stand idle with no goal under a step that drives it (Tuning steps.carIdleTicks). */
    public static long carIdleTicks() { return Math.max(1, Tuning.l("steps.carIdleTicks")); }

    /**
     * 0.39.z76 J3-mod item 0: Baritone's own reason the car has no goal, from what the hands saw while the step ran:
     * {@code lastGoal} (the goal last set, null: none seen since the step started), {@code owner} (the process that held it),
     * {@code failsSince} (Baritone's CALC_FAILED events since that goal was seen), {@code lastCalc} (Baritone's last search
     * result event, null: none seen). Pure.
     */
    public static String carIdleReason(String lastGoal, String owner, long failsSince, String lastCalc) {
        String calc = lastCalc == null ? "no search result seen" : "Baritone's last search result " + lastCalc;
        if (lastGoal == null) return "the goal was never set (no Baritone process took this step; " + calc + ")";
        String who = owner == null ? "a process not seen" : owner;
        if (failsSince > 0) return who + " dropped its goal " + lastGoal + " after a failed search (" + failsSince + " CALC_FAILED since it was set) and nothing set it again";
        return who + " ended with its goal " + lastGoal + " and nothing set it again (no failed search; " + calc + ")";
    }

    /**
     * 0.39.z70 (design D2 3.1, Job A): one failed try of a step - its {@link StepId}, the key of the fact it failed on, the
     * feet cell where it started and the bag counts of what it needs (its {@link StepNeeds} consumes, counted slots and tool
     * tier, sorted; read when it failed). Two equal tries mean the planner would be asked the same question again: the run
     * parks (honest loop). Rule 15: a null cell or bag is never "the same" ({@link #sameAs}).
     */
    public record Attempt(StepId id, String factKey, List<Integer> feet, java.util.SortedMap<String, Integer> needs, List<Integer> end, String detail,
                          List<Integer> wanted, FailKind kind, String reason, long serial, boolean fresh, String answer, long askedUpTo) {
        /** The try without its end cell and detail (both not known: the start rule alone, as before job-mon). */
        public Attempt(StepId id, String factKey, List<Integer> feet, java.util.SortedMap<String, Integer> needs) { this(id, factKey, feet, needs, null, null); }

        /** The try without the todo 7 failure record (where it wanted to go, the reason class, the planner answer: not known). */
        public Attempt(StepId id, String factKey, List<Integer> feet, java.util.SortedMap<String, Integer> needs, List<Integer> end, String detail) {
            this(id, factKey, feet, needs, end, detail, null, FailKind.OTHER, null, 0, true, null, Long.MIN_VALUE);
        }

        public Attempt {
            feet = feet == null ? null : List.copyOf(feet);
            end = end == null ? null : List.copyOf(end);
            wanted = wanted == null ? null : List.copyOf(wanted);
            kind = kind == null ? FailKind.OTHER : kind;
            needs = needs == null ? null : java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(needs));
        }

        /** "x y z" of the start cell, null: not known. */
        public String startCell() {
            if (feet == null) return null;
            List<String> c = new java.util.ArrayList<>();
            for (Integer i : feet) c.add(String.valueOf(i));
            return String.join(" ", c);
        }

        /** "cobblestone 0, pickaxe tier 1" (sorted), "" when the step needs nothing, null: the bag was not readable. */
        public String needsBag() {
            if (needs == null) return null;
            List<String> p = new java.util.ArrayList<>();
            for (var e : needs.entrySet()) p.add(StepNeeds.sh(e.getKey()) + " " + e.getValue());
            return String.join(", ", p);
        }

        /**
         * The same step, the same fact, from the same cell, with the same needs in the bag; any unknown part: false. job-mon
         * (run JAJ: a caving step ended NO_BRANCH at -124 64 -32, then at -136 76 -29, and parked as "the same way"): ended
         * at the same cell too (a step that walked somewhere new is another try), and the same detail (a silent end's
         * Baritone line: another line is another way of failing). An end cell or detail known on one side only: not the same;
         * on neither side: the start rule alone.
         */
        public boolean sameAs(Attempt o) {
            return o != null && id != null && id.equals(o.id) && factKey != null && factKey.equals(o.factKey)
                    && feet != null && feet.equals(o.feet) && needs != null && needs.equals(o.needs)
                    && java.util.Objects.equals(end, o.end) && java.util.Objects.equals(detail, o.detail);
        }

        /**
         * 0.39.z76 sb4 review 2: the try without its cell - "step | fact key | needs in the bag" (a place fact: and its cell,
         * review 3) - for the order's set of tries
         * on facts it holds nothing for; null: a part not known (rule 15: never "the same").
         */
        public String tryKey() {
            if (id == null || factKey == null || needs == null) return null;
            // sb4 review 3 (coordinator): a place failure is a fact about WHERE (z67's own rule) - its try is keyed by the
            // start cell too (another cell = a new try; a cell not known: never the same, rule 15)
            if (factKey.startsWith(PLACE_FACT)) return feet == null ? null : id.text() + " | " + factKey + " | " + needsBag() + " | at " + startCell();
            // job-mon: a silent end's Baritone line is part of the try (another line is another way of failing)
            return id.text() + " | " + factKey + " | " + needsBag() + (detail == null ? "" : " | said '" + detail + "'");
        }

        /** The key prefix of FactChange.placeFailed's plain fact ("place minecraft:crafting_table"). */
        static final String PLACE_FACT = "place ";

        /**
         * todo 7 (d): this try is the SECOND honest strike after {@code first} - both ran on fresh planner answers and on two
         * different ones. The same answer twice (a kept or cached one) or a stale one (taken by rule 7) never counts: the
         * planner is asked for a fresh answer instead. 13 addendum 2 (step 0b coal 04:10:28: answer 119, asked before the first
         * failure and taken 10 ms after it, parked the order): an answer asked before {@code first} failed does not know of it
         * and never counts either. Setting steps.parkNeedsFresh 0: always counts (as before).
         */
        public boolean countsAfter(Attempt first) {
            if (Tuning.i("steps.parkNeedsFresh") == 0) return true;
            return first != null && fresh && first.fresh && serial != first.serial && !askedBefore(serial, first.askedUpTo);
        }

        /** 13 addendum 2: the planner answer {@code serial} was asked no later than {@code upTo}; one resolved at once (negative) never was. */
        static boolean askedBefore(long serial, long upTo) { return serial > 0 && serial <= upTo; }

        /** 13 addendum 2: this try with the last planner request that was out when it failed. */
        public Attempt asked(long upTo) { return new Attempt(id, factKey, feet, needs, end, detail, wanted, kind, reason, serial, fresh, answer, upTo); }

        /** todo 7 (d) review 1: this try counted as honest (its answer stale after a fresh ask), with why. */
        public Attempt honest(String why) {
            return new Attempt(id, factKey, feet, needs, end, detail, wanted, kind, reason, serial, true, (answer == null ? "answer " + serial : answer) + " (" + why + ")", askedUpTo);
        }

        /** todo 7 (a): "stood 1 2 3, wanted 4 5 6, no route, planner answer 17" for the log (parts not known are left out). */
        public String record() {
            List<String> p = new java.util.ArrayList<>();
            if (end != null) p.add("stood " + cellText(end));
            if (wanted != null) p.add("wanted " + cellText(wanted));
            p.add(kind.words());
            p.add((answer == null ? "planner answer " + serial : answer) + (fresh ? "" : " (not fresh)"));
            return String.join(", ", p);
        }

        private static String cellText(List<Integer> c) {
            List<String> t = new java.util.ArrayList<>();
            for (Integer i : c) t.add(String.valueOf(i));
            return String.join(" ", t);
        }
    }

    /**
     * todo 7 (a): the cell a failed step wanted to reach (a walk's target, a station, a dig spot, a cave), null: the step
     * names none. Pure.
     */
    public static List<Integer> wantedCell(Step s) {
        int[] c = switch (s) {
            case Step.Walk w -> new int[]{w.x(), w.y(), w.z()};
            case Step.ToStation w -> new int[]{w.x(), w.y(), w.z()};
            case Step.MineAt w -> new int[]{w.x(), w.y(), w.z()};
            case Step.ToCave w -> new int[]{w.x(), w.y(), w.z()};
            case Step.Cave w -> new int[]{w.x(), w.y(), w.z()};
            case Step.Tunnel w -> new int[]{w.x(), w.y(), w.z()};
            case Step.TakeStation w -> new int[]{w.x(), w.y(), w.z()};
            case Step.ToStrip w -> new int[]{w.x(), w.y(), w.z()};
            case Step.ToSurface w -> new int[]{w.x(), w.y(), w.z()};
            case Step.MoveAway w -> new int[]{w.x(), w.y(), w.z()};
            case null, default -> null;
        };
        return c == null ? null : List.of(c[0], c[1], c[2]);
    }

    /** The key of the tool tier in {@link Attempt#needs} ("pickaxe tier"). */
    static String tierKey(String kind) { return kind + " tier"; }

    /**
     * 0.39.z70 (pure): the bag counts of what {@code n} needs: each plain consume by its id, each counted slot (a tag, an
     * "a|b" word) as the sum of its members, the tool kind's best tier. Null: no bag (rule 15).
     */
    public static java.util.SortedMap<String, Integer> needsBag(StepNeeds n, StepNeeds.Bag bag) {
        if (bag == null) return null;
        java.util.SortedMap<String, Integer> out = new java.util.TreeMap<>();
        if (n == null) return out;
        for (String id : n.consumes().keySet()) out.put(id, bag.count(id));
        for (String w : n.tagUses().keySet()) {
            int have = 0;
            for (String m : io.github.mojolowjo.entropybot.aa.NeedChain.membersOf(w)) have += bag.count(StepNeeds.full(m));
            out.put(w, have);
        }
        if (n.hasTool()) out.put(tierKey(n.toolKind()), bag.bestTier(n.toolKind()));
        return out;
    }

    /** 0.39.z56 item 2a: tells the hands the step is over; a failure there is said in the run's words, never thrown. */
    private void ended(String how) {
        try {
            hands.ended(how);
        } catch (RuntimeException e) {
            why = why + " (the step's end could not be told to its hands: " + e + ")";
        }
    }

    /**
     * 0.39.z61: step {@code i}'s needs: its hands' declaration ({@link StepNeeds#of}) with the plan's own counts for it
     * ({@link #uses}) when the chain carried them. A failure to read them is said in the start line (null needs).
     */
    StepNeeds needsAt(int i) {
        try {
            StepNeeds n = hands.needs(steps.get(i));
            if (n == null) n = StepNeeds.NONE;
            return n.withUses(usesAt(i));
        } catch (RuntimeException e) {
            keepErr = "the needs of step " + (i + 1) + " could not be read for the reserves: " + e;   // said in the start line
            return null;
        }
    }

    /** The needs of the steps from here (the running one on), parallel to {@code steps.subList(idx, ...)}. */
    private List<StepNeeds> needsFromHere() {
        List<StepNeeds> rest = new java.util.ArrayList<>();
        for (int i = Math.max(0, idx); i < steps.size(); i++) rest.add(needsAt(i));
        return rest;
    }

    /** 0.39.z61 (D1 J2 3.4 step 1): the reserves of the steps from here plus the orders' ({@link Reservations#build}). */
    Reservations reservationsFromHere(List<StepNeeds> rest) {
        return Reservations.build(steps, Math.max(0, idx), rest, orders());
    }

    /** The orders' reserves from the hands (a failure is said in the start line: none then). */
    private List<Reserves.Reserve<String>> orders() {
        try {
            List<Reserves.Reserve<String>> o = hands.orderReserves();
            return o == null ? List.of() : o;
        } catch (RuntimeException e) {
            keepErr = "the orders' reserves could not be read: " + e;
            return List.of();
        }
    }

    /**
     * D1 ledger (job-d1): the chain reserves of the steps from {@code from} on, without the orders' (ruling 1 option c: an
     * order's items are usable as ingredients) - what an Obtain's sub-chain must leave in the bag.
     */
    Reservations laterReserves(int from) {
        List<StepNeeds> rest = new java.util.ArrayList<>();
        for (int i = Math.max(0, from); i < steps.size(); i++) rest.add(needsAt(i));
        return Reservations.build(steps, Math.max(0, from), rest, List.of());
    }

    /** What went wrong building or setting the reserves (said in the step's start line), null: nothing. */
    private String keepErr;

    /** 0.39.z61: the table pushed last (aa why; what a release lets go); NONE when nothing is reserved. */
    private Reservations table = Reservations.NONE;

    /** 0.39.z61: the last dry-run shortage (aa why), null: none at the last step start. */
    private String lastDry;

    private void pushReserve(Reservations r) {
        table = r == null ? Reservations.NONE : r;
        try {
            hands.reserve(table.list());
            hands.ledger(table);
        } catch (RuntimeException e) {
            keepErr = "the reserves could not be set: " + e;
        }
    }

    /**
     * 0.39.z61 (D1 3.4, release before repair; Round 4 #4): before the order is planned or priced again, the lease keeps only
     * the orders' reserves, so the new chain is priced without the old chain's claims. The words for the re-plan line, ""
     * when nothing of the chain was reserved.
     */
    private String release() {
        int n = table.chainCount();
        keepErr = null;
        pushReserve(Reservations.ordersOnly(table.orders()));
        String err = keepErr == null ? "" : " (" + keepErr + ")";
        return n == 0 ? err : "released " + n + " reserve" + (n == 1 ? "" : "s") + " of the old chain" + err;
    }

    /** The run ended: nothing reserved; a failure to say so is added to the end line. */
    private void endKeep() {
        ended("the run ended");                  // 0.39.z56 item 2a: every run end (done, failed, cancelled)
        keepErr = null;
        lastDry = null;
        pushReserve(Reservations.NONE);
        if (keepErr != null) why = why + " (" + keepErr + ")";
    }

    /**
     * 0.39.z61: aa why's reserve words: the table pushed at the step's start ({@link Reservations#text}) and the last dry-run
     * shortage; "nothing (no run)" when idle.
     */
    public String reservesText() {
        if (phase != Phase.RUNNING) return "nothing (no run)";
        return table.text() + (lastDry == null ? "" : " | dry run: " + lastDry);
    }

    // ---- 0.39.z61: the plan's own counts, parallel to the steps ----

    /** Per step, what the plan's simulated bag took for it (null entries: none known); kept parallel to {@link #steps}. */
    private List<java.util.Map<String, Integer>> uses = List.of();

    private java.util.Map<String, Integer> usesAt(int i) { return i >= 0 && i < uses.size() ? uses.get(i) : null; }

    /** 0.39.z77 seen 3: the plan's own counts for step {@code i} (what the chain reserves for it), null: none known. */
    public java.util.Map<String, Integer> usesOf(int i) { return usesAt(i); }

    /** {@code n} null entries (steps with no plan counts). */
    private static List<java.util.Map<String, Integer>> nulls(int n) {
        List<java.util.Map<String, Integer>> out = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) out.add(null);
        return out;
    }

    /** {@code u} sized to {@code n} steps (missing: null, too long: cut). */
    private static List<java.util.Map<String, Integer>> sized(List<java.util.Map<String, Integer>> u, int n) {
        List<java.util.Map<String, Integer>> out = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) out.add(u != null && i < u.size() ? u.get(i) : null);
        return out;
    }

    /** Steps {@code 0..at} kept, {@code r}'s steps (with its uses) put in their place from {@code at} on, then {@code tail}. */
    private void splice(int at, List<Step> parts, List<java.util.Map<String, Integer>> partUses, int tailFrom) {
        List<Step> all = new java.util.ArrayList<>(steps.subList(0, at));
        List<java.util.Map<String, Integer>> u = new java.util.ArrayList<>(sized(uses, steps.size()).subList(0, at));
        all.addAll(parts);
        u.addAll(sized(partUses, parts.size()));
        if (tailFrom < steps.size()) {
            all.addAll(steps.subList(tailFrom, steps.size()));
            u.addAll(sized(uses, steps.size()).subList(tailFrom, steps.size()));
        }
        steps = List.copyOf(all);
        uses = java.util.Collections.unmodifiableList(u);
    }

    /** Ticks between the running tool step's bag looks (Tuning job.bagCheckTicks). */
    static long bagCheckTicks() { return Math.max(1, Tuning.i("job.bagCheckTicks")); }

    /** The running step's declared needs, the tool seen at its start and that tool's uses at the last look. */
    private StepNeeds needs = StepNeeds.NONE;
    private String hadTool;
    private int hadUses = io.github.mojolowjo.entropybot.aa.brain.ToolUses.UNKNOWN;
    private long lastBagLook;
    /** The fact the last re-plan answered (aa why says it), null: none. */
    private String replanFact;

    /**
     * 0.39.z30: the order's own planner, asked again when a step fails on a changed fact: the step list from here on the
     * facts of now (the same planner call the order used), or null steps with why (no way now, or the cap).
     */
    public interface Replanner {
        Routine replan(Step failed, FactChange.Fact fact, String why);

        /**
         * 0.39.z70 (D2 3.1): the order's re-plan count and dropped sources for the park line ("re-plans this order: 2;
         * dropped: strip ..."); null: not known (the run's own count is said then).
         */
        default String orderState() { return null; }

        /** 0.39.z70: the run switched to new steps ({@code reprice}: a re-price, else a failure re-plan); the order counts it. */
        default void switched(PlanDiff d, boolean reprice) {}

        /** 0.39.z70 (owner's ruling R1 = c): the run parks on an honest loop at {@code a}; the order keeps it for one more try. */
        default void parked(Attempt a) {}

        /**
         * 0.39.z76 sb4 review 2: the order's tries on facts it does not hold as sources ({@link Attempt#tryKey}: the step, the
         * fact, the needs in the bag - not the cell, not the order of tries), kept for the order's life; null: the run keeps
         * its own set.
         */
        default java.util.Set<String> tries() { return null; }

        /** todo 7 (d): the planner answer each of the order's tries first failed on; null: the run keeps its own. */
        default java.util.Map<String, Long> triedOn() { return null; }

        /** 0.39.z77 J2: step {@code s} of the run starts now (the order says a playbook leg's start to the watcher). */
        default void started(Step s) {}

        /**
         * todo 7 (d): a step failed on an answer that cannot count as a strike (the same answer again, or one taken stale):
         * the planner's kept and taken answers are forgotten so the next re-plan is resolved fresh ({@code why} for the log).
         */
        default void wantFresh(String why) {}

        /**
         * 13 addendum 2: {@code failed} just failed. The planner remembers it - an answer asked before now that names it again
         * is not taken - and says the serial of its last request (the answers up to it do not know of this failure).
         */
        default long failedNow(Step failed) { return Long.MIN_VALUE; }

        /**
         * 0.39.z73 (design D2 3.4): the re-plan of a failed step with what was left of the run ({@code left}: the failed step
         * first, its plan counts, the bag's stacks), so the order may price a repair (gap + kept tail) against the full
         * re-plan. Default: the plain re-plan.
         */
        default Routine replan(Step failed, FactChange.Fact fact, String why, Remaining left) { return replan(failed, fact, why); }

        /**
         * 0.39.z70: {@code planner}'s answers, with {@code before} run first on every re-plan (an adapter that charges the fact);
         * 0.39.z73: both re-plan forms go to {@code planner}.
         */
        static Replanner around(Replanner planner, Before before) {
            return new Replanner() {
                @Override public Routine replan(Step failed, FactChange.Fact fact, String why) {
                    before.run(failed, fact, why);
                    return planner.replan(failed, fact, why);
                }
                @Override public Routine replan(Step failed, FactChange.Fact fact, String why, Remaining left) {
                    before.run(failed, fact, why);
                    return planner.replan(failed, fact, why, left);
                }
                @Override public String orderState() { return planner.orderState(); }
                @Override public void switched(PlanDiff d, boolean reprice) { planner.switched(d, reprice); }
                @Override public void parked(Attempt a) { planner.parked(a); }
                @Override public java.util.Set<String> tries() { return planner.tries(); }
                @Override public java.util.Map<String, Long> triedOn() { return planner.triedOn(); }
                @Override public void started(Step s) { planner.started(s); }
                @Override public void wantFresh(String why) { planner.wantFresh(why); }
                @Override public long failedNow(Step failed) { return planner.failedNow(failed); }
            };
        }

        /** What an adapter does before each re-plan (charge the fact, refresh the facts). */
        interface Before {
            void run(Step failed, FactChange.Fact fact, String why);
        }
    }

    /**
     * 0.39.z73 (D2 3.4): what was left of the run when a step failed - the steps from it on, their plan counts (parallel; null
     * entries: none), the bag's stacks (item id -> count; null: not readable).
     */
    public record Remaining(List<Step> steps, List<java.util.Map<String, Integer>> uses, java.util.Map<String, Integer> bag) {
        public Remaining {
            steps = List.copyOf(steps);
            uses = uses == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(uses));
        }
    }

    private Replanner replanner;
    /**
     * 0.39.z70 (D2 3.1, replaces z30's "the same step failed again" by the step's text): the last failed try the run
     * re-planned, cleared when a later step ends DONE (progress was made); null: none.
     */
    private Attempt lastFailed;
    /** FS fix: the whole bag (Bag.items) at the last failed try, for {@link #movedSince}; null: not listable (rule 15: counts as moved). */
    private java.util.Map<String, Integer> lastFailedBag;
    /** 0.39.z70: the running step's start cell (Hands.feet at its start), null: not known. */
    private int[] startFeet;
    /** J6b item 14: the search's start cell when the step started (Hands#standStart); null: not known. */
    private int[] bandFrom;
    /** 0.39.z70: re-plans on a failure in this run, switches (re-plans and re-prices) in this run. */
    private int replans, switches;
    /** 0.39.z70: the source facts this run re-planned on (the park line when the order says nothing). */
    private final java.util.LinkedHashSet<String> droppedHere = new java.util.LinkedHashSet<>();


    /**
     * The chain as typed steps, or null with why. 0.39.z61: {@code uses} - per step, what the plan's simulated bag took for it
     * (NeedChain.Chain#uses; empty: not known, the steps' own data counts).
     */
    public record Routine(List<Step> steps, String why, List<java.util.Map<String, Integer>> uses, Answer answer) {
        public Routine(List<Step> steps, String why) { this(steps, why, List.of()); }

        /** A routine resolved at once (no planner answer named: {@link Answer} null, a new fresh answer of its own). */
        public Routine(List<Step> steps, String why, List<java.util.Map<String, Integer>> uses) { this(steps, why, uses, null); }

        public Routine {
            uses = uses == null ? List.of() : java.util.Collections.unmodifiableList(new java.util.ArrayList<>(uses));
        }

        /** todo 7 (d): the same routine, named as the planner answer {@code a} (null: resolved at once). */
        public Routine withAnswer(Answer a) { return new Routine(steps, why, uses, a); }
    }

    /**
     * todo 7 (d) (iron game 2026-12-16 10:11:22.283-.294: the second "same way failed" came from the same stale planner
     * answer 11 ms after the first): which planner answer a routine came from - its serial (the planner worker's request
     * version; one serial per answer, a kept answer keeps its serial) and whether it was FRESH (resolved on facts that hold
     * now). An answer taken stale (rule 7, PlannerPort's take) or standing in for one is not fresh. {@code words}: how the
     * log names it. Pure.
     */
    public record Answer(long serial, boolean fresh, String words) {
        public String text() { return words == null ? "planner answer " + serial : words; }

        /** Review 2: a routine the planner served no answer for while a planner is installed - the running answer stays. */
        public static final Answer KEEP = new Answer(Long.MIN_VALUE, false, "the running answer kept");
    }

    /** At most this many expansions (a plan in a plan) per run: a routine that names itself ends FAILED, never loops. */
    static int maxExpansions() { return Tuning.i("steps.maxExpansions"); }
    private int expansions;

    /** Seconds one step may run before the run fails "timed out" (Tuning steps.stepMaxS). */
    static long stepTicks() { return (long) (20 * io.github.mojolowjo.entropybot.aa.brain.Tuning.get("steps.stepMaxS")); }

    private final Hands hands;
    private List<Step> steps = List.of();
    private int idx = -1;
    private Phase phase = Phase.IDLE;
    private String key, why = "idle", lastStatus;
    private long now, stepStart;

    public Steps(Hands hands) {
        this.hands = hands;
    }

    /** Starts {@code steps} for the option whose memory key is {@code key}; a running run is cancelled first. */
    public Phase start(String key, List<Step> steps, long tick) { return start(key, steps, tick, null); }

    /** 0.39.z30: as {@link #start(String, List, long)}, re-planned through {@code replan} when a step fails on a changed fact. */
    public Phase start(String key, List<Step> steps, long tick, Replanner replan) { return start(key, steps, null, tick, replan); }

    /** 0.39.z61: as above, with the plan's own counts per step ({@code uses}, parallel to {@code steps}; null: none known). */
    public Phase start(String key, List<Step> steps, List<java.util.Map<String, Integer>> uses, long tick, Replanner replan) {
        return start(key, steps, uses, tick, replan, null);
    }

    /** todo 7 (d): as above, the steps named as the planner answer {@code answer} (null: resolved at once, a fresh answer of its own). */
    public Phase start(String key, List<Step> steps, List<java.util.Map<String, Integer>> uses, long tick, Replanner replan, Answer answer) {
        if (phase == Phase.RUNNING) cancel("replaced by " + key);
        adopt(answer);
        runId++;                                     // 0.39.z58 review 2: a new order / chain is active (the fork's first-answer class)
        this.key = key;
        this.steps = List.copyOf(steps);
        this.uses = java.util.Collections.unmodifiableList(sized(uses, this.steps.size()));
        table = Reservations.NONE;
        lastDry = null;
        dryHold = null;
        failedStep = null;
        this.now = tick;
        idx = -1;
        lastStatus = null;
        paused = false;
        expansions = 0;
        replanner = replan;
        lastFailed = null;
        startFeet = null;
        bandFrom = null;
        standsInRow = 0;                         // 0.39.z77 round fix 2 (run BH: "stood 2, 3, 4, 5, 6 times" across orders): per run
        standCell = null;
        replans = 0;
        switches = 0;
        droppedHere.clear();
        runTries.clear();
        runTriedOn.clear();
        askedFresh.clear();
        replanFact = null;
        seenWait = null;                         // 0.39.z77 seen: an ask is the run's
        seenRan = null;
        needs = StepNeeds.NONE;
        if (this.steps.isEmpty()) {
            phase = Phase.FAILED;
            why = "stopped at step 0 (nothing): no steps to run";
            return phase;
        }
        phase = Phase.RUNNING;
        next();
        return phase;
    }

    private void next() {
        // job-refusal-fact (review): a step that ended well says the guard's refusals counted while it ran, so they are
        // said at its end and not pinned on a later failing step (rule 7: the count is kept and said)
        String refusedNow = readRefused();
        if (refusedNow != null) hands.log((idx < 0 ? "before the run's first step" : "step " + (idx + 1) + " ended") + "; " + refusedNow);
        idx++;
        if (idx >= steps.size()) {
            phase = Phase.DONE;
            why = "done" + (lastStatus == null || lastStatus.isEmpty() ? "" : " - " + lastStatus);
            endKeep();
            return;
        }
        stepStart = now;
        if (reprice()) return;                   // 0.39.z41: a walk's path landed: priced again here, before the step starts
        String bad = expand();
        if (bad != null) {
            fail(bad);
            return;
        }
        if (idx >= steps.size()) {               // an empty routine or compound: nothing left to run
            phase = Phase.DONE;
            why = "done" + (lastStatus == null || lastStatus.isEmpty() ? "" : " - " + lastStatus);
            endKeep();
            return;
        }
        if (skipAhead()) return;                 // 0.39.z73 (D2 3.4): a later suffix already possible from the bag
        Step s = steps.get(idx);
        if (s instanceof Step.AwaitPaths) STANDS.incrementAndGet();      // todo 13 (commit 1)
        monitorOn = false;                       // 0.39.z71: on again at the step's start (begin)
        FactChange.clear();
        lookNeeds(s);
        startFeet = feetNow();                   // 0.39.z70: the Attempt's start cell
        bandFrom = standNow();                   // J6b item 14: the band leg's column (the search's start cell)
        keepErr = null;
        // 0.39.z61 (D1 J2 3.4): the reserves of the steps from here, counted, to the lease; then the dry run of those steps on
        // the bag: a shortage is a bag fact that re-plans the order now, before the step runs (no order: said in the line)
        List<StepNeeds> rest = needsFromHere();
        Reservations rs = reservationsFromHere(rest);
        pushReserve(rs);
        dryHold = null;
        DryRun.Shortage dry = dryRun(rest);
        // 0.39.z62 item 3a (z61 review: the client bag can lag a tick behind a pickup): a shortage of a LATER step is looked
        // at again on the next tick before it re-plans the order; the step waits that tick (said in its line)
        if (dry != null && replanner != null) {
            dryHold = dry;
            why = stage() + ": dry run short, looking again next tick before re-planning (the bag may lag a pickup): " + dry.text();
            return;
        }
        begin(s, rs, dry);
    }

    /** 0.39.z73: the run from the failed step on, its plan counts and the bag's stacks (null: not readable). */
    private Remaining remaining() {
        java.util.Map<String, Integer> bag;
        try {
            StepNeeds.Bag b = hands.freeBag();
            bag = b == null ? null : b.items();
        } catch (RuntimeException e) {
            bag = null;                          // rule 15: the repair's dry run says "not readable", the full re-plan runs
        }
        return new Remaining(steps.subList(idx, steps.size()), sized(uses, steps.size()).subList(idx, steps.size()), bag);
    }

    // ---- 0.39.z73 (design D2 3.4, Job D): the kernel check ----

    /** The skipped steps' words for the next start line, null: none. */
    private String skipNote;

    /**
     * The kernel check at the step boundary (and before a re-plan): the latest later step whose suffix the bag already makes
     * possible, with what the skipped steps were for kept ({@link Kernels#latest}); each skipped step said. True: the run went
     * on from there (that step started, or the run ended).
     */
    private boolean skipAhead() {
        Kernels.Skip k;
        try {
            k = Kernels.latest(steps, idx, needsFromHere(), hands.freeBag());
        } catch (RuntimeException e) {
            why = stage() + ": the kernel check could not be read (no skip): " + e;
            return false;
        }
        if (k == null) return false;
        if (!k.skips()) {                        // 0.39.z73 review 2: said in the step's start line
            skipNote = "no skip check: " + k.noCheck();
            return false;
        }
        List<String> said = new java.util.ArrayList<>();
        for (int i = 0; i < k.said().size(); i++) said.add("step " + (idx + i + 1) + "/" + steps.size() + " " + k.said().get(i));
        for (String l : said) hands.log(l);
        skipNote = "skipped steps " + (idx + 1) + (k.to() - idx > 1 ? "-" + k.to() : "") + ": " + String.join("; ", k.said());
        idx = k.to() - 1;
        next();
        return true;
    }

    /**
     * 0.39.z62 item 3a: a step held one tick on a dry-run shortage: the dry run again on the bag of now; still short, the bag
     * fact re-plans the order; else the step starts.
     */
    private void dryAgain() {
        dryHold = null;
        List<StepNeeds> rest = needsFromHere();
        Reservations rs = reservationsFromHere(rest);
        pushReserve(rs);
        DryRun.Shortage dry = dryRun(rest);
        if (dry != null && replanner != null) { failOrReplan(dry.text() + " (looked again a tick later)", new FactChange.Fact(dry.key(), dry.text())); return; }
        begin(steps.get(idx), rs, dry);
    }

    /** 0.39.z62 item 3a: the shortage the running step waits one tick on, null: none. */
    private DryRun.Shortage dryHold;

    /** The step's start after the dry run: the tool check, the hands' start, the start line. */
    /** 0.39.z75: the bag's count at the step's start of each word the step gets or makes (null: not readable or none). */
    private java.util.Map<String, Integer> madeAtStart;

    /** 0.39.z75: the bag's counts of the step's words now (null: no count, or the bag cannot be listed). */
    private java.util.Map<String, Integer> madeNow(Step s) {
        java.util.Map<String, Integer> w = StepsShort.wants(s);
        if (w == null) return null;
        try {
            StepNeeds.Bag b = hands.bag();
            return StepsShort.counts(w, b == null ? null : b.items());
        } catch (RuntimeException e) {
            return null;                         // rule 15: not readable - the short fact is not said (the failure stands as it was)
        }
    }

    /**
     * 0.39.z75 (rule 7): a step that ended short of its count, with no fact of its own: the typed fact "short by N: reason"
     * in the bag slot of what it was for (StepsShort) - never a plain stop. Null: not short, or not countable.
     */
    private FactChange.Fact shortFact(Step s, String reason) {
        int[] feet;
        try {
            feet = hands.feet();
        } catch (RuntimeException e) {
            feet = null;                         // rule 15: the feet not known - the bag slot, no position held
        }
        return StepsShort.of(s, StepsShort.wants(s), madeAtStart, madeNow(s), feet, reason);
    }

    private void begin(Step s, Reservations rs, DryRun.Shortage dry) {
        madeAtStart = madeNow(s);
        if (replanner != null) {
            try {
                replanner.started(s);                // 0.39.z77 J2: a playbook leg's start is said to the watcher
            } catch (RuntimeException e) {
                why = stage() + ": the order's start note failed: " + e;
            }
        }
        String r;
        String dryNote = null;
        if (dry != null) dryNote = "dry run: " + dry.text() + " (no order behind the run: not re-planned)";
        // 0.39.z34 (S39): the step's tool must be in the bag before it starts; missing, the bag fact re-plans the order
        String lack = toolLack(s);
        if (lack != null) { failOrReplan(lack); return; }
        FactChange.Fact threw = null;
        try {
            r = hands.start(s);
        } catch (RuntimeException e) {
            threw = FactChange.threwFact(e);     // 0.39.z76 send-back 2 (rule 7): a throw is the step's fact, the order re-plans
            r = "error: " + threw.text();
        }
        if (r != null) {
            ended("refused at its start");       // 0.39.z56 item 2a: the hands may have taken the step before they refused it
            failOrReplan(r, threw);
        } else {
            why = started(idx, steps) + (needs.none() ? "" : " " + needs.text()) + (replanFact == null ? "" : " (re-planned: " + replanFact + ")") + (keepErr == null ? "" : " (" + keepErr + ")")
                    + (rs.unknown() == null ? "" : " (reserves not loaded: " + rs.unknown() + ")") + (dryNote == null ? "" : " (" + dryNote + ")")
                    + (skipNote == null ? "" : " (" + skipNote + ")");
            replanFact = null;
            skipNote = null;
            startMonitor(s);
        }
    }

    // ---- 0.39.z71 (design D2 3.2, Job B): the step monitor ----

    private final StepMonitor monitor = new StepMonitor();
    /** The monitor judges the running step (these hands give signals, the kind is not exempt). */
    private boolean monitorOn;
    private long lastLook;
    private boolean notLoadedSaid;
    private StepMonitor.Verdict lastVerdict;

    /** 0.39.z78 93fd77f5 review: the tick the outer watch first left the running step to the monitor (-1: not yet). */
    private long monitoredSince = -1;

    /**
     * 0.39.z78 run EJ (rule 23 (2); run EJ 01:34:10-01:34:20: the climb re-started on the monitor's "no progress 30 s" and
     * the brain's outer watch ended it 10 s later as "stuck 40 s", another fact, so the same failed climb counted as another
     * try): the step monitor judges the running step now ({@link StepMonitor#judged}) - its verdict is the one stall reader
     * of this step, the outer watch leaves it to it. False: no step runs, paused, the monitor is off for this step (an
     * exempt kind, no signals) or its last look did not judge (not loaded, the step's own clock): the outer watch reads it.
     * <p>93fd77f5 review (the bound): a judged step's bests can keep moving with no real progress - a break begun on a new
     * cell is a new best (StepMonitor#stage, a best per cell), so the stall verdict may never come. The hand-off holds at
     * most monitor.stallS from the first one for this step; past that the watch ends the step as before (its fact).
     * Called by the watch when it fires (it starts the bound).
     */
    /**
     * Worlds run 1 (cloud testers 2026-11-22, w097, w099 and more: "stuck 40 s at stand while paths compute (up to 30 s)",
     * then "the same way failed twice", every order stopped within a minute): the running step is the stand that waits
     * for background path prices. It has its own bound (pathCost.firstAnswerWaitS, counted on the wall clock: the
     * searches are real compute) and stands still on purpose, so the brain's no-move watch does not judge it - at a
     * raised tick rate that watch's 40 game seconds pass in 4 wall seconds, before any search can answer.
     */
    public boolean standsOnItsOwnBound() {
        return phase == Phase.RUNNING && !paused && idx >= 0 && idx < steps.size() && steps.get(idx) instanceof Step.AwaitPaths;
    }

    public boolean monitorJudges() {
        if (!(phase == Phase.RUNNING && !paused && idx >= 0 && idx < steps.size() && monitorOn && monitor.judged())) return false;
        if (monitoredSince < 0) monitoredSince = now;
        return now - monitoredSince < StepMonitor.stallTicks();
    }

    /** The step started (or started again): the monitor's bests from its signals now; no signals: off for this step. */
    private void startMonitor(Step s) {
        monitoredSince = -1;                     // 93fd77f5 review: the hand-off's bound starts again with the step
        endDetail = null;                        // job-mon: a silent end's line belongs to its own step
        StepSignals sig = signalsNow(s);
        monitorOn = sig != null && StepMonitor.kind(s) != StepMonitor.Kind.EXEMPT;
        monitor.begin(s, sig, now);
        lastLook = now;
        notLoadedSaid = false;
        lastVerdict = null;
        carIdleSince = -1;                       // 0.39.z76 J3-mod item 0: the idle car's clock starts again with the step
    }

    // ---- 0.39.z76 J3-mod item 0: the car has no goal ----

    /** The tick the car was first seen idle with no goal under the running step (-1: it drives, or not judged). */
    private long carIdleSince = -1;

    /**
     * 0.39.z76 J3-mod item 0 (run AL 21:06:51, run AK 20:49:42-20:50:10): a step that drives the car (not a craft, a smelt or
     * a kind the monitor never judges) whose hands report the car idle with no goal ({@link Hands#carIdle}) for
     * steps.carIdleTicks in a row ends at once with Baritone's own reason - not after the monitor's monitor.stallS - and
     * re-plans on the step's fact (its source key, else its StepId), as the monitor's REPLAN does. A car between two paths
     * (1-2 ticks, the explore's goal set again) is no end. True: the step ended.
     */
    private boolean carIdleEnds(Step s) {
        StepMonitor.Kind k = StepMonitor.kind(s);
        if (k == StepMonitor.Kind.EXEMPT || k == StepMonitor.Kind.ITEM_JOB) { carIdleSince = -1; return false; }
        String idle;
        try {
            idle = hands.carIdle(s);
        } catch (RuntimeException e) {
            why = stage() + ": the car's state could not be read: " + e;     // rule 15: not known is no idle car
            carIdleSince = -1;
            return false;
        }
        if (idle == null) { carIdleSince = -1; return false; }
        if (carIdleSince < 0) carIdleSince = now;
        long t = now - carIdleSince;
        if (t < carIdleTicks()) return false;
        String reason = "the car has no goal: Baritone idle with no goal for " + t + " ticks (steps.carIdleTicks " + carIdleTicks() + "): " + idle;
        hands.log(stage() + ": " + reason);
        carIdleSince = -1;
        safeCancel(reason);
        String src = io.github.mojolowjo.entropybot.aa.NeedChain.sourceKey(s);
        int[] at = feetNow();
        if (s instanceof Step.Explore && at != null && at.length >= 3)       // z76 send-back 2: the frozen explore held by position; structural: x y z
            src = io.github.mojolowjo.entropybot.aa.NeedChain.exploreFrozenKey(at);
        FactChange.Fact f = src != null ? FactChange.noProgress(src, reason + " at " + s.text())
                : new FactChange.Fact("step " + StepId.of(s).text(), reason + " at " + s.text());
        failOrReplan(reason, f);
        return true;
    }

    private StepSignals signalsNow(Step s) {
        try {
            return hands.signals(s);
        } catch (RuntimeException e) {
            return StepSignals.notLoaded("the signals could not be read: " + e);    // rule 15: said as not loaded, never a stall
        }
    }

    /**
     * One look of the monitor (every monitor.everyTicks while the step runs): CONTINUE - nothing (a not-loaded reason said
     * once per step); COMPLETE - the hands are cancelled and the next step starts; REPLAN - the hands are cancelled and the
     * typed fact goes to {@link #failOrReplan} (the honest-loop Attempt rule applies). Each REPLAN / COMPLETE is logged.
     */
    private void monitorLook(Step s) {
        lastLook = now;
        StepSignals sig = signalsNow(s);
        if (sig == null) sig = StepSignals.notLoaded("these hands gave no signals this look");
        try {
            monitor.said(hands.said(s), now);    // job-mon: Baritone's last line for the silent rule
        } catch (RuntimeException e) {
            monitor.said(null, now);             // rule 15: not known, the silent rule is off this look (said)
            why = stage() + ": Baritone's last line could not be read: " + e;
        }
        StepMonitor.Look l = monitor.look(sig, now);
        if (Tuning.get("debug.monitorProbe") >= 1 && (l.v() != lastVerdict || monitor.stalled() || !sig.loaded())) {
            try {
                hands.probe(monitor.probeLine(now, sig, l));
            } catch (RuntimeException e) {
                why = stage() + ": the monitor probe line could not be written: " + e;
            }
        }
        lastVerdict = l.v();
        switch (l.v()) {
            case CONTINUE -> {
                if (!sig.loaded() && !notLoadedSaid) {
                    notLoadedSaid = true;
                    hands.log(stage() + ": monitor: " + l.reason());
                }
            }
            case COMPLETE -> {
                hands.log(stage() + ": " + l.reason());
                safeCancel(l.reason());
                if (lastFailed != null && movedSince(lastFailed)) lastFailed = null;   // a step ended done (0.39.z70: progress was made; FS fix: not when done in place)
                lastStatus = l.reason();
                next();
            }
            case REPLAN -> {
                hands.log(stage() + ": monitor: " + l.reason());
                if (Tuning.get("debug.stepProbe") >= 1 && (s instanceof Step.Explore || s instanceof Step.Walk || s instanceof Step.ToStation
                        || s instanceof Step.ToStrip || s instanceof Step.ToBand || s instanceof Step.ToSurface)) {
                    try {                                // 0.39.z75: the frozen walk's facts, one line
                        String f = hands.stallFacts(s);
                        hands.probe("probe stall: " + stage() + " | " + (f == null ? "no stall facts in these hands" : f));
                    } catch (RuntimeException e) {
                        why = stage() + ": the stall facts could not be read: " + e;
                    }
                }
                if (s instanceof Step.Explore && l.reason() != null && l.reason().startsWith("no progress")) {
                    try {
                        hands.exploreFrozen(s, l.reason());
                    } catch (RuntimeException e) {
                        why = stage() + ": the frozen explore's target could not be held: " + e;
                    }
                }
                safeCancel("monitor: " + l.reason());
                endDetail = monitor.silentLine();     // job-mon: a silent end's try carries Baritone's last line
                // stop-wake item 4 (cloud tester run 10: "cut 7 at -262 70 -109: no progress 30 s ... farthest 0 from the
                // start", repaired with another tree 87 times from the same hole): the feet never left the cell - that is
                // the cell's fact, not the source's
                FactChange.Fact cell = cellFact(s, l.reason(), monitor.farthest(), startFeet);
                failOrReplan(l.reason(), cell != null ? cell : l.fact());
            }
        }
    }

    /**
     * 0.39.z61: the dry run of the steps from here on the bag now; null: no shortage, or these hands list no bag. 0.39.z62
     * item 3: the running step itself is left to its own checks (DryRun.look judgeFirst false); {@link #lastDry} holds the
     * shortage or where the walk stopped / what it skipped (aa why).
     */
    private DryRun.Shortage dryRun(List<StepNeeds> rest) {
        java.util.Map<String, Integer> items;
        try {
            StepNeeds.Bag bag = hands.freeBag();
            items = bag == null ? null : bag.items();
        } catch (RuntimeException e) {
            keepErr = (keepErr == null ? "" : keepErr + "; ") + "the dry run could not read the bag: " + e;
            lastDry = "not checked: the bag could not be read";
            return null;
        }
        DryRun.Outcome o = DryRun.look(steps, idx, rest, items, false);
        lastDry = o.shortage() != null ? o.shortage().text() : o.note();
        return o.shortage();
    }

    /** The step's declared needs and the tool the bag holds for it now (a failure to read them is said in the needs). */
    private void lookNeeds(Step s) {
        hadTool = null;
        hadUses = io.github.mojolowjo.entropybot.aa.brain.ToolUses.UNKNOWN;
        lastBagLook = now;
        try {
            needs = hands.needs(s);
            if (needs == null) needs = StepNeeds.NONE;
            needs = needs.withUses(usesAt(idx));             // 0.39.z61: the plan's own counts for this step
            StepNeeds.Bag bag = hands.bag();
            if (bag != null && needs.hasTool() && bag.bestTier(needs.toolKind()) >= needs.minTier()) {
                hadTool = bag.bestTool(needs.toolKind());
                if (hadTool != null) hadUses = bag.usesLeft(hadTool);
            }
        } catch (RuntimeException e) {
            needs = new StepNeeds(null, 0, java.util.Map.of(), "the needs could not be read: " + e);
        }
    }

    /** The running step's tool missing from the bag now (the fact's words), null: there or nothing to check. */
    private String toolLack(Step s) {
        StepNeeds.Bag bag;
        try {
            bag = hands.bag();
            if (bag == null || !needs.hasTool()) return null;
            String m = needs.toolMissing(bag, Step.verb(s), hadTool, hadUses);
            if (m == null) {
                String best = bag.bestTool(needs.toolKind());
                if (best != null) { hadTool = best; hadUses = bag.usesLeft(best); }
            }
            return m;
        } catch (RuntimeException e) {
            why = stage() + ": the bag could not be read: " + e;   // said, the step goes on unchecked this look
            return null;
        }
    }

    private String toolLackAt(Step s) {
        lastBagLook = now;
        return toolLack(s);
    }

    /** 0.39.z41: a new price waiting for the next step boundary (a walk's path landed), null: none. */
    private FactChange.Fact priceAsk;

    /**
     * 0.39.z41 (owner 2026-10-23): a walk's complete path landed while this run runs: the order is priced again at the next
     * step's start (a running step is never cut). No replanner: nothing to price, said nowhere (no order behind the run).
     */
    public void repriceAtNextStep(FactChange.Fact f) {
        if (phase != Phase.RUNNING || replanner == null || f == null) return;
        // 0.39.z77 seen: a seen source's ask is a price too - a landed path never overwrites one waiting; a landed path while
        // the seen source's walk waited on its price asks the seen fact again (its walk may be priced now)
        if (!FactChange.isSeen(f) && FactChange.isSeen(priceAsk)) return;
        priceAsk = !FactChange.isSeen(f) && seenWait != null && f.key().equals(FactChange.PRICE + "walk") ? seenWait : f;
    }

    /**
     * todo 13 (design D2, planner.oneDoor; six 06b games: 620 re-prices of the running order on a walk price landing): a
     * landed walk price opens the door only while the running step is the stand that waits for it, or while a seen source's
     * re-price waits on its walk's price (seenWait). Any other landing is held: the price is read at the next step's own
     * re-price. Counted as "walk price landed: held". Setting 0: every landing re-prices at the next step, as before.
     */
    public void walkPriceLanded(FactChange.Fact f) {
        if (oneDoor() && !standsOnItsOwnBound() && seenWait == null) {
            if (phase == Phase.RUNNING && replanner != null) DOOR.merge("walk price landed: held", 1, Integer::sum);
            return;
        }
        repriceAtNextStep(f);
    }

    /** todo 13: planner.oneDoor (D1, D2). */
    public static boolean oneDoor() {
        // review (Sonnet 1, finding 6): the door is one with the take rule - planner.takeIfWorks 0 restores 06b whatever this says
        return io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.oneDoor") != 0 && io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.takeIfWorks") != 0;
    }

    /** 0.39.z77 seen: the seen fact whose re-price waited on its walk's price ({@link FactChange#SEEN_WAITS}), null: none. */
    private FactChange.Fact seenWait;

    /** 0.39.z77 seen 2: the last seen fact whose re-price ran (the replanner answered), null: none in this run. */
    private FactChange.Fact seenRan;

    /** 0.39.z77 seen 2: the re-price of this very seen fact ran (by identity). */
    public boolean seenRan(FactChange.Fact f) { return f != null && f == seenRan; }

    /** 0.39.z77 seen 2: this very seen fact still waits here - for the next step or tick, or for its walk's landing. */
    public boolean seenAsking(FactChange.Fact f) { return f != null && (f == priceAsk || f == seenWait); }

    /**
     * 0.39.z77 seen (owner 2026-10-26: the trigger is the fact itself; runs BZ/CC: walk, up, explore and strip steps passed
     * 12 veins): the running steps a seen source re-prices where they run - the ones that move the bot past ore (walks, the
     * strip, explores, the stand). A collect or a mine digs ore already; a craft, smelt or place is short: those wait for the
     * step boundary, as any price.
     */
    static boolean seenRepricesRunning(Step s) {
        return s instanceof Step.Walk || s instanceof Step.ToStation || s instanceof Step.ToSurface || s instanceof Step.ToStrip
                || s instanceof Step.ToBand || s instanceof Step.Climb || s instanceof Step.Strip || s instanceof Step.Explore
                || s instanceof Step.FindCave || s instanceof Step.AwaitPaths;
    }

    /**
     * todo 6 (design 06 B.6, planner.offers): the running plan is committed - a seen source is an offer for the step's end
     * when the step moves the bot to a place (a walk, to a station, up, to the strip or band, a climb, the strip): only a
     * failed step or the death line cuts it. The steps whose end IS a find (an explore, the cave find, the stand) are still
     * priced where they run: the found source is their own done test. 0: as before (seenRepricesRunning).
     */
    static boolean seenWaitsForStepEnd(Step s) {
        return io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.offers") != 0
                && (s instanceof Step.Walk || s instanceof Step.ToStation || s instanceof Step.ToSurface || s instanceof Step.ToStrip
                || s instanceof Step.ToBand || s instanceof Step.Climb || s instanceof Step.Strip);
    }

    /**
     * The re-price at a step boundary: the order's planner on the facts of now; other steps than the ones left switch the
     * run (said in the step's start line, "re-priced: ... - switched"); the same steps, or no way now, keep the run as it is.
     * True: the steps were switched and the new step started.
     */
    private boolean reprice() { return reprice(false); }

    /**
     * {@code running}: 0.39.z46 (runs E-G: "explore 5 while paths compute" ended and restarted within 0-2 s on every path
     * answer) - the running explore-while-paths step is priced again on the answer where it runs; it is cancelled only when
     * the order's pick changed (other steps from here), else it runs on to its minutes. 0.39.z76 send-back 3 (rule 22): that
     * step is now the standing {@link Step.AwaitPaths} (and an explore until a source, z75).
     */
    private boolean reprice(boolean running) {
        FactChange.Fact f = priceAsk;
        priceAsk = null;
        if (f == null || replanner == null) return false;
        Step at = steps.get(idx);
        Reservations held = table;
        String released = release();             // 0.39.z61: the new price sees the bag without the old chain's claims
        Routine r;
        try {
            r = replanner.replan(at, f, f.text());
        } catch (RuntimeException e) {
            pushReserve(held);
            why = stage() + ": the re-price failed: " + e + " (the run goes on as planned)";
            return false;
        }
        // 0.39.z77 seen: an answer that waits on the seen source's walk keeps the fact for the next landed path; any other
        // answer (a price, kept or switched) ends that ask
        if (FactChange.isSeen(f)) {
            seenWait = r != null && (r.steps() == null ? r.why() != null && r.why().startsWith(FactChange.SEEN_WAITS) : waitsOnPaths(r.steps())) ? f : null;
            seenRan = f;                         // 0.39.z77 seen 2: its re-price ran (the asker marks its veins asked)
        }
        List<Step> left = steps.subList(idx, steps.size());
        // 0.39.z77 stand (run CS 19:33:43.8-19:34:08: the descent walk's answer landed "unreachable", 0 walks computing, and the
        // stand stood out its 30 s; ~24 s lost per order, five orders): the answer the stand waits for has landed when the
        // order's price no longer stands on a walk (no way now, kept, met - anything but a stand or a seen source still
        // waiting on its walk). The stand ends then, as at its wait's end: a price fact, the order priced again (failOrReplan)
        // 2026-11-03 (runs JU, JV, JW, JAB): an answer whose reason is a walk still computing keeps the stand standing (StandWait.stillComputing)
        if (running && at instanceof Step.AwaitPaths && r != null && (r.steps() == null || r.steps().isEmpty())
                && !(r.why() != null && r.why().startsWith(FactChange.SEEN_WAITS)) && !StandWait.stillComputing(r.why())) {
            door(f, "stand ended");
            pushReserve(held);                   // the stand's end re-plan releases the table itself
            String landed = StandWait.landedWords(f.text(), r.why());
            safeCancel(landed);
            hands.log(at.text() + ": " + landed);
            failOrReplan(landed, FactChange.priced(landed));
            return true;
        }
        // 0.39.z70 (D2 3.1, design 1.8): the same steps by identity (a record's array field compares by reference)
        if (r == null || r.steps() == null || r.steps().isEmpty() || StepId.same(r.steps(), left)) {
            door(f, "kept");
            pushReserve(held);                   // the run goes on as planned: its table back
            if (r != null && r.steps() == null && r.why() != null && !running) why = stage() + ": " + r.why();
            return false;
        }
        // 0.39.z48 (S66): a running step is never cut for another way; the one step whose end IS the paths' answer - the
        // explore while paths compute, z76 the standing step - ends only for a priced way (a new pick that waits on paths again runs on as it is)
        // FH fix (run FH 17:46:00-17:50:45, rule 22): except an until-explore whose FOUND source's walk is not priced yet - a
        // side walk never lands "known" from a moving bot (the fork prices from the feet; the explore leaves every landed
        // start), so the explore takes the planner's stand; the stand's end re-plans with the landed price (StandWait)
        boolean standsForFound = running && FactChange.isFound(f) && at instanceof Step.Explore ex && ex.until() != null && waitsOnPaths(r.steps());
        // found-fast (owner 2026-11-08; run JBG-T1 12:16-12:35: the explore for oak_log found a tree, stood up to 30 s for its
        // walk's price, cut it, explored again - ten times, 16 logs never done): a source the explore FOUND is taken at once
        // on Baritone's estimate - the walks not priced yet are past their wait (hands.pastWait) and the planner is asked
        // again; the stand stays only when the hands cannot do that, or the new answer still stands (another reason)
        String foundFast = null;
        if (standsForFound && hands.pastWait()) {
            Routine again;
            try {
                again = replanner.replan(at, f, f.text());
            } catch (RuntimeException e) {
                again = null;
            }
            if (again != null && again.steps() != null && !again.steps().isEmpty() && !waitsOnPaths(again.steps())) {
                r = again;
                standsForFound = false;
                foundFast = " - taken at once on Baritone's estimate (ranked, not priced; no stand for its price)";
                if (StepId.same(r.steps(), left)) { door(f, "kept"); pushReserve(held); return false; }
            }
        }
        if (running && waitsOnPaths(r.steps()) && !standsForFound) { door(f, "kept"); pushReserve(held); return false; }
        if (running) safeCancel(RE_PRICED + f.text() + (standsForFound ? " - standing for its walk's price (rule 22)" : foundFast != null ? foundFast : " - the pick changed"));
        String diff = planDiff(left, r.steps(), true);
        splice(idx, r.steps(), r.uses(), steps.size());
        adopt(r.answer());                       // todo 7 (d): the steps from here run on this answer
        replanFact = RE_PRICED + f.text() + (foundFast != null ? foundFast : "") + " - switched to " + r.steps().get(0).text() + " first" + (released.isEmpty() ? "" : "; " + released) + "; " + diff;
        // todo 6 (design 06 B.5): every taken offer said with where it was taken (the grep: mid-step only for a step whose end is the find)
        hands.log(OFFER_TAKEN + (running ? "where " + at.text() + " runs (its end is this answer: " + at.getClass().getSimpleName() + ")" : "at a step end, before " + at.text())
                + ": " + r.steps().get(0).text() + " first (" + f.text() + ")");
        door(f, "took the offer");
        idx--;
        next();
        return true;
    }

    /**
     * todo 13 (commit 1, design D4): the door's counts - each look at the running plan by its cause (a walk price landed, a
     * planner answer landed, a source found or seen, a step failed) and what it did; the stands and the seconds stood (the
     * game ticks a {@link Step.AwaitPaths} step ran). Read by the planner's counts line; cleared with it (a new world).
     */
    public static final java.util.Map<String, Integer> DOOR = new java.util.concurrent.ConcurrentHashMap<>();
    public static final java.util.concurrent.atomic.AtomicLong STOOD_TICKS = new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicInteger STANDS = new java.util.concurrent.atomic.AtomicInteger();

    /** Off Baritone, step 0: who drove each kind of step, in seconds (StepRun counts; read by the planner's counts line). */
    public static final DriveCount DRIVEN = new DriveCount();

    /** todo 13: where the door's lines go (AaRuntime: the log; tests: nowhere, so the step logs they pin stay as they are). */
    public static volatile java.util.function.Consumer<String> DOOR_LOG = l -> {};

    /** The cause words of a re-price fact (the door's line and count). Pure. */
    public static String doorCause(FactChange.Fact f) {
        if (f == null) return "none";
        if (FactChange.isSeen(f)) return "seen";
        if (FactChange.isFound(f)) return "found";
        if (f.key().equals(FactChange.PRICE + "walk")) return f.text() != null && f.text().contains("planner's answer") ? "answer landed" : "walk price landed";
        return "other";
    }

    private void door(FactChange.Fact f, String outcome) { door(doorCause(f), outcome, f == null ? "" : f.text()); }

    private void door(String cause, String outcome, String text) {
        DOOR.merge(cause, 1, Integer::sum);
        DOOR_LOG.accept("door: " + cause + " -> " + outcome + (text == null || text.isEmpty() ? "" : " (" + text + ")"));
    }

    /** todo 13: the door's counts in words (the "planner counts:" line). */
    public static String doorCounts() {
        return "door by cause " + new java.util.TreeMap<>(DOOR) + ", stood: " + STANDS.get() + " stands, "
                + Math.round(STOOD_TICKS.get() / (double) io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS) + " s, " + DRIVEN.words();
    }

    /** todo 6: the start of the line said for each offer taken (a switch of the running steps by a re-price). */
    public static final String OFFER_TAKEN = "offer taken ";

    /** 0.39.z48: the steps stand while the chain's paths compute (the pick still waits on a walk's price; z76: Step.AwaitPaths). */
    public static boolean waitsOnPaths(List<Step> s) {
        for (Step x : s) if (x instanceof Step.AwaitPaths) return true;
        return false;
    }

    /**
     * 0.39.z58 item 1 (D3 pricing queue; run Q 02:29:32: the crafting walks' searches queued behind re-searches): the walk of
     * the step that runs now or runs next - the first {@link Step.Walk} or {@link Step.ToStrip} from {@code idx} on, as x y z
     * (the cell its price and its walk use); null when none is left or nothing runs (idx < 0). The fork's queue gives that
     * goal's search the first slot; which way wins stays the scorer's (rule 1).
     */
    /**
     * 0.39.z58 review 2: one number per {@link #start} - each run started (an order's chain, the next order in a list, an
     * order planned again from scratch, aa on with kept goals) is a new one; the mod tells the fork orderStarted on a change.
     */
    private long runId;

    public long runId() { return runId; }

    /** The walk the run does or does next: its cell and how it ends there (a dig down: its level). */
    public record Ahead(int[] cell, io.github.mojolowjo.entropybot.aa.PathPrice.End end) {}

    /**
     * The running ToBand step's level - the band's nearest Y from where the step started (as StepHands computes it) - else {@link #walkAhead}'s stand-by walk. Null: none.
     */
    public Ahead ahead() {
        if (phase != Phase.RUNNING || idx < 0 || idx >= steps.size()) return null;
        // J6b item 14: the band leg's column is the search's start cell (StepHands.toBand reads the same), the step's start
        int[] from = bandFrom != null ? bandFrom : startFeet;
        if (steps.get(idx) instanceof Step.ToBand t && from != null && from.length >= 3            // structural: x y z
                && (from[1] < t.minY() || from[1] > t.maxY()))
            return new Ahead(new int[]{from[0], t.target(from[1]), from[2]}, io.github.mojolowjo.entropybot.aa.PathPrice.End.LEVEL);
        int[] w = walkAhead(steps, idx);
        return w == null ? null : new Ahead(w, steps.get(aheadIdx(steps, idx)) instanceof Step.ToSurface ? io.github.mojolowjo.entropybot.aa.PathPrice.End.INTO : io.github.mojolowjo.entropybot.aa.PathPrice.End.BESIDE);
    }

    public static int[] walkAhead(List<? extends Step> steps, int idx) {
        int i = aheadIdx(steps, idx);
        if (i < 0) return null;
        return switch (steps.get(i)) {
            case Step.Walk w -> new int[]{w.x(), w.y(), w.z()};
            case Step.ToStation w -> new int[]{w.x(), w.y(), w.z()};     // 0.39.z65 item 1
            case Step.ToSurface w -> new int[]{w.x(), w.y(), w.z()};     // 0.39.z68
            case Step.ToStrip t -> new int[]{t.x(), t.y(), t.z()};
            default -> null;
        };
    }

    /** The index of the first walk step from {@code idx} on; -1: none. */
    private static int aheadIdx(List<? extends Step> steps, int idx) {
        if (steps == null || idx < 0) return -1;
        for (int i = idx; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (s instanceof Step.Walk || s instanceof Step.ToStation || s instanceof Step.ToSurface || s instanceof Step.ToStrip) return i;
        }
        return -1;
    }

    /** The fact the last re-plan answered, until the next step's start line said it; null: none. */
    public String replanFact() { return replanFact; }

    /** The running step's declared needs ({@link StepNeeds#NONE} when idle). */
    public StepNeeds needs() { return phase == Phase.RUNNING ? needs : StepNeeds.NONE; }

    /** job-refusal-fact: {@code f} with the guard's refused breaks of its step added to its text (same key); null stays null. Pure. */
    public static FactChange.Fact withRefused(FactChange.Fact f, String refused) {
        if (f == null || refused == null || f.text() != null && f.text().contains(refused)) return f;
        return new FactChange.Fact(f.key(), (f.text() == null ? "" : f.text() + "; ") + refused, f.stallKey());   // the stall cell kept (review 4)
    }

    /** job-refusal-fact: the guard's refused breaks counted since the last ask (null: none); a failed read says so (rule 7). */
    private String readRefused() {
        try {
            return hands.refusedBreaks();
        } catch (RuntimeException e) {
            return "the guard's refused breaks could not be read: " + e;
        }
    }

    /**
     * 0.39.z30 (owner 2026-10-23): a step that failed on a changed fact (its hands say which, typed) asks the run's
     * {@link Replanner} for the steps from here on the facts of now and goes on with them; no fact, no replanner or no way
     * now: the run ends FAILED with the reason. 0.39.z70 (D2 3.1): a try equal to the last failed one ({@link Attempt}) parks
     * the run with the honest-loop words instead.
     */
    private void failOrReplan(String reason) { failOrReplan(reason, null); }

    /** {@code known}: the fact the run itself found (a source step's timeout), null: the hands say it. */
    private void failOrReplan(String reason, FactChange.Fact known) {
        // merge review 2026-11-23: the monitor's plain stall fact of a walk ("step goto ...") is no fact of the walk's own -
        // it goes the way of a walk that ended with none (the source it led to, else its target cell held)
        FactChange.Fact fact = walkStall(steps, idx, reason, known, startFeet, known == null ? null : feetNow());
        if (fact == null) try {
            fact = hands.lastFact();
        } catch (RuntimeException e) {
            fact = null;
            reason = reason + " (its changed fact could not be read: " + e + ")";
        }
        // 0.39.z34 (S39): a step that ends short is checked against its declared needs: a tool gone is the cause (it wins
        // over the hands' own fact, e.g. a mine that stopped with 0 got); an item it uses up short is one when the hands had none
        if (idx >= 0 && idx < steps.size()) {
            Step s = steps.get(idx);
            String tool = toolLack(s);
            if (tool != null) {
                fact = new FactChange.Fact("bag " + needs.toolKey(), tool);
                if (!reason.contains(tool)) reason = tool + " (" + reason.replaceFirst("^error: ", "") + ")";
            } else if (fact == null) {
                String item;
                try {
                    item = needs.itemShort(hands.bag(), Step.verb(s));
                } catch (RuntimeException e) {
                    item = null;
                    reason = reason + " (the bag could not be read: " + e + ")";
                }
                if (item != null) {
                    fact = new FactChange.Fact("bag " + item.substring(0, item.indexOf(':')), item);
                    reason = reason + " (" + item + ")";
                }
            }
            if (fact == null) fact = shortFact(s, reason);       // 0.39.z75: a step that ended short of its count
            if (fact == null) fact = digFact(steps, idx, reason);     // tester runs 10, 11: a cover dig's end is its spot's fact
            // 0.39.z77 walk: a walk that led to a named source is that source's fact (z65) over its own short end
            if (fact == null || FactChange.isWalkShort(fact)) {
                FactChange.Fact lead = walkLeads(steps, idx, reason, startFeet, feetNow());
                if (lead != null) fact = lead;
            }
            if (fact == null) fact = walkTargetFact(steps, idx, reason);     // job-walkend: no walk end stops the order
        }
        // job-refusal-fact (worlds run 3 w072: six steps in a row ended "no progress" while the guard refused the rail at the
        // feet 8,115 times, no fact naming it): the refused breaks counted during this step are said here and carried by
        // the end's fact, so the held fact says why (a refusal that holds in every context is priced by breakMultiplier)
        String refusedNow = readRefused();
        if (refusedNow != null) {
            reason = reason + "; " + refusedNow;
            fact = withRefused(fact, refusedNow);
        }
        if (fact == null || replanner == null || idx < 0 || idx >= steps.size()) { fail(reason); return; }
        door("step failed", "new plan", reason == null ? "" : reason);   // todo 13 (D4)
        Step failed = steps.get(idx);
        String clean = reason.replaceFirst("^error: ", "");
        failReason = clean;
        approachMark = null;
        // todo 7 (c) (coal game 2026-12-16: 149 veins dropped on the first walk that ended near them): patch first. A walk's
        // FIRST failure towards a source keeps the source - the order re-plans from the feet of now (rung 1 the repair, rung 2
        // another approach); only its next walk failure there in this order drops it (rung 3). Setting steps.patchFirst 0: off.
        fact = patchFirst(failed, fact, clean);
        // 0.39.z73 (D2 3.4): before the planner is asked, the kernel check - what the failed step was for may be in the bag now
        String before = why;
        if (skipAhead()) {
            hands.log("step " + (failed == null ? "?" : failed.text()) + " failed (" + clean + "), but a later step is possible from the bag: skipped ahead");
            return;
        }
        why = before;
        // 0.39.z77 walk (run BT 13:14:32): a walk that ended short is a re-plan from the feet of now; the same target short
        // again at the same feet in this order (its try seen before: the order's tries, below) holds that target for the
        // order (a source fact, Goals' per-position hold) - the next way runs, never the honest park on a walk
        if (FactChange.isWalkShort(fact) && failed instanceof Step.Walk w) {
            String seen = attempt(failed, fact.key()).tryKey();
            if (seen != null && orderTries().contains(seen)) {
                fact = FactChange.walkHeld(new int[]{w.x(), w.y(), w.z()}, fact);
                hands.log("step " + failed.text() + ": " + fact.text());
            }
        }
        // 0.39.z70 (D2 3.1, run M P1 / run N P3): park only when this try equals the last failed one - the same step, the same
        // fact, from the same cell, with the same needs in the bag: the planner's inputs are the same, a re-plan would loop.
        // Rule 15: an unknown cell or bag is not "the same".
        Attempt now = attempt(failed, fact.key());
        // 0.39.z77 J2 E0 (run AZ 05:13:31, S1 chestplate: "the same try failed again in this order (stand while paths compute)"):
        // a price fact - the standing step's wait over (StandWait), a landed path - is a re-price, never a try: no park and
        // no try counted on it (the walks then go by Baritone's estimate or drop "no estimate", NeedChain.walked)
        // job-dig2 (run JAU 05:38:44: two not-known dig ends parked the order): a NOT KNOWN end (rule 15) is no failure -
        // it re-plans, and never counts toward "the same way failed twice" nor the order's tries
        boolean reprice = fact.price() || fact.notKnown();
        if (fact.notKnown()) hands.log("step " + failed.text() + " ended not known (" + fact.text() + "): re-planned, not counted as a failure (rule 15)");
        // todo 7 (d) review 1 (a planner that cannot settle answers stale again and again): a stale answer after a fresh one
        // was asked for this try counts as an honest one - the planner had its chance, said
        String freshKey = failed.text() + " | " + fact.key();
        if (!reprice && !now.fresh() && askedFresh.contains(freshKey)) {
            now = now.honest("stale again after a fresh answer was asked: counted");
        }
        if (!reprice) hands.log("step " + failed.text() + " failed: " + fact.text() + " [" + now.record() + "]");     // todo 7 (a)
        if (!reprice) now = now.asked(failedNow(failed));
        // todo 7 (d) (iron game 10:11:22.283-.294): a second strike counts only when it ran on another FRESH planner answer
        // than the first; the same answer again or a stale one asks the planner for a fresh answer instead (said)
        boolean same = !reprice && now.sameAs(lastFailed);
        boolean counts = !reprice && (lastFailed == null || !same || now.countsAfter(lastFailed)) && (now.fresh() || Tuning.i("steps.parkNeedsFresh") == 0);
        if (same && now.countsAfter(lastFailed)) {
            park(now, "the same way failed twice from the same place with the same bag: " + failed.text() + " - " + fact.text() + strikes(lastFailed, now)
                    + " (" + orderState() + ")");
            return;
        }
        if (!reprice && !counts) {
            askedFresh.add(freshKey);
            askFresh(failed, now, same ? "the same planner answer as its last failure (" + now.record() + ")" : "a planner answer that was not fresh (" + now.record() + ")");
        }
        // 0.39.z76 sb4 review 2 (with no count cap, a fact the order holds nothing for - "bag X", "place X", "threw at ..." -
        // alternating A/B, or the same try from a new cell each time, never met the one-slot park above): the order's set of
        // tries without the cell and the order of tries, for the facts the order holds nothing for. A try seen before in this
        // order parks. A "source ..." fact is held by the order (Goals.replan drops that way, by its own key when the step
        // names none), so its repeat from another cell is another question (z70 R1, test t1) and is left to the park above.
        String tk = now.tryKey();
        if (tk != null && !reprice && counts && !fact.key().startsWith("source ")) {
            java.util.Set<String> tries = orderTries();
            // todo 7 (d): this run keeps the planner answer each try ran on; seen again on that same answer is not a second strike
            java.util.Map<String, Long> triedOn = orderTriedOn();
            Long on = triedOn.get(tk);
            if (Tuning.i("steps.parkNeedsFresh") != 0 && on != null && (on == now.serial() || Attempt.askedBefore(now.serial(), on))) askFresh(failed, now, "the same planner answer as an earlier failure of this try (" + now.record() + ")");
            else if (!tries.add(tk)) {
                park(now, "the same try failed again in this order (another cell or another try between): " + failed.text() + " - " + fact.text()
                        + " with " + (now.needsBag().isEmpty() ? "no needs" : now.needsBag()) + " (" + orderState() + ")");
                return;
            }
            triedOn.putIfAbsent(tk, now.serial() > 0 ? Math.max(now.serial(), now.askedUpTo()) : now.serial());
        }
        // 0.39.z76 send-back 4 (run AW 03:18:31 "not re-planned: 11 re-plans in this run already"; rule 7): the run's own count
        // cap (z70) is deleted - a count is no reason. Each re-plan here carries a new fact; the loop guard is the honest park
        // above (the same try twice) and the planner's own answer (no way left, rule 22's stops)
        String released = release();             // 0.39.z61 (D1 3.4): the re-plan sees the bag without the failed chain's claims
        Routine r;
        try {
            if (approachMark != null) orderTries().add(approachMark);     // todo 7 (c): rung 2 is spent now, with the re-plan asked
            approachMark = null;
            r = replanner.replan(failed, fact, clean, remaining());     // 0.39.z73: what was left, for a priced repair
        } catch (RuntimeException e) {
            r = new Routine(null, "the re-plan: " + e);
        }
        if (r == null || r.steps() == null || r.steps().isEmpty()) {
            fail(reason + (r == null || r.why() == null ? "" : " (re-plan: " + r.why() + ")"));
            return;
        }
        // 0.39.z77 review 6 (E0's bound): stands end with a price fact and no try is counted, so the bound is the place: after
        // two stands in a row from the same cell (2 x pathCost.firstAnswerWaitS; every walk asked in the first is answered by
        // its estimate or drops by then, PricedAnswers), a third stand there is not started - the run ends with the reason
        // J6c run EU (1b, rule 23 (2)): only a path stand counts - the planner worker's "thinking" stand never does
        if (reprice && failed instanceof Step.AwaitPaths fa && !fa.planner()) {
            int[] at = startFeet;
            if (at != null && standCell != null && java.util.Arrays.equals(at, standCell)) standsInRow++;
            else { standsInRow = 1; standCell = at == null ? null : at.clone(); }
            if (standsInRow >= 2 && r.steps().get(0) instanceof Step.AwaitPaths next && !next.planner()) {
                // 0.39.z77 round fix 2 (run BH 09:32:11-09:34:12: each order stopped in turn at its stand; manager: a stand's
                // end drops the WAY, never the order): the walks still not known from here are dropped for this order (a source
                // fact keyed by the cell, NeedChain.stoodKey: "no estimate" for each, rule 15) and the order is priced again - the
                // next way runs. Only when that re-plan stands again (no way without a walk not known) the run ends, said
                String where = at == null ? "?" : at[0] + " " + at[1] + " " + at[2];
                String stood = "stood " + standsInRow + " times at " + where + " with walks' paths still not known";
                if (at != null) {
                    FactChange.Fact drop = new FactChange.Fact("source " + io.github.mojolowjo.entropybot.aa.NeedChain.stoodKey(at),
                            stood + ": those walks are dropped for this order (no estimate; rule 22: no third stand there)");
                    Routine r2;
                    try {
                        r2 = replanner.replan(failed, drop, drop.text(), remaining());
                    } catch (RuntimeException e) {
                        r2 = new Routine(null, "the re-plan: " + e);
                    }
                    if (r2 != null && r2.steps() != null && !r2.steps().isEmpty() && !(r2.steps().get(0) instanceof Step.AwaitPaths a2 && !a2.planner())) {
                        hands.log(stood + ": the walks not known from here dropped for this order, priced again - " + r2.steps().get(0).text() + " next");
                        r = r2;
                        fact = drop;
                        standsInRow = 0;
                    } else {
                        fail(stood + ": no third stand there, and with those walks dropped no way is left"
                                + (r2 == null || r2.why() == null ? "" : " (" + r2.why() + ")") + " (rule 22)");
                        return;
                    }
                } else {
                    fail(stood + ": no third stand there (rule 22; the cell is not known, rule 15)");
                    return;
                }
            }
        }
        if (!reprice && counts) { lastFailed = now; lastFailedBag = bagItems(); }     // todo 7 (d): only a strike that counts is kept
        replans++;
        if (fact.key().startsWith("source ")) droppedHere.add(fact.key().substring("source ".length()));
        String diff = planDiff(steps.subList(idx, steps.size()), r.steps(), false);
        replanFact = fact.text() + (released.isEmpty() ? "" : "; " + released.replace("the old chain", "the failed chain")) + "; " + diff;
        splice(idx, r.steps(), r.uses(), steps.size());
        adopt(r.answer());                       // todo 7 (d): the steps from here run on this answer
        idx--;
        next();
    }

    /**
     * todo 7 (d): the planner answer the running steps came from (serial, fresh, its words). A routine with no answer named
     * was resolved at once: a new local serial (negative, never a planner worker's) and fresh.
     */
    private long answerSerial;
    private boolean answerFresh = true;
    private String answerWords;
    private long localSerials;

    private void adopt(Answer a) {
        if (a == Answer.KEEP) return;            // review 2: no new answer - the steps from here run on the one before
        if (a == null) {
            answerSerial = --localSerials;
            answerFresh = true;
            answerWords = "answer resolved at once";
        } else {
            answerSerial = a.serial();
            answerFresh = a.fresh();
            answerWords = a.text();
        }
    }

    /** todo 7 (d): the planner answer the running steps came from ({@code aa why}, tests). */
    public Answer answer() { return new Answer(answerSerial, answerFresh, answerWords); }

    /** todo 7 (c): the approach mark of this failure's rung 2, added to the order's tries when the re-plan is asked; null: none. */
    private String approachMark;

    /** todo 7 (d): the tries (step | fact) this run asked a fresh answer for; a stale answer after that counts (review 1: no endless loop). */
    private final java.util.Set<String> askedFresh = new java.util.HashSet<>();

    /** todo 7 (d): this run's tries (Attempt#tryKey) and the planner answer each first failed on, when the order keeps none. */
    private final java.util.Map<String, Long> runTriedOn = new java.util.HashMap<>();

    /** todo 7 (d) review 4: the order's map (it spans the order's runs, as its tries do), else this run's own. */
    private java.util.Map<String, Long> orderTriedOn() {
        java.util.Map<String, Long> m;
        try {
            m = replanner.triedOn();
        } catch (RuntimeException e) {
            m = null;
            why = stage() + ": the order's tried answers could not be read, this run's are used: " + e;
        }
        return m != null ? m : runTriedOn;
    }

    /** todo 7 (c): the order's try marks of a source's first walk failure (rung 2 used: the next walk failure there drops it). */
    static final String APPROACH = "approach ";

    /** 0.39.z77 review 6: stands ended in a row from the cell {@code standCell} (a step done elsewhere starts the count again). */
    private int standsInRow;
    private int[] standCell;

    /** The run parks with {@code why}; the order keeps the try for its one more try (R1). */
    private void park(Attempt now, String why) {
        String park = why;
        try {
            replanner.parked(now);
        } catch (RuntimeException e) {
            park = park + " (the order could not keep the park's facts: " + e + ")";
        }
        fail(park);
    }

    /** todo 7 (d): the park's two strikes - both planner answers, both reasons, the needs in the bag (said to m0j once, with the park). */
    static String strikes(Attempt first, Attempt second) {
        if (first == null || second == null) return "";
        String bag = second.needsBag();
        return " [first try on " + (first.answer() == null ? "answer " + first.serial() : first.answer()) + ": " + (first.reason() == null ? "no reason" : first.reason())
                + "; second try on " + (second.answer() == null ? "answer " + second.serial() : second.answer()) + ": " + (second.reason() == null ? "no reason" : second.reason())
                + "; in the bag: " + (bag == null ? "not readable" : bag.isEmpty() ? "nothing this step needs" : bag) + "]";
    }

    /** 13 addendum 2: the planner told of the failure; its last request's serial (not readable: none known, said). */
    private long failedNow(Step failed) {
        try {
            return replanner.failedNow(failed);
        } catch (RuntimeException e) {
            hands.log("step " + failed.text() + ": the planner could not be told of its failure: " + e);
            return Long.MIN_VALUE;
        }
    }

    /** todo 7 (d): a failure that does not count as a strike - said, and the planner is asked for a fresh answer. */
    private void askFresh(Step failed, Attempt now, String why) {
        hands.log("step " + failed.text() + " failed on " + why + ": not counted as a strike; a fresh planner answer is asked (steps.parkNeedsFresh)");
        try {
            replanner.wantFresh(failed.text() + ": " + why);
        } catch (RuntimeException e) {
            hands.log("step " + failed.text() + ": the planner could not be asked for a fresh answer: " + e);
        }
    }

    /**
     * todo 7 (c): a walk's failure fact towards a source, patched first. The first walk failure towards that source in this
     * order is a walk-short fact from the feet of now (the source kept, rung 2); a later one is the source fact itself (it is
     * dropped, rung 3). Said either way. Not a walk, not a source fact, or steps.patchFirst 0: the fact as it is.
     */
    private FactChange.Fact patchFirst(Step failed, FactChange.Fact fact, String why) {
        if (Tuning.i("steps.patchFirst") == 0 || !(failed instanceof Step.Walk w) || fact == null || !fact.key().startsWith("source ")) return fact;
        String src = fact.key().substring("source ".length());
        java.util.Set<String> tries = orderTries();
        if (!tries.contains(APPROACH + src)) {
            approachMark = APPROACH + src;           // review 5: spent only when the re-plan is asked (failOrReplan)
            FactChange.Fact kept = new FactChange.Fact(FactChange.walkShortFact(new int[]{w.x(), w.y(), w.z()}, feetNow(), why).key(),
                    fact.text() + " (its first walk failure in this order: " + src + " kept, another approach from here)");
            hands.log("step " + failed.text() + " failed (" + why + "): rung 2 - another approach; " + src + " kept (its first walk failure in this order)");
            return kept;
        }
        hands.log("step " + failed.text() + " failed (" + why + "): rung 3 - " + src + " dropped (its second walk failure in this order)");
        return fact;
    }

    /** 0.39.z76 sb4 review 2: the order's set of tries ({@link Replanner#tries}), else this run's own. */
    private java.util.Set<String> orderTries() {
        java.util.Set<String> s;
        try {
            s = replanner.tries();
        } catch (RuntimeException e) {
            s = null;
            why = stage() + ": the order's tries could not be read, this run's are used: " + e;
        }
        return s != null ? s : runTries;
    }

    /** 0.39.z76 sb4 review 2: this run's tries when the order keeps none. */
    private final java.util.Set<String> runTries = new java.util.HashSet<>();

    /**
     * 0.39.z70 (D2 3.1): the try of {@code failed} on the fact keyed {@code key}: its identity, the cell it started from and
     * the bag counts of its needs now (z67's place-near "failed at another cell" is a fact key of its own, so it is covered).
     */
    /**
     * FS fix: the bot or the bag has moved since the failed try {@code a} - the feet off its start cell, or the needs in the bag
     * changed (both as the Attempt reads them). Not known (no feet, an unreadable bag) counts as moved (rule 15: never "the same").
     */
    /**
     * FS fix (run FS 22:34-22:47: "up to the surface at 43 39 43 ... at the surface cell" 78 times, the explore after it failing
     * "under ground" the same way; no park, because the walk up ending DONE cleared the failed try every loop): a step done IN
     * PLACE is no progress - the feet still on the failed try's cell and the whole bag unchanged. Rule 15: a cell or bag not
     * known counts as moved (cleared, as before).
     */
    private boolean movedSince(Attempt a) {
        int[] f = feetNow();
        if (a.feet() == null || f == null || f.length != 3) return true;                      // structural: x y z
        if (!a.feet().equals(List.of(f[0], f[1], f[2]))) return true;
        java.util.Map<String, Integer> bag = bagItems();
        return lastFailedBag == null || bag == null || !lastFailedBag.equals(bag);
    }

    /** The whole bag now (Bag.items), copied; null: no hands' bag, not listable, or not readable (rule 15). */
    private java.util.Map<String, Integer> bagItems() {
        try {
            StepNeeds.Bag b = hands.bag();
            java.util.Map<String, Integer> items = b == null ? null : b.items();
            return items == null ? null : new java.util.TreeMap<>(items);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Attempt attempt(Step failed, String key) {
        java.util.SortedMap<String, Integer> bag;
        try {
            bag = needsBag(needs, hands.bag());
        } catch (RuntimeException e) {
            bag = null;                          // rule 15: not readable is never "the same bag" (this try re-plans)
            why = stage() + ": the bag could not be read for the try's facts: " + e;
        }
        List<Integer> feet = startFeet == null || startFeet.length != 3 ? null : List.of(startFeet[0], startFeet[1], startFeet[2]);   // structural: x y z
        int[] e = feetNow();                     // job-mon (run JAJ): where the step ended
        List<Integer> end = e == null || e.length != 3 ? null : List.of(e[0], e[1], e[2]);   // structural: x y z
        return new Attempt(StepId.of(failed), key, feet, bag, end, endDetail, wantedCell(failed), FailKind.of(key, failReason), failReason,
                answerSerial, answerFresh, answerWords, Long.MIN_VALUE);
    }

    /** todo 7 (a): the reason the failing step ended with (set by failOrReplan before its tries are read), null: none. */
    private String failReason;

    /** job-mon: the running step's end detail for its try (a silent end's Baritone line), null: none; cleared at each step's start. */
    private String endDetail;

    /** J6b item 14: the search's start cell from the hands now (null: not known; a failure to read it: not known). */
    private int[] standNow() {
        try {
            int[] f = hands.standStart();
            return f == null ? null : f.clone();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The feet from the hands now (null: not known; a failure to read them is not known either, said in the line). */
    private int[] feetNow() {
        try {
            int[] f = hands.feet();
            return f == null ? null : f.clone();
        } catch (RuntimeException e) {
            keepErr = "the feet could not be read: " + e;
            return null;
        }
    }

    /** The order's count and dropped sources for the park line; the run's own when the order says nothing. */
    private String orderState() {
        String s, err = "";
        try {
            s = replanner.orderState();
        } catch (RuntimeException e) {
            s = null;
            err = " (the order's count could not be read: " + e + ")";
        }
        if (s != null) return s;
        return "re-plans this run: " + replans + "; dropped: " + (droppedHere.isEmpty() ? "none" : String.join(", ", droppedHere)) + err;
    }

    /**
     * 0.39.z70 (D2 3.1 stability): the switch's plan diff, logged through the hands and counted by the order; the words
     * for the step's start line.
     */
    private String planDiff(List<Step> old, List<Step> neu, boolean reprice) {
        PlanDiff d = PlanDiff.of(old, neu);
        switches++;
        String line = d.line(switches) + (reprice ? " (re-priced)" : "");
        try {
            hands.log(line);
            replanner.switched(d, reprice);
        } catch (RuntimeException e) {
            line = line + " (not counted: " + e + ")";
        }
        return line;
    }

    /** 0.39.z70: the last failed try this run re-planned (aa why, tests), null: none since the last DONE. */
    public Attempt lastFailed() { return lastFailed; }

    /**
     * 0.39.z65 item 1 (run V 07:15:22, rule 7): a failed {@link Step.Walk} with no fact of its own whose next step has a
     * source ({@link io.github.mojolowjo.entropybot.aa.NeedChain#sourceKey}: a station take, a tree, a collect) is that
     * source's fact - the walk led there and could not get there, so the order re-plans without it instead of ending.
     * Null: not a walk, or nothing after it names a source (the run ends with the reason as before). Pure.
     */
    public static FactChange.Fact walkLeads(List<? extends Step> steps, int idx, String reason) {
        return walkLeads(steps, idx, reason, null, null);
    }

    /**
     * job-est2 (run JAY 07:22:25: "no path to -190 9 -47 - stuck at -170 26 -41, 27 blocks short" after a dig from y 62 to
     * y 26): {@link #walkLeads} with the walk's start and end feet - a walk that went down more than
     * {@code estimate.failedDigLevels} before it failed carries the depth reached in its fact (the spot is held, its dig is
     * not repeated, rule 21's outcome as a fact). Null feet: the plain fact. Pure.
     */
    public static FactChange.Fact walkLeads(List<? extends Step> steps, int idx, String reason, int[] from, int[] to) {
        int dug = from == null || to == null || from.length < 3 || to.length < 3 ? 0 : from[1] - to[1];     // structural: x y z
        if (dug > io.github.mojolowjo.entropybot.aa.brain.Tuning.i("estimate.failedDigLevels"))
            reason = reason + " (dug " + dug + " levels, from y " + from[1] + " to y " + to[1] + ": the spot held, the dig not repeated)";
        if (steps == null || idx < 0 || idx + 1 >= steps.size() || !(steps.get(idx) instanceof Step.Walk)) return null;
        Step next = steps.get(idx + 1);
        // run JAF (2026-11-04): a collect with a priced spot is held at that spot only ("collect dirt at 5 64 -5"), never the
        // item for the order (z69 fix 1's rule for the walk's own unreachable answer; the item key held every dirt spot 15 min)
        String src = next instanceof Step.Collect k && k.at() != null ? io.github.mojolowjo.entropybot.aa.NeedChain.spotKey(k)
                : io.github.mojolowjo.entropybot.aa.NeedChain.sourceKey(next);
        return src == null ? null : FactChange.walkFor(src, reason.replaceFirst("^error: ", ""));
    }

    /**
     * job-walkend (run JBD 09:22:47: "goto -129 63 -26 near 1" before "place crafting_table near me" ended "goal is walled
     * in" and the order STOPPED - a place-near has no source key, so {@link #walkLeads} gave null and the walk's end was no
     * fact; rule 7): every walk end that is not "arrived" and has no fact of its own nor a next-step source is a fact keyed
     * by the walk's own target cell ({@link FactChange#walkHeld}: "source walk target x y z", NeedChain.heldWalks prices
     * every walk there unreachable), so the planner re-prices from here. Null: not a walk. Pure.
     */
    /**
     * Tester runs 10, 11 (2026-11-21: "stopped at step 11 (dig -261 49 -94 -261 62 -94): blocked by water at -261 60 -94" had
     * no fact, so the order parked with no wake): the dig of a cover column (NeedChain.digTo: one column, the collect of the
     * spot under it follows) that ended failed is that spot's near-collect fact - the item's spots within failures.moved of
     * it are priced out and the order re-plans (another column further off, or the next way). Null: not such a dig. Pure.
     */
    public static FactChange.Fact digFact(List<? extends Step> steps, int idx, String reason) {
        if (steps == null || idx < 0 || idx >= steps.size() || !(steps.get(idx) instanceof Step.Dig d)) return null;
        if (d.from()[0] != d.to()[0] || d.from()[2] != d.to()[2]) return null;
        int x = d.from()[0], y = Math.min(d.from()[1], d.to()[1]) - 1, z = d.from()[2];
        String why = reason == null ? "no reason" : reason.replaceFirst("^error: ", "");
        for (int i = idx + 1; i < steps.size(); i++)
            if (steps.get(i) instanceof Step.Collect k && k.at() != null && k.at().length >= 3 && k.at()[0] == x && k.at()[1] == y && k.at()[2] == z)     // structural: x y z
                return new FactChange.Fact("source " + io.github.mojolowjo.entropybot.aa.NeedChain.nearKey(k.item(), k.at()),
                        "the dig to " + x + " " + y + " " + z + " ended: " + why + " (the spots near it held for this order)");
        return null;
    }

    /**
     * stop-wake item 4 (pure): a step that goes to a target more than the mine's sight away ({@link Step.Collect#MINE_SIGHT})
     * and ended on the monitor's no-progress with the feet never off its start cell ({@code farthest} under one block) is
     * the CELL's fact - the boxed-in key at the feet (NeedChain.boxedInKey: the chain prices no walk from within
     * failures.moved of it and takes the way out first), never one more source dropped. Null: not that.
     */
    public static FactChange.Fact cellFact(Step s, String reason, double farthest, int[] feet) {
        if (reason == null || !reason.startsWith(FactChange.STALL_NO_PROGRESS) || farthest >= 1 || feet == null || feet.length < 3) return null;   // structural: one block; x y z
        // a collect is left to its own near-collect fact (z76); the distance is the horizontal one the monitor measures
        // (a walk straight down keeps "farthest 0" while it digs)
        // review 2026-11-21: a station walk keeps its own fact (the one station store, rule 23)
        int[] to = s instanceof Step.ChopTree t ? t.at() : s instanceof Step.Walk w ? new int[]{w.x(), w.y(), w.z()} : null;
        if (to == null || to.length < 3) return null;        // structural: x y z
        double dx = to[0] - feet[0], dz = to[2] - feet[2];
        if (Math.sqrt(dx * dx + dz * dz) <= Step.Collect.MINE_SIGHT) return null;
        return new FactChange.Fact("source " + io.github.mojolowjo.entropybot.aa.NeedChain.boxedInKey(feet),
                reason + " - the feet never left " + feet[0] + " " + feet[1] + " " + feet[2] + " on the way to " + to[0] + " " + to[1] + " " + to[2] + ": no walk from here until the way out");
    }

    /**
     * Merge review 2026-11-23 (the go-and-look walk, NeedChain.exploreLeaf: a far spot whose fact is not loaded): a walk the
     * step monitor ended on no progress came here with the monitor's plain fact ({@link StepMonitor#stepKey}: "step goto
     * x y z"), a key nothing reads - the re-plan returned the same walk and its second stall parked the order. Such a fact
     * is no fact of the walk's own: the walk is the fact of the source it led to ({@link #walkLeads}), else of its target
     * cell ({@link #walkTargetFact}: held for the order, so the chain takes the next spot or the explore). Any other
     * fact, or another step: {@code known} as it came. Pure.
     */
    public static FactChange.Fact walkStall(List<? extends Step> steps, int idx, String reason, FactChange.Fact known, int[] from, int[] to) {
        if (known == null || steps == null || idx < 0 || idx >= steps.size() || !(steps.get(idx) instanceof Step.Walk w)) return known;
        if (!StepMonitor.stepKey(w).equals(known.key())) return known;
        FactChange.Fact lead = walkLeads(steps, idx, reason, from, to);
        // the target's key with the monitor's own words (what stalled, where): the hold's reason as the log said it
        return lead != null ? lead : new FactChange.Fact(walkTargetFact(steps, idx, reason).key(), known.text());
    }

    public static FactChange.Fact walkTargetFact(List<? extends Step> steps, int idx, String reason) {
        if (steps == null || idx < 0 || idx >= steps.size() || !(steps.get(idx) instanceof Step.Walk w)) return null;
        int[] t = {w.x(), w.y(), w.z()};
        String why = reason == null ? "no reason" : reason.replaceFirst("^error: ", "");
        return new FactChange.Fact("source " + io.github.mojolowjo.entropybot.aa.NeedChain.walkTargetKey(t[0], t[1], t[2]),
                "the walk to " + t[0] + " " + t[1] + " " + t[2] + " failed: " + why + " (the target held for this order)");
    }

    /**
     * rm-execution2: a {@link Step.Compound} or a {@link Step.Obtain} at the current index is replaced by its parts / the
     * chain (same machine, same failure path). Null when the index holds a plain step (or ran past the end),
     * else why the expansion failed.
     */
    private String expand() {
        while (idx < steps.size() && (steps.get(idx) instanceof Step.Compound || steps.get(idx) instanceof Step.Obtain)) {
            if (++expansions > maxExpansions()) return "more than " + maxExpansions() + " chains and compound steps in one run";
            Step s = steps.get(idx);
            List<Step> parts;
            List<java.util.Map<String, Integer>> partUses = null;
            if (s instanceof Step.Compound c) parts = c.parts();
            else {
                Routine r;
                try {
                    r = hands.routine((Step.Obtain) s, laterReserves(idx + 1));   // D1: planned around the later steps' counts
                } catch (RuntimeException e) {
                    r = new Routine(null, "the chain: " + e);
                }
                if (r == null || r.steps() == null) return "no chain for " + s.text() + ": " + (r == null || r.why() == null ? "no answer" : r.why());
                parts = r.steps();
                partUses = r.uses();                 // 0.39.z61: the chain's own counts come with it
            }
            splice(idx, parts, partUses, idx + 1);
        }
        return null;
    }

    private boolean paused;

    /**
     * Danger holds the bot: the running step's Baritone work stops and its clock stands still. Not a failure and not a
     * retry: {@link #resume()} starts the same step again where the bot is now.
     */
    public void pause(String why) {
        if (phase != Phase.RUNNING || paused) return;
        paused = true;
        safeCancel("paused: " + why);
        this.why = stage() + ": paused (" + why + ")";
    }

    /** Danger is over: the paused step starts again (its clock from now). */
    public void resume() {
        if (!paused) return;
        paused = false;
        if (phase != Phase.RUNNING) return;
        stepStart = now;
        startFeet = feetNow();                   // 0.39.z70: the step starts again from here
        bandFrom = standNow();
        if (dryHold != null) return;             // 0.39.z62 item 3a: not started yet - the next tick looks again, then starts it
        String r;
        FactChange.Fact threw = null;
        try {
            r = hands.start(steps.get(idx));
        } catch (RuntimeException e) {
            threw = FactChange.threwFact(e);     // 0.39.z76 send-back 2 (rule 7)
            r = "error: " + threw.text();
        }
        if (r != null) {
            ended("refused at its restart");     // 0.39.z56 item 2a
            if (threw != null) failOrReplan("after the pause: " + r.replaceFirst("^error: ", ""), threw);
            else fail("after the pause: " + r.replaceFirst("^error: ", ""));
        }
        else {
            why = stage() + " resumed";
            startMonitor(steps.get(idx));        // 0.39.z71: started again from here: its bests start again
        }
    }

    /**
     * Off-baritone step 3: the running step stops for air ({@link AirWatch}) - a pause of it, no failure and no strike - and
     * {@link Step.ToAir} runs in front of it; then the same step starts again where the bot is, and the planner is asked once
     * as at any step's start. False: nothing runs that could stop, or the bot is on its way up already.
     */
    public boolean forAir(String why) {
        if (phase != Phase.RUNNING || paused || idx < 0 || idx >= steps.size() || steps.get(idx) instanceof Step.ToAir) return false;
        if (dryHold == null) safeCancel("paused: " + why);
        dryHold = null;
        splice(idx, List.of(new Step.ToAir()), null, idx);
        stepStart = now;
        FactChange.clear();
        Step up = steps.get(idx);
        lookNeeds(up);
        startFeet = feetNow();
        bandFrom = standNow();
        repriceAtNextStep(FactChange.priced(why));
        begin(up, reservationsFromHere(needsFromHere()), null);
        return true;
    }

    public boolean paused() { return paused; }

    /** The step the run is at, paused or not (null: none runs). */
    public Step stepNow() { return phase == Phase.RUNNING && idx >= 0 && idx < steps.size() ? steps.get(idx) : null; }

    /** One tick: follows the running step. Returns the phase after it. */
    public Phase tick(long tick) {
        if (phase == Phase.RUNNING && !paused && idx >= 0 && idx < steps.size() && steps.get(idx) instanceof Step.AwaitPaths && now > 0 && tick > now)
            STOOD_TICKS.addAndGet(tick - now);            // todo 13 (commit 1): the seconds the bot stood for prices
        now = tick;
        if (phase != Phase.RUNNING || paused) return phase;
        if (dryHold != null) { if (now - stepStart < io.github.mojolowjo.entropybot.aa.brain.GameClock.latencyTicks(1)) return phase; dryAgain(); return phase; }     // 0.39.z62 item 3a: the held step's second look
        Step s = steps.get(idx);
        // 0.39.z58 (the first-answer wait): a landed answer re-prices the explore while paths compute BEFORE its status is read,
        // so a priced way ends it where it stands instead of its explore starting first and being cancelled a tick later
        // 0.39.z75 metric fix B (run AH 19:46:05-33: "explore until #stone_tool_materials" ended on each stone seen and the
        // re-plan chose the same explore, 14 times in 30 s): an explore until a source is priced again where it runs on a
        // found source (FactChange.found) or a landed path, and ends only when the planner picks other steps - its done-test
        // is the planner's own test of what it found, not a second one
        // 0.39.z76 send-back 3 (rule 22): the standing step is priced again on each landing where it stands, as the until-explore
        // 0.39.z77 seen (run CC 16:39:47: iron seen 2.2 blocks from a walk, the walk ended 39 blocks away): a seen source re-prices
        // the moving step where it runs (seenRepricesRunning) - the cheaper of collecting it now and finishing the step runs
        if (priceAsk != null && (s instanceof Step.AwaitPaths || s instanceof Step.Explore ex0 && ex0.until() != null
                || FactChange.isSeen(priceAsk) && seenRepricesRunning(s) && !seenWaitsForStepEnd(s)) && reprice(true)) return phase;
        Car.Status st;
        FactChange.Fact threw = null;
        try {
            st = hands.status(s);
        } catch (RuntimeException e) {
            threw = FactChange.threwFact(e);     // 0.39.z76 send-back 2 (rule 7): a throw is the step's fact, the order re-plans
            st = Car.Status.failed("error: " + threw.text());
        }
        if (st == null) st = Car.Status.failed("the hands gave no status");
        switch (st.state()) {
            case FAILED -> {
                ended("failed");                 // 0.39.z56 item 2a (run O: a failed walk step kept its probe pointer)
                failOrReplan(st.why() == null ? "the step ended failed without a reason from its hands" : st.why(), threw);
            }
            case DONE -> {
                ended("done");                   // 0.39.z56 item 2a
                // 0.39.z70 (D2 3.1): progress was made, the next failure is a new question. FS fix (run FS 22:34-22:47: "up to the
                // surface" ended done 78 times on the same cells and cleared this each time while the explore after it failed the
                // same way, so the park never came): a step done IN PLACE - the feet still on the failed try's cell, the whole
                // bag unchanged - is no progress; the failed try stays remembered until the bot or the bag has moved
                if (lastFailed != null && movedSince(lastFailed)) lastFailed = null;
                standsInRow = 0;                 // 0.39.z77 review 6: a step done: the stands' count starts again
                lastStatus = st.why();
                next();
            }
            default -> {
                // 0.39.z34 (S39): a tool step's bag look every job.bagCheckTicks: the tool gone ends the step at once with the fact
                String lack = needs.hasTool() && now - lastBagLook >= bagCheckTicks() ? toolLackAt(s) : null;
                if (lack != null) {
                    safeCancel(lack);
                    failOrReplan(lack);
                } else if (now - stepStart > stepTicks()) {
                    String out = "timed out after " + stepTicks() / 20 + " s";  // game fact: 20 game ticks per second
                    String reason = out + (st.why() == null ? "" : " (" + st.why() + ")");
                    // job-planner-stick, review round 3: the step's own fact for this end, read before the cancel clears its
                    // state (a caving: the same fact as its minutes end, keyed by what it mined); none: its source key below
                    FactChange.Fact own = null;
                    try {
                        own = hands.timedOut(s, out);
                    } catch (RuntimeException e) {
                        reason = reason + " (the step's own fact could not be read: " + e + ")";
                    }
                    safeCancel("timed out");
                    // 0.39.z42 (run C 20:38:58): a source step that timed out is the z33 source fact: the order re-plans
                    // without that source; any other step's timeout ends the run as before
                    String src = io.github.mojolowjo.entropybot.aa.NeedChain.sourceKey(s);
                    if (own != null) failOrReplan(reason, own);
                    else if (src != null) failOrReplan(reason, new FactChange.Fact("source " + src, out));
                    else fail(reason);
                } else if (!carIdleEnds(s)) {            // 0.39.z76 J3-mod item 0: the car with no goal ends the step at once
                    if (st.why() != null) why = stage() + ": " + st.why();
                    // 0.39.z71 (D2 3.2): the monitor's look once per monitor.everyTicks (it may end, complete or re-plan the step)
                    if (monitorOn && now - lastLook >= StepMonitor.everyTicks()) monitorLook(s);
                }
            }
        }
        return phase;
    }

    /**
     * 0.39.z46 (run G 23:40:12): the no-progress watch fired (no move, no step change for jobPort.noProgressMs): the
     * running step ends and its target is the source fact ("no progress 180 s at mine ..."), keyed as the step's source
     * ({@link io.github.mojolowjo.entropybot.aa.NeedChain#sourceKey}; a step with no source: its own words), so the order
     * re-plans without it. True: the run goes on re-planned; false: not running, or no re-plan (the run ended FAILED).
     */
    public boolean noProgress(String text) {
        if (phase != Phase.RUNNING || paused || idx < 0 || idx >= steps.size()) return false;
        Step s = steps.get(idx);
        String src = io.github.mojolowjo.entropybot.aa.NeedChain.sourceKey(s);
        String words = text + " at " + s.text();
        safeCancel(words);
        failOrReplan(words, FactChange.noProgress(src != null ? src : "step " + s.text(), words));
        return phase == Phase.RUNNING;
    }

    private void fail(String reason) {
        phase = Phase.FAILED;
        failedStep = idx >= 0 && idx < steps.size() ? steps.get(idx) : null;
        why = "stopped at step " + (idx + 1) + " (" + steps.get(Math.max(0, Math.min(idx, steps.size() - 1))).text() + "): " + reason.replaceFirst("^error: ", "");
        endKeep();
    }

    /** Ends the run FAILED "cancelled" (the owner's stop, AA's switch); nothing when not running. */
    public void cancel(String reason) {
        if (phase != Phase.RUNNING) return;
        paused = false;
        safeCancel(reason);
        phase = Phase.FAILED;
        why = "stopped at step " + (idx + 1) + " (" + steps.get(idx).text() + "): cancelled: " + reason;
        endKeep();
    }

    private void safeCancel(String reason) {
        try {
            hands.cancel(reason);
        } catch (RuntimeException e) {
            why = stage() + ": cancel failed: " + e;
        }
        ended("cancelled: " + reason);           // 0.39.z56 item 2a: pause, timeout, tool gone, no progress, re-price, stop
    }

    /** Back to IDLE after its end was read. */
    public void clear() {
        if (phase == Phase.RUNNING) cancel("cleared");
        phase = Phase.IDLE;
        paused = false;
        steps = List.of();
        uses = List.of();
        idx = -1;
        key = null;
        why = "idle";
    }

    private String stage() { return stage(idx, steps); }

    /** "step 1/6 craft oak_planks 3": how a run names its step (aa debug says the first step in these words). */
    public static String stage(int idx, List<? extends Step> steps) { return "step " + (idx + 1) + "/" + steps.size() + " " + steps.get(idx).text(); }

    /** The words a run logs when its step starts ("step 1/6 craft oak_planks 3 started"). */
    public static String started(int idx, List<? extends Step> steps) { return stage(idx, steps) + " started"; }

    public Phase phase() { return phase; }

    public boolean running() { return phase == Phase.RUNNING; }

    /** "done - ...", "stopped at step i (...): reason", or the running step's line. */
    public String why() { return why; }

    /** The option's memory key when the run FAILED (Failures charges it), else null. */
    public String failedKey() { return phase == Phase.FAILED ? key : null; }

    private Step failedStep;

    /** chop D: the step the run FAILED at by its hands (a cancel is none), else null. */
    public Step failedStep() { return phase == Phase.FAILED ? failedStep : null; }

    public String key() { return key; }

    /** The running step's index (0-based), -1 none. */
    public int index() { return phase == Phase.RUNNING ? idx : -1; }

    /** "2/5 mine iron 1 at 1 2 3 dig" for the running step, null when none. */
    public String stepText() { return phase == Phase.RUNNING ? (idx + 1) + "/" + steps.size() + " " + steps.get(idx).text() + (needs.none() ? "" : " " + needs.text()) : null; }

    /** The run's steps. */
    public List<Step> steps() { return steps; }
}
