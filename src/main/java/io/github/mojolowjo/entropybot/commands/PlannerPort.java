package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.Deep;
import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.Playbook;
import io.github.mojolowjo.entropybot.aa.brain.BatchWay;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 0.39.z78 D6 (design "the worker protocol"): the trip's legs off the render thread, the client tick's side
 * (BatchWay.Planner, installed as BatchWay.PLANNER_FACT). Per trip key: a result of the worker for the request asked now
 * (the same playbook, the same kept fuels, the latest version) is CHECKED - every fact its resolve read is asked of the
 * live World now (this is where the result's path asks are posted, as the resolve on the client tick posted them) and the
 * bag words it read are compared - and applied when all of them hold (its effects run, its legs returned: the same chain
 * the client tick would have resolved now, rule 1/22); a fact that changed drops it ("re-planned while thinking: <fact>",
 * said once per drop in the log - a fact the snapshot did not have is a fetch, not said) and the request goes again with
 * a snapshot of the live answers. While a result is awaited the trip is the thinking stand (NeedChain.thinking: "thinking:
 * N nodes dirty"; the bot stands, rule 22). A result posted is {@link #ready} for the kept thinking trip (BatchWay prices it
 * again) and {@link #landed} for the running stand (it re-prices on a new one, as on a landed path). A request
 * the worker could not resolve (it threw) is said and resolved here, on the client tick (rule 7). No Minecraft types
 * (JUnit: D6WorkerTest). Loader notes: none.
 */
public final class PlannerPort implements BatchWay.Planner {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger("entropybot");
    private final PlannerWorker worker;
    private final LongSupplier tick;
    private final Consumer<String> log;
    private final Map<String, State> states = new HashMap<>();
    private long version;

    /** The probe numbers (client tick): the last applied resolve and the tick-side costs. */
    private PlanNodes.Stats lastStats = PlanNodes.Stats.NONE;
    private long lastResolveNs, lastApplyNs, lastSnapNs, resolves, drops, fetches, caps, kepts, takes;

    /**
     * todo 6b (design 06b B0/B1): what the bot is doing now (AaRuntime hands it in; NONE: nothing known) and the counts by
     * kind - every changed fact seen when a worker answer is checked, the kind each drop was said for, and what made the
     * port ask the planner (first, failed step, news, notes, awaited, stale, fetch, new request). Said by {@link #probe}.
     */
    private java.util.function.Supplier<FactKinds.Progress> progress = () -> FactKinds.Progress.NONE;
    private final Map<FactKinds.Kind, Integer> changesByKind = new java.util.EnumMap<>(FactKinds.Kind.class);
    private final Map<FactKinds.Kind, Integer> dropsByKind = new java.util.EnumMap<>(FactKinds.Kind.class);
    private final Map<String, Integer> asksByCause = new java.util.TreeMap<>();
    /** todo 6b: the tick the counts were last said, and their words then (said again each COUNTS_S while they change). */
    private long countsSaidAt = -1_000_000_000L;
    private String countsSaid = "";

    /** structural: seconds between the counts line said again while they change (the reruns read the last one) */
    static final int COUNTS_S = 30;

    /** todo 6b (design "how to measure"): the counts by kind and cause, in one line. */
    public String counts() {
        return "changes by kind " + changesByKind + ", drops by kind " + dropsByKind + ", asks by cause " + asksByCause + ", unmatched " + unmatched + ", fetch fields " + fetchFields + ", taken with moved facts " + takenMoved + " (ended by a failed step " + takenFailed + ")"
                + ", " + io.github.mojolowjo.entropybot.aa.moves.Steps.doorCounts();
    }

    /** The counts line, said when they changed and COUNTS_S passed since the last (the measure of each game rerun). */
    private void sayCounts() {
        long now = tick.getAsLong();
        if (now - countsSaidAt < COUNTS_S * io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS) return;
        String c = counts();
        if (c.equals(countsSaid)) return;
        countsSaidAt = now;
        countsSaid = c;
        log.accept("planner counts: " + c);
    }

    /** todo 6b (design B1): AaRuntime's view of the running step (game thread only). */
    public void progress(java.util.function.Supplier<FactKinds.Progress> p) { this.progress = p == null ? () -> FactKinds.Progress.NONE : p; }

    /** The progress now, never null (a supplier that throws is said and read as nothing known: rule 7). */
    FactKinds.Progress progressNow() {
        try {
            FactKinds.Progress p = progress.get();
            return p == null ? FactKinds.Progress.NONE : p;
        } catch (RuntimeException e) {
            io.github.mojolowjo.entropybot.Quiet.warn("PlannerPort.progressNow: the running step could not be read", e);
            return FactKinds.Progress.NONE;
        }
    }

    /** todo 7 (d): the answer served last (its serial, fresh or not) and the client tick it was served on; null: none. */
    private io.github.mojolowjo.entropybot.aa.moves.Steps.Answer served;
    private long servedTick = -1;

    private void served(long serial, boolean fresh, String words) {
        served = new io.github.mojolowjo.entropybot.aa.moves.Steps.Answer(serial, fresh, words);
        servedTick = tick.getAsLong();
    }

    @Override
    public io.github.mojolowjo.entropybot.aa.moves.Steps.Answer takeServed() {
        var a = served;
        served = null;
        return a;
    }

    @Override
    public io.github.mojolowjo.entropybot.aa.moves.Steps.Answer servedAt(long t) { return servedTick == t ? served : null; }

    /**
     * todo 7 (d) (iron game 10:11:22: the same taken answer came back 11 ms after the step failed on it): every kept and taken
     * answer is forgotten - the next ask of each trip is a new request on the facts of now. Said once per call.
     */
    @Override
    public void forgetAnswers(String why) {
        int n = 0;
        FactKinds.Progress now = progressNow();
        for (State s : states.values()) {
            if (s.applied != null) n++;
            if (s.applied != null && s.takenMoved != null) {
                // todo 13 (m0j 2026-12-21: "getting data is perfect" - counted and said, never a limit): an answer taken with
                // facts moved, ended by a failed step - a wrong take when the step that failed is its first (same run, index)
                boolean first = now.runId() == s.takenRun && now.index() <= s.takenIndex + 1;      // a hint only: the report reads the times
                takenFailed++;
                log.accept("planner: wrong take? answer " + s.applied.job().version() + " was taken with " + s.takenMoved + " at run " + s.takenRun
                        + " step " + s.takenIndex + "; a step failed at run " + now.runId() + " step " + now.index() + (first ? " (its first steps)" : "") + ": " + why);
            }
            s.takenMoved = null;
            s.applied = null;
            s.appliedLive = null;
            s.appliedBag = null;
            s.version = -1;
            s.sameDropsInRow = 0;
            s.dropReason = null;
            s.forgot = true;
        }
        served = null;                                  // review 7: a forgotten answer is never served again
        log.accept("planner: " + n + " kept answer" + (n == 1 ? "" : "s") + " forgotten, a fresh answer is asked (" + why + ")");
    }

    /** 13 addendum 2: each step that failed and the last request out at that moment (the answers up to it do not know of it). */
    private final Map<io.github.mojolowjo.entropybot.aa.moves.StepId, Long> failedUpTo = new HashMap<>();

    @Override
    public long failedNow(io.github.mojolowjo.entropybot.aa.moves.Step failed) {
        // an entry older than every answer still held or out can say nothing any more
        long oldest = version;
        for (State s : states.values()) {
            if (s.applied != null) oldest = Math.min(oldest, s.applied.job().version());
            if (s.version >= 0) oldest = Math.min(oldest, s.version);
        }
        long keep = oldest;
        failedUpTo.values().removeIf(v -> v < keep);
        failedUpTo.put(io.github.mojolowjo.entropybot.aa.moves.StepId.of(failed), version);
        return version;
    }

    /** One trip's request and its last result's facts. */
    private static final class State {
        Playbook pb;
        Set<String> kept;
        long version = -1;
        Collection<PlanNodes.Fact> keys = List.of();
        PlannerWorker.Done ready;
        String waitWords = "thinking: the first resolve of this trip";
        /** Results of this trip dropped in a row since its last apply (past ROUNDS the stand says why). */
        int dropsInRow;
        /** job-freeze: the reason of the last drop (a fact's field and key) and how many results in a row were dropped for it. */
        String dropReason;
        /**
         * job-planner-stick (worlds run 2, w097 07:06:55-07:08:35: 126 results in a row dropped, the reasons rotating - feet,
         * mobs, seen, price - so the same-reason count started over each time and no answer was taken for 100 s): the
         * results in a row dropped for a said reason (a changed fact, whichever) - the take counts these.
         */
        int sameDropsInRow;
        /** Review (b): the tick the cap's line was last said (said again every RESAY_S while the streak lasts). */
        long capSaidAt;
        /** 0.39.z78 D6 (run DP): the result last applied, for its playbook and kept fuels - a new ask of the same is checked against it first. */
        PlannerWorker.Done applied;
        /**
         * job-planner-stick (worlds run 2, w079 06:02:15.066 -> .110: an answer taken after the drops was asked again 44 ms
         * later, checked against the facts its resolve had read - the very ones it was taken in spite of - and dropped: "a
         * new request for this trip", 24 takes that changed nothing): the live answers the applied result was TAKEN on
         * (null: applied with every fact holding) - the kept check reads these, so a taken answer holds while the facts
         * stay as they were when it was taken.
         */
        Map<PlanNodes.Fact, Object> appliedLive;
        /** The live bag at the take (with {@link #appliedLive}): a taken answer whose difference was the bag holds while the bag stays so. */
        Map<String, Integer> appliedBag;
        Playbook appliedPb;
        Set<String> appliedKept;
        /** 0.39.z78 D6 (run DT): an order's own chain request (null: the trip's legs) - asked and applied as the legs are. */
        BatchWay.OwnAsk own, appliedOwn;
        /** todo 6: the applied answer whose gap-check note was said and asked again (once per answer). */
        long notedVersion = -1;
        /** todo 6b B0: the answers were forgotten (a failed step) since this trip last asked - its next ask is counted so. */
        boolean forgot;
        /**
         * todo 6b B5 (design part 3.5): the applied answer's facts rebased at a step end - the live value of each fact the
         * running step itself changed (kind PROGRESS at the last check) and the bag then; compared with these, not with what
         * the answer read. Never appliedLive / appliedBag (those mean "taken stale", rule 7). Cleared by a new run or answer.
         */
        Map<PlanNodes.Fact, Object> progressBase;
        Map<String, Integer> progressBag;
        long progressRun = -1;
        int progressIndex = -1;
        /** The facts of the applied answer the last check found changed by the running step itself. */
        Set<PlanNodes.Fact> lastProgress = Set.of();
        /**
         * todo 6b B6 (design part 5): the last background ask (a note's) - its tick, run and step - and the notes held back
         * since, by kind (said when the planner is asked again).
         */
        long lastBgAskTick = -1_000_000_000L;
        long bgRun = -1;
        int bgIndex = -1;
        /** todo 13: the applied answer was taken with facts moved - how many and the first (null: taken unmoved), and the run's step then. */
        String takenMoved;
        long takenRun = -1;
        int takenIndex = -1;
        /** 13 addendum 2: the tick the request {@link #version} was asked, and the last request whose long wait was said. */
        long askedTick, saidWait = -1;
        /** todo 13 D1: why the last pace let an ask through (the ask's cause), null: held or not paced. */
        String paceCause;
        /** 13 addendum 1: the landed prices the applied stand already asked for (cleared with a new applied answer). */
        Set<PlanNodes.Fact> standAsked = Set.of();
        /** 13 addendum 1: answers in a row asked again because they stood for a price that landed while it was thought. */
        int lateInRow;
        /** review 1 (06b): by the note's fact (its words before ": "), so a note held over many checks counts once. */
        Map<String, FactKinds.Kind> pendingNotes = new LinkedHashMap<>();
    }

    /** structural: results of one trip dropped in a row before the trip stands with the reason (a fetch round or two is normal) */
    static final int ROUNDS = 8;

    /** structural: seconds between the cap's line said again while a trip stands past the cap (a person reads the log) */
    static final int RESAY_S = 30;

    public PlannerPort(PlannerWorker worker, LongSupplier tick, Consumer<String> log) {
        this.worker = worker;
        this.tick = tick;
        this.log = log;
    }

    /** Results posted by the worker since the start (the client tick re-prices the running stand on a new one). */
    public long landed() { return worker.landed(); }

    @Override
    public boolean ready(String key) {
        State s = states.get(key);
        if (s == null) return false;
        PlannerWorker.Done d = worker.poll(key);
        if (d != null) s.ready = d;
        return s.ready != null;
    }

    /**
     * job-hold-sight review 3: the request of {@code key} is queued or resolving on the worker, or its result has landed and
     * the next ask has not taken it (posted, or polled by {@link #ready}): its answer is still to come.
     */
    @Override
    public boolean asking(String key) {
        State s = states.get(key);
        return worker.busy(key) || worker.posted(key) || (s != null && s.ready != null);
    }

    @Override
    public NeedChain.Legs legs(String key, Playbook pb, Set<String> kept, NeedChain.World w) { return ask(key, pb, kept, null, w); }

    /**
     * 0.39.z78 D6 (run DT 16:25:09-21: the one-leg trip's own chain, 2.1-2.2 s on the client tick at each landing): an order's
     * own chain on the worker - the same protocol as the legs (snapshot, the live check, the kept applied result, the drop
     * cap's stand); the chain, or the thinking stand (NeedChain.thinking) while the worker resolves.
     */
    @Override
    public NeedChain.Chain own(String key, BatchWay.OwnAsk own, NeedChain.World w) { return ask(key, null, Set.of(), own, w).chain(); }

    /** The request here, on the client tick (rule 7: the worker threw): the legs, or the own chain as legs. */
    private static NeedChain.Legs here(Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w) {
        if (own != null) return new NeedChain.Legs(own.resolve(w), Map.of(), -1);
        return NeedChain.keepingFuel(kept, () -> NeedChain.resolvePlaybookLegs(pb, w));
    }

    /**
     * job-planner-stick, review round 2: a TAKEN answer was resolved on the facts before the last change, so it is the
     * stale one by exactly that change (a stand taken with the last walk still computing stayed the answer with every
     * walk priced). It is the answer only UNTIL a result resolved on the live facts lands: while it holds on the facts of
     * its take, a request on the live facts is out ({@link #ask0} submits it) and the taken answer stands in for the
     * thinking stand. A result that holds replaces it; a fact moved since the take ends it.
     */
    private NeedChain.Legs ask(String key, Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w) {
        Map<PlanNodes.Fact, Object> live = new HashMap<>();
        NeedChain.Legs l = ask0(key, pb, kept, own, w, live);
        if (!NeedChain.thinking(l.chain())) return l;
        NeedChain.Legs t = taken(states.get(key), pb, kept, own, w, live);
        if (t != null) return t;
        NeedChain.Legs k = standIn(states.get(key), pb, kept, own, w, live);
        return k != null ? k : l;
    }

    /**
     * todo 6 (design 06 B.4, planner.offers; game 2026-12-20 iron: the trip stood 6 min on "the planner waits on its
     * answer" while the background answers kept dropping): the answer last applied for this very request keeps running
     * while the planner thinks - each tick it is checked by the gap check against the facts now; while it holds it is
     * served, the background answer only replaces it when one holds. A stale one is let go (the stand, as before).
     */
    private NeedChain.Legs standIn(State s, Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w, Map<PlanNodes.Fact, Object> live) {
        if (s == null || s.applied == null || s.appliedLive != null || io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.offers") == 0) return null;
        if (!(Deep.equal(pb, s.appliedPb) && Deep.equal(kept, s.appliedKept) && Deep.equal(own, s.appliedOwn))) return null;
        FactKinds.Progress pr = progressNow();
        rebase(s, w, live, pr);
        Verdict vd = epochHolds(s.applied, w) ? judge(s.applied, w, live, s.progressBase, s.progressBag, pr, true) : new Verdict(List.of("game data"), List.of(), List.of());
        s.lastProgress = union(s.lastProgress, vd.progressFacts());
        if (!vd.kept()) {
            if (takeIfWorks()) log.accept("planner: the answer standing in stopped working: " + vd.stale().get(0));
            s.applied = null;
            return null;
        }
        s.applied.read().runEffects(w.path());
        kepts++;
        long v = s.applied.job().version();
        served(v, true, "planner answer " + v + " standing in while the planner thinks (" + (takeIfWorks() ? "it still works" : "its facts hold by the gap check") + ")");
        return NeedChain.fresh(s.applied.legs());
    }

    /** The taken answer of {@code s} for this request while the facts stay as they were at its take; null: none, or ended (forgotten). */
    private NeedChain.Legs taken(State s, Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w, Map<PlanNodes.Fact, Object> live) {
        if (s == null || s.applied == null || s.appliedLive == null) return null;
        if (!(Deep.equal(pb, s.appliedPb) && Deep.equal(kept, s.appliedKept) && Deep.equal(own, s.appliedOwn))) return null;
        long c0 = System.nanoTime();
        List<String> changed = epochHolds(s.applied, w) ? verdict(s.applied, w, live, s.appliedLive, s.appliedBag, progressNow()).stale() : List.of("game data");
        io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.split("check", System.nanoTime() - c0);
        if (!changed.isEmpty()) {
            s.applied = null;
            s.appliedLive = null;
            s.appliedBag = null;
            return null;
        }
        s.applied.read().runEffects(w.path());
        kepts++;
        long v = s.applied.job().version();
        served(v, false, "planner answer " + v + " taken stale (rule 7), standing in");
        return NeedChain.fresh(s.applied.legs());
    }

    private NeedChain.Legs ask0(String key, Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w, Map<PlanNodes.Fact, Object> live) {
        State s = states.computeIfAbsent(key, k -> new State());
        PlannerWorker.Done d = worker.poll(key);
        if (d != null) s.ready = d;
        boolean same = s.version >= 0 && Deep.equal(pb, s.pb) && Deep.equal(kept, s.kept) && Deep.equal(own, s.own);
        String cause = same ? "again" : s.keys.isEmpty() ? "first" : s.applied == null && s.forgot ? "failed step" : "new request";    // todo 6b B0
        PlannerWorker.Done r = s.ready;
        s.ready = null;
        if (r != null && same && r.job().version() == s.version) {
            if (r.error() != null) {
                io.github.mojolowjo.entropybot.Quiet.warn("PlannerPort.legs: the worker's resolve of " + key + " threw", r.error());
                s.version = -1;
                s.dropsInRow = 0;
                if (r.error() instanceof RuntimeException) {
                    // rule 7: the worker could not resolve it - said, and resolved here as before D6
                    log.accept("planner: the trip " + key + " could not be resolved off the render thread (" + r.error() + "): resolved on the client tick");
                    NeedChain.Legs h = here(pb, kept, own, w);
                    served(++version, true, "an answer resolved on the client tick (" + version + ")");
                    return h;
                }
                // review: a stack overflow or out of memory is not tried again on the render thread (its stack is the smaller):
                // the trip fails with the reason, said loud; a new request (a changed fact) asks the worker again
                String why = "the planner could not resolve the trip off the render thread (" + r.error() + "; rule 7)";
                log.accept("planner: trip " + key + ": " + why);
                return new NeedChain.Legs(new NeedChain.Chain(List.of(), 0, NeedChain.PLAYBOOK + ": " + why, false, why), Map.of(), -1);
            }
            long t0 = System.nanoTime();
            var laps = io.github.mojolowjo.entropybot.aa.core.TickLaps.AA;
            // review: a result priced in other game data (items, tiers, Tuning, the loot book) than the snapshot's and the live
            // one's - changed while it thought - is dropped as any changed fact
            boolean data = epochHolds(r, w);
            Verdict vd = data ? judge(r, w, live, null, null, progressNow(), false) : new Verdict(List.of("game data (items, tiers, Tuning or the loot book changed while it thought)"), List.of(), List.of());
            List<String> changed = vd.stale();
            laps.split("check", System.nanoTime() - t0);
            vd.changes().forEach((k, n) -> changesByKind.merge(k, n, Integer::sum));       // todo 6b B0: every change a worker answer met
            boolean fetchRound = false;
            for (String c : changed) fetchRound |= c.startsWith(MISS);
            // todo 13 part F (armor 13 game: 428 fetch asks, the same "(41 keys kept)" round again and again): a fetch round's
            // read set is what the resolve read with facts missing - a branch it could not see into. Its keys are added to the
            // copy's keys, never put in their place, so the next round holds both sides and the rounds settle; an answer that
            // is taken or dropped for a moved fact starts the keys again from its own read set
            s.keys = fetchRound && !s.keys.isEmpty() ? union(new java.util.HashSet<>(s.keys), r.read().facts().keySet()) : r.read().facts().keySet();
            // job-freeze (run JAP: 293 results in a row dropped, the trip stood 2:28 until it parked): results dropped
            // planner.dropsBeforeTake times in a row - this answer is taken, said once (rule 7: a planner that cannot
            // settle says so and acts). A fetch (a fact the snapshot lacked) is never counted: its next round settles it.
            // job-planner-stick (w097): counted whatever the changed fact is - reasons that rotate never reached the take
            String why = null, first = null;
            for (String c : changed) if (!c.startsWith(MISS)) { why = reason(c); first = c; break; }
            s.dropReason = why;
            s.sameDropsInRow = why == null ? 0 : s.sameDropsInRow + 1;
            // todo 13: with planner.takeIfWorks the rule-7 take is gone - an answer that works is taken, one that does not never is
            // review (Sonnet 1, finding 1): an answer with no steps keeps the old rule, its rule-7 take included
            boolean take = (!takeIfWorks() || !hasSteps(r)) && why != null && s.sameDropsInRow > dropsBeforeTake();
            if (take) {
                log.accept("planner: trip " + key + ": the facts kept changing " + (s.sameDropsInRow - 1) + " times (last: " + first
                        + "); this answer is taken (rule 7)");
                takes++;
                s.dropReason = null;
                s.sameDropsInRow = 0;
            }
            // 13 addendum 1: a stand whose price landed while the planner thought waits for nothing - it goes around, never applied
            // (a stand that waits on two walks: the second landing). Bounded (a price searched again and again): then it is applied
            boolean late = door() && !take && changed.isEmpty() && s.lateInRow < ROUNDS && stands(r) && !settled(r, live, null).isEmpty();
            if ((changed.isEmpty() || take) && !late) {
                long a0 = System.nanoTime();
                r.read().runEffects(w.path());
                laps.split("apply", System.nanoTime() - a0);
                if (!take && vd.notes().isEmpty()) sayGap(key, r.job().version(), vd);    // todo 6 (a note is said when it asks again)
                s.applied = r;
                s.standAsked = Set.of();
                s.lateInRow = 0;
                resetProgress(s);
                s.appliedLive = take ? new HashMap<>(live) : null;     // job-planner-stick: a taken answer is kept on the facts it was taken on
                s.appliedBag = take ? startBag(r.job(), w) : null;
                s.appliedPb = pb;
                s.appliedKept = Set.copyOf(kept);
                s.appliedOwn = own;
                lastApplyNs = System.nanoTime() - t0;
                lastResolveNs = r.resolveNs();
                lastStats = r.read().stats();
                resolves++;
                s.version = -1;                                  // applied: the next ask is a new request
                s.dropsInRow = 0;
                if (!take) { s.dropReason = null; s.sameDropsInRow = 0; }
                long v = r.job().version();
                int moved = moved(vd);
                s.takenMoved = moved > 0 ? moved + " moved fact" + (moved == 1 ? "" : "s") + " (first: " + firstMoved(vd) + ")" : null;
                if (moved > 0) { takenMoved++; FactKinds.Progress tp = progressNow(); s.takenRun = tp.runId(); s.takenIndex = tp.index(); }
                if (moved > 0) log.accept("planner: trip " + key + ": answer " + v + " taken: it works; " + moved + " fact" + (moved == 1 ? "" : "s")
                        + " moved while it thought (first: " + firstMoved(vd) + ")");
                served(v, !take, take ? "planner answer " + v + " taken stale (rule 7)" : moved > 0 ? "planner answer " + v + " (works; " + moved + " facts moved while it thought)" : "planner answer " + v);
                return r.legs();
            }
            String said = null;
            FactKinds.Kind saidKind = FactKinds.Kind.OTHER;
            for (int i = 0; i < changed.size(); i++) if (!changed.get(i).startsWith(MISS)) { said = changed.get(i); saidKind = vd.staleKind(i); break; }
            if (late) {
                s.lateInRow++;
                cause = STAND_PRICE;
                log.accept("planner: trip " + key + ": answer " + r.job().version() + " stands for a price that landed while it thought: asked again");
            } else if (said != null) {
                drops++;
                dropsByKind.merge(saidKind, 1, Integer::sum);
                cause = "stale";
                log.accept("planner: trip " + key + ": re-planned while thinking: " + said + (changed.size() > 1 ? " (+" + (changed.size() - 1) + " more)" : ""));
            } else {
                fetches++;
                cause = "fetch";
                // todo 13 A2 (design: report the top fetch fields before Part F): which facts the copy lacked
                Map<String, Integer> fields = new java.util.TreeMap<>();
                for (String c : changed) if (c.startsWith(MISS)) {
                    String rest = c.substring(MISS.length());
                    int sp = rest.indexOf(' ');
                    fields.merge(sp < 0 ? rest : rest.substring(0, sp), 1, Integer::sum);
                }
                fields.forEach((k, n) -> fetchFields.merge(k, n, Integer::sum));
                log.accept("planner: trip " + key + ": fetch round: " + fields + (s.keys.isEmpty() ? " (no keys kept)" : " (" + s.keys.size() + " keys kept)"));
            }
            // review (rule 14, rule 15): the rounds are counted against a structural cap, never a price. Run DR round (manager
            // 2026-10-27; runs DQ/DR: the fallback's full resolve on the client tick was the 870 ms tick, 16 of them in DR):
            // past it the trip is never resolved on the client tick - it stands with the reason (rule 22; its leaf is "not
            // priced yet", rule 15), said loud once a streak, and asks the worker again as on any drop
            s.waitWords = "thinking: " + (data ? r.read().dirty(live, startBag(r.job(), w)) + " nodes dirty" : "the game data changed");
            if (!late && ++s.dropsInRow >= ROUNDS) {
                // review (b): nothing else bounds this stand (its AwaitPaths re-prices every pathCost.firstAnswerWaitS, a price
                // fact, never a park) - the reason is said again every RESAY_S while the streak lasts
                long now = tick.getAsLong();
                if (s.dropsInRow == ROUNDS || now - s.capSaidAt >= RESAY_S * io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS) {
                    log.accept("planner: trip " + key + ": " + s.dropsInRow + " results in a row dropped (the facts kept changing while it thought; last: "
                            + changed.get(0) + "): the trip stands until a result holds (rule 22; rule 15: never a stale price)");
                    if (s.dropsInRow == ROUNDS) caps++;
                    s.capSaidAt = now;
                }
                s.waitWords = "thinking: the facts keep changing while it thinks (" + s.dropsInRow + " results in a row dropped; last: " + changed.get(0) + ")";
            }
        } else if (same && worker.busy(key)) {
            // 13 addendum 2: the wait for an answer asked after a failure is never silent. The request is still on the worker:
            // asking it again would only throw that work away, so the wait is said (once per request)
            long waited = tick.getAsLong() - s.askedTick;
            if (s.saidWait != s.version && waited >= io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.offerEveryS") * io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS) {
                s.saidWait = s.version;
                log.accept("planner: trip " + key + ": answer " + s.version + " is still being thought after "
                        + Math.round(waited / (double) io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS) + " s (" + s.waitWords + ")");
            }
            return NeedChain.thinking(s.waitWords);               // the request is being resolved: the stand goes on
        } else if (!same) {
            // 0.39.z78 D6 (run DP: a worker result re-priced the trip, the re-price asked the worker again, its result
            // re-priced the trip - 435 trip lines, a stand every ~250 ms): the result last applied for this very request
            // (the same playbook, the same kept fuels) is checked live first; while every fact it read holds it is the answer
            // again (its effects run again, fresh step objects: as a resolve now would give) - no worker round, no stand
            // review round 2: a TAKEN answer (appliedLive) is never the kept one here - the request goes out on the live
            // facts and the taken answer stands in until its result lands (ask, taken)
            if (s.applied != null && s.appliedLive == null && !worker.busy(key) && Deep.equal(pb, s.appliedPb) && Deep.equal(kept, s.appliedKept) && Deep.equal(own, s.appliedOwn)) {
                long c0 = System.nanoTime();
                FactKinds.Progress pr = progressNow();
                rebase(s, w, live, pr);
                Verdict vd = epochHolds(s.applied, w) ? judge(s.applied, w, live, s.progressBase, s.progressBag, pr, true) : new Verdict(List.of("game data"), List.of(), List.of());
                s.lastProgress = union(s.lastProgress, vd.progressFacts());
                io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.split("check", System.nanoTime() - c0);
                long v = s.applied.job().version();
                boolean news = vd.noteKinds().contains(FactKinds.Kind.NEWS);
                // 13 addendum 1 (coal 2 2026-12-21 23:34:40: the price landed after 0.6 s, the bot stood 30 s): a stand whose price
                // landed has nothing left to wait for - each landing asks at once, whatever was asked before
                Set<PlanNodes.Fact> due = door() && vd.kept() && (pr.running() instanceof io.github.mojolowjo.entropybot.aa.moves.Step.AwaitPaths || !pr.healthy() && stands(s.applied))
                        ? new java.util.HashSet<>(settled(s.applied, live, s.progressBase)) : new java.util.HashSet<>();
                due.removeAll(s.standAsked);
                boolean landed = !due.isEmpty();
                boolean ask = landed || !vd.notes().isEmpty() && v != s.notedVersion;
                if (vd.kept() && (!ask || !pace(s, pr, news, landed, vd))) {
                    long a0 = System.nanoTime();
                    s.applied.read().runEffects(w.path());
                    io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.split("apply", System.nanoTime() - a0);
                    kepts++;
                    served(v, true, "planner answer " + v + " (kept: its facts hold" + (vd.ignored().isEmpty() && vd.notes().isEmpty() ? "" : " by the gap check") + ")");
                    return NeedChain.fresh(s.applied.legs());
                }
                s.keys = s.applied.read().facts().keySet();
                if (vd.kept()) {
                    // todo 6 (design A.2 note, B.4 offer): kept, and the planner asked again in the background - once per
                    // answer; this answer stands in (standIn) until one that holds lands
                    sayGap(key, v, vd);
                    s.notedVersion = v;
                    s.standAsked = union(s.standAsked, due);
                    cause = door() && s.paceCause != null ? s.paceCause
                            : vd.noteKinds().contains(FactKinds.Kind.NEWS) ? "news" : !vd.noteKinds().isEmpty() && vd.noteKinds().stream().allMatch(k -> k == FactKinds.Kind.AWAITED) ? "awaited" : "notes";
                } else {
                    if (takeIfWorks()) log.accept("planner: trip " + key + ": answer " + v + " stopped working: " + vd.stale().get(0));
                    s.applied = null;
                    cause = takeIfWorks() ? "broken" : "stale";
                }
            }
            s.dropsInRow = 0;
            s.dropReason = null;
            s.sameDropsInRow = 0;
            s.waitWords = s.keys.isEmpty() ? "thinking: the first resolve of this trip" : "thinking: a new request for this trip";
        }
        long t0 = System.nanoTime();
        s.pb = pb;
        s.kept = Set.copyOf(kept);
        s.own = own;
        s.version = ++version;
        s.askedTick = tick.getAsLong();
        PlannerSnapshot snap = PlannerSnapshot.take(w, s.keys, live, s.version, tick.getAsLong());
        worker.submit(new PlannerWorker.Job(key, s.version, pb, s.kept, snap, own));
        asksByCause.merge(cause, 1, Integer::sum);
        if (door()) {
            // todo 13 D1: every ask is "the last ask" of the pace - the next note waits for a step's end, news or the timer
            // from here, not from the last background one (an answer just asked for is the plan at this step)
            FactKinds.Progress pr = progressNow();
            s.bgRun = pr.runId();
            s.bgIndex = pr.index();
            s.lastBgAskTick = tick.getAsLong();
        }
        s.forgot = false;
        sayCounts();
        lastSnapNs = System.nanoTime() - t0;
        io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.split("snapshot", lastSnapNs);
        return NeedChain.thinking(s.waitWords);
    }

    /** job-freeze: results dropped in a row for one reason before the next is taken (Tuning planner.dropsBeforeTake). */
    static int dropsBeforeTake() { return Math.max(1, (int) Math.round(io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.dropsBeforeTake"))); }

    /** job-freeze: a drop's reason - the changed fact's field and key, the text before its ": old -> new" (pure). */
    static String reason(String changed) {
        int i = changed.indexOf(": ");
        return i < 0 ? changed : changed.substring(0, i);
    }

    /** The start of a changed fact the snapshot did not have (a fetch: the next snapshot carries it, nothing is said). */
    static final String MISS = "not in the snapshot: ";

    /** The facts and bag words of {@code r}'s resolve that differ on {@code w} now (asked once each, answers kept in {@code live}). */
    static List<String> check(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live) { return check(r, w, live, null, null); }

    /**
     * job-planner-stick: {@link #check(PlannerWorker.Done, NeedChain.World, Map)} for a result that was TAKEN - a fact in
     * {@code base} (the live answers at the take) is compared with that answer, never with the one the resolve read (the
     * take said those differ and took it), and a bag that differs from the one the resolve read with {@code baseBag} (the
     * live bag at the take); null: every fact and the bag against the resolve's own. A fact already in {@code live}
     * (asked this tick) is not asked again.
     */
    static List<String> check(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live, Map<PlanNodes.Fact, Object> base, Map<String, Integer> baseBag) {
        return verdict(r, w, live, base, baseBag).stale();
    }

    /**
     * todo 6 (gap check, design 06 A.2): a kept answer against the facts now. {@code stale}: the changes that drop it - a fact
     * of the winning plan, the bag, a fact of a way that lost by under {@code planner.gapS} (it could win now); {@code notes}:
     * changes that keep it but ask the planner again in the background - a way whose loss was not known (rule 15) or a source
     * seen for the first time; {@code ignored}: changes of ways that lost by the margin or more, and feet moves under the
     * smallest loss's walk (each "field: old -> new (why)").
     */
    public record Verdict(List<String> stale, List<String> notes, List<String> ignored, List<FactKinds.Kind> staleKinds,
                          List<FactKinds.Kind> noteKinds, Map<FactKinds.Kind, Integer> changes, Set<PlanNodes.Fact> progressFacts) {
        public Verdict(List<String> stale, List<String> notes, List<String> ignored) { this(stale, notes, ignored, List.of(), List.of(), Map.of(), Set.of()); }

        public boolean kept() { return stale.isEmpty(); }

        /** todo 6b: the kind of the i-th stale line (OTHER where not known: game data, the bag). */
        public FactKinds.Kind staleKind(int i) { return i < staleKinds.size() ? staleKinds.get(i) : FactKinds.Kind.OTHER; }
    }

    static Verdict verdict(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live, Map<PlanNodes.Fact, Object> base, Map<String, Integer> baseBag) {
        return verdict(r, w, live, base, baseBag, FactKinds.Progress.NONE);
    }

    /**
     * todo 6b (design 06b B0): {@link #verdict(PlannerWorker.Done, NeedChain.World, Map, Map, Map)} with what the bot is
     * doing now - each changed fact's line names its kind ("field key [KIND]: what differs", FactKinds), the kinds are
     * counted. The sorting is item 06's.
     */
    static Verdict verdict(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live, Map<PlanNodes.Fact, Object> base, Map<String, Integer> baseBag,
                           FactKinds.Progress p) {
        List<String> out = new ArrayList<>(), notes = new ArrayList<>(), ignored = new ArrayList<>();
        List<FactKinds.Kind> outKinds = new ArrayList<>(), noteKinds = new ArrayList<>();
        Map<FactKinds.Kind, Integer> changes = new java.util.EnumMap<>(FactKinds.Kind.class);
        int[] feetThen = r.job().snap() == null ? null : r.job().snap().feet();
        Set<PlanNodes.Fact> progressFacts = new java.util.HashSet<>();
        boolean cell = usesSurfaceCell(r);                               // item 25: the surface fact matters as far as the result used it
        boolean gaps = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.gapCheck") != 0;
        PlanNodes.FactNodes nodes = r.read().nodes();
        for (var e : r.read().facts().entrySet()) {
            PlanNodes.Fact f = e.getKey();
            Object now = live.containsKey(f) ? live.get(f) : timedAsk(w, f);
            live.put(f, now);
            Object kept = base != null && base.containsKey(f) ? base.get(f) : PlanNodes.unboxed(e.getValue());
            if (same(f, kept, now, cell)) continue;
            // D11 fix probe (run FF: 6,801 "surface" drops the log could not explain - the fact's key alone was said): old -> new
            boolean copied = r.job().snap().copied(f);
            FactKinds.Kind kind = FactKinds.kindOf(f, kept, now, feetThen, p, nodes.minGap());
            changes.merge(kind, 1, Integer::sum);
            String line = (copied ? "" : MISS) + f.field() + (f.key() == null ? "" : " " + f.key()) + " [" + kind + "]: " + String.join(", ", FactKinds.fieldDiff(kept, now));
            // todo 6b B2 (design parts 1, 2): the bot's own position and a number too small to flip the pick are never news -
            // ignored for winner and loser facts alike, before the gap check
            // todo 6b B5 (design part 3; 06 runs: "uses wooden_pickaxe: none -> 59" right after the bot made it, the tree it
            // cut): the running step's own effects are expected - ignored, rebased at the step's end
            if (copied && kind == FactKinds.Kind.PROGRESS) {
                ignored.add(line + " (the running step's own progress)");
                progressFacts.add(f);
                continue;
            }
            if (copied && (kind == FactKinds.Kind.POSITION || kind == FactKinds.Kind.SMALL)) {
                ignored.add(line + " (" + FactKinds.ignoredWords(kind, f, kept, now, feetThen, p, nodes.minGap()) + ")");
                continue;
            }
            // todo 6b B4 (design part 4; armor 06: "price: COMPUTING -> PRICED -> COMPUTING (queued)"): a price the answer
            // waited for that landed asks the planner again in the background, the answer stays; one being searched again
            // (the bot moved off its path) keeps the price read
            if (copied && kind == FactKinds.Kind.AWAITED) {
                if (kept instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer a && now instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer b
                        && FactKinds.searchedAgain(a, b)) ignored.add(line + " (price being searched again; the read price is kept)");
                else { notes.add(line + " (the price it waited for landed)"); noteKinds.add(kind); }
                continue;
            }
            // review 2: the feet bound is the drift from where the answer was priced (its own read), never from a rebased take
            Object from = "feet".equals(f.field()) ? PlanNodes.unboxed(e.getValue()) : kept;
            switch (copied && gaps ? gapSort(f, from, now, nodes) : Sort.STALE) {
                case STALE -> { out.add(line); outKinds.add(kind); }
                case NOTE -> { notes.add(line + " (" + gapWords(nodes.loser(f), f, kept, now) + ")"); noteKinds.add(kind); }
                case IGNORED -> ignored.add(line + " (" + gapWords(nodes.loser(f), f, kept, now) + ")");
            }
        }
        // job-own-aside-worker: an own chain read the bag less its held -d amount (PlannerWorker.resolve): compared like with like
        Map<String, Integer> start = startBag(r.job(), w);
        String bag = r.read().bagChanged(start);
        if (bag != null && baseBag != null && start.equals(baseBag)) bag = null;      // the bag of the take, unchanged since
        if (bag != null && io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.ownProgress") != 0) {
            // todo 6b B5 (design part 3.3): word by word - the running step's own items are progress, a gain nobody planned
            // is news (kept, asked again), a loss drops the answer; a change of the bag past its base (a step end) only
            Map<String, int[]> diffs = r.read().bagDiffs(start);
            Set<String> mine = p != null && p.healthy() ? FactKinds.progressItems(p) : Set.of();
            boolean any = false;
            for (var d : diffs.entrySet()) {
                int then = d.getValue()[0], now = d.getValue()[1];
                if (baseBag != null && baseBag.containsKey(d.getKey())) {     // review 1: a word rebased at a step end
                    Integer b = baseBag.get(d.getKey());
                    if (java.util.Objects.equals(b, start.getOrDefault(d.getKey(), 0))) continue;     // as at the base
                    then = b == null ? 0 : b;
                }
                any = true;
                String line = "bag " + d.getKey();
                if (mine.contains(FactKinds.word(d.getKey()))) {
                    progressFacts.add(new PlanNodes.Fact(BAG, d.getKey()));
                    ignored.add(line + " [PROGRESS]: " + then + " -> " + now + " (the running step's own progress)");
                    changes.merge(FactKinds.Kind.PROGRESS, 1, Integer::sum);
                } else if (now > then) {
                    notes.add(line + " [NEWS]: " + then + " -> " + now + " (an unexpected gain)");
                    noteKinds.add(FactKinds.Kind.NEWS);
                    changes.merge(FactKinds.Kind.NEWS, 1, Integer::sum);
                } else {
                    out.add(line + " [OTHER]: " + then + " -> " + now);
                    outKinds.add(FactKinds.Kind.OTHER);
                    changes.merge(FactKinds.Kind.OTHER, 1, Integer::sum);
                }
            }
            if (!any && diffs.isEmpty()) {                 // a change no word names (design 3.1: the fallback, stale as today)
                out.add(bag);
                outKinds.add(FactKinds.Kind.OTHER);
                changes.merge(FactKinds.Kind.OTHER, 1, Integer::sum);
            }
        } else if (bag != null) {
            out.add(bag);
            outKinds.add(FactKinds.Kind.OTHER);
            changes.merge(FactKinds.Kind.OTHER, 1, Integer::sum);
        }
        return new Verdict(out, notes, ignored, outKinds, noteKinds, changes, progressFacts);
    }

    /** todo 6: what one changed fact does to a kept answer. */
    enum Sort { STALE, NOTE, IGNORED }

    /**
     * todo 6 (design 06 A.2, A.3; pure): a changed fact of the winning plan is stale - but the feet, moved less than the
     * walk of half the smallest known loss on the winning path (a move of d blocks changes any walk by at most d blocks'
     * walk, the winner's and a loser's each), never under {@code planner.feetSlack}; a fact only losing ways read: stale
     * when one lost by under {@code planner.gapS}, else a note when something new was seen there or a loss was not known,
     * else ignored.
     */
    static Sort gapSort(PlanNodes.Fact f, Object kept, Object now, PlanNodes.FactNodes nodes) {
        PlanNodes.Gap g = nodes.loser(f);
        if (g == null) {
            if ("feet".equals(f.field()) && kept instanceof int[] a && now instanceof int[] b && a.length >= 3 && b.length >= 3
                    && dist(a, b) <= feetBound(nodes.minGap())) return Sort.IGNORED;
            // game 2026-12-20 (iron, first 9 min: 53 of 178 drops "estimate [1, 75, -1]: 0.62 -> 0.55", the need's ranking
            // reads Baritone's estimate FROM THE FEET): the same bound in seconds - a feet move under the bound changes an
            // estimate by at most that walk; a change past it (or to or from not known) is stale
            if ("estimate".equals(f.field()) && kept instanceof Number a && now instanceof Number b && Double.isFinite(a.doubleValue())
                    && Double.isFinite(b.doubleValue()) && Math.abs(a.doubleValue() - b.doubleValue()) <= estimateBound(nodes.minGap())) return Sort.IGNORED;
            return Sort.STALE;
        }
        if (g.minKnown() < gapS()) return Sort.STALE;
        if (g.unknown() || newSeen(f, kept, now) || closes(kept, now, g.minKnown() - gapS())) return Sort.NOTE;
        return Sort.IGNORED;
    }

    /**
     * todo 6 review 1: a change that might let a loser win by the margin - a walk price or estimate cheaper by more than
     * {@code room} seconds (its loss less the margin), a priced walk that was not priced, a seen spot that was not there
     * (by place, step 05's rule): a note (the answer stays, the planner is asked again), never ignored. Pure.
     */
    static boolean closes(Object kept, Object now, double room) {
        if (kept instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer a && now instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer b) {
            if (b.walk() == null) return false;
            if (a.walk() == null) return true;
            return a.walk().seconds() - b.walk().seconds() > room;
        }
        if (kept instanceof Number a && now instanceof Number b) return a.doubleValue() - b.doubleValue() > room;
        if (kept instanceof List<?> a && now instanceof List<?> b) {
            for (Object o : b) {
                if (!(o instanceof NeedChain.Spot x)) continue;
                boolean there = false;
                for (Object k : a) if (k instanceof NeedChain.Spot y && y.x() == x.x() && y.y() == x.y() && y.z() == x.z()) { there = true; break; }
                if (!there) return true;
            }
        }
        return false;
    }

    /** todo 6 (design A.3): the feet move tolerated with the smallest loss {@code minGap} (NaN: none known): its walk halved, at least planner.feetSlack. */
    static double feetBound(double minGap) {
        double slack = io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.feetSlack");
        if (Double.isNaN(minGap) || !(minGap > 0)) return slack;
        double perBlock = io.github.mojolowjo.entropybot.aa.brain.Unit.seconds(1);
        return perBlock > 0 ? Math.max(slack, minGap / (2 * perBlock)) : slack;
    }

    /** The estimate change tolerated: the feet bound's walk in seconds (half the smallest loss, at least planner.feetSlack blocks' walk). */
    static double estimateBound(double minGap) { return feetBound(minGap) * io.github.mojolowjo.entropybot.aa.brain.Unit.seconds(1); }

    private static double dist(int[] a, int[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** todo 6 (design A.2): a seen list that was empty and is not now - something new appeared (a fresh think, never ignored). */
    static boolean newSeen(PlanNodes.Fact f, Object kept, Object now) {
        return "seen".equals(f.field()) && (kept == null || kept instanceof List<?> a && a.isEmpty()) && now instanceof List<?> b && !b.isEmpty();
    }

    /** todo 6: the seconds a gap-check line is said with. */
    static double gapS() { return io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.gapS"); }

    private static String gapWords(PlanNodes.Gap g, PlanNodes.Fact f, Object kept, Object now) {
        if (g == null) return "feet".equals(f.field()) ? "the feet moved under the smallest loss's walk" : "an estimate from the feet moved under the smallest loss's walk";
        String lost = Double.isInfinite(g.minKnown()) ? "" : "lost by " + Math.round(g.minKnown()) + " s";
        if (newSeen(f, kept, now)) return "seen for the first time" + (lost.isEmpty() ? "" : ", " + lost);
        if (g.unknown()) return (lost.isEmpty() ? "" : lost + "; ") + "a way's loss not known";
        return "only ways that lost read it, " + lost + " (planner.gapS " + Math.round(gapS()) + ")";
    }

    /** todo 6: kept answers by the gap check (any change ignored), answers kept with a note (asked again), probe counts. */
    private long gapKept, gapNotes;

    /** todo 6: the one line of a kept answer whose changes the gap check left out (rule 7: said with the numbers). */
    private void sayGap(String key, long version, Verdict v) {
        if (v.ignored().isEmpty() && v.notes().isEmpty()) return;
        if (!v.notes().isEmpty()) gapNotes++;
        else gapKept++;
        log.accept("planner: trip " + key + ": answer " + version + " kept by the gap check: "
                + (v.ignored().isEmpty() ? "" : v.ignored().size() + " change(s) left out (" + v.ignored().get(0) + ")")
                + (v.ignored().isEmpty() || v.notes().isEmpty() ? "" : "; ")
                + (v.notes().isEmpty() ? "" : v.notes().size() + " note(s), the planner is asked again (" + v.notes().get(0) + ")"));
    }

    /**
     * job-own-aside-worker: the bag a result of {@code j} is checked against, the one its resolve would start from now -
     * {@code w}'s live bag for the trip's legs, that bag less the order's own held -d amount (OwnAsk.bagLess, as
     * PlannerWorker.resolve gives it) for an own chain. Review (key order): lowered in the live order, never through a World
     * made again (OwnAsk.pricedOn: Map.copyOf re-orders the keys, and the scans and the whole bag are compared in order).
     */
    static java.util.LinkedHashMap<String, Integer> startBag(PlannerWorker.Job j, NeedChain.World w) {
        java.util.LinkedHashMap<String, Integer> live = NeedChain.liveBag(w);
        return j == null || j.own() == null ? live : j.own().bagLess(live);
    }

    /** structural: a fact's value in the drop line is cut past this many characters (a list of cells can run long) */
    static final int BRIEF = 160;

    /** A fact's value for the drop line: arrays by content, anything else its own text, cut at {@link #BRIEF}. */
    static String brief(Object v) {
        String s = v == null ? "null" : v instanceof int[] a ? java.util.Arrays.toString(a) : v instanceof Object[] a ? java.util.Arrays.deepToString(a) : v.toString();
        return s.length() <= BRIEF ? s : s.substring(0, BRIEF) + "...";
    }

    /** 0.39.z78 D6 (run DQ: the check and the snapshot at 100-160 ms): one live fact ask, its time told to the aatick line by field. */
    static Object timedAsk(NeedChain.World w, PlanNodes.Fact f) {
        var laps = io.github.mojolowjo.entropybot.aa.core.TickLaps.AA;
        long t0 = laps.now();
        Object v = NeedChain.ask(w, null, f);
        if (t0 != 0) laps.ask(f.field(), laps.now() - t0);
        return v;
    }

    /**
     * 0.39.z78 D6 (run DP: 25 drops "re-planned while thinking: held"): a kept answer and the live one agree. The holds are
     * the batch's holds, the same set whoever of its orders asks, each asker's own first (BatchWay.trip; its trip key reads them
     * as a set): compared as a set. Everything else by value.
     * <p>job-planner-stick (worlds run 2, w079: 104 drops "held", the list flipping between two forms on alternate rounds):
     * a held line is "key: why" (World#withoutSources) and the why of one key differs with the order that asks - the
     * learner reads its own reason, every other order the world fact's ("... (a world fact: X learned it at ...)",
     * WorldFacts.text). Review round 2: the planner does read a held reason (NeedChain: BandEnd.heldColumn takes the dig
     * column from it), so the reason is compared too - only the world fact's appended words (who learned it and where:
     * WorldFacts.bare) are left out, the lines as a set ({@link #heldLines}).
     */
    static boolean same(PlanNodes.Fact f, Object kept, Object now) { return same(f, kept, now, true); }

    /**
     * Queue item 25 (runs FG 655, FP 3,936 "surface" drops; FP: 176 results in a row dropped, 127 stands past the cap, the
     * own trips starved for minutes): the live surface fact moves with every block the bot walks (its distance, the nearest
     * sky cell), but a result that walks to no surface cell used only whether the bot is UNDER ground ({@code usesCell} false:
     * no ToSurface step in it) - two surface facts with the same under-ground state are the same for it; a result with a walk
     * up ({@code usesCell}) compares the cell, the depth, the hole and the floor, never the straight distance (rule 14: rough).
     */
    static boolean same(PlanNodes.Fact f, Object kept, Object now, boolean usesCell) {
        if ("held".equals(f.field()) && kept instanceof List<?> a && now instanceof List<?> b) return heldLines(a).equals(heldLines(b));
        if ("surface".equals(f.field()) && kept instanceof NeedChain.Surface a && now instanceof NeedChain.Surface b) return sameSurface(a, b, usesCell);
        if ("price".equals(f.field()) && kept instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer a
                && now instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer b) return samePrice(a, b);
        boolean strict = Deep.equal(kept, now);
        if (strict || io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.factsNoPosition") == 0) return strict;
        boolean place = samePlace(f.field(), kept, now);
        if (place) {
            IGNORED.merge(f.field(), 1, Integer::sum);
            LOG.debug("[entropybot] planner: position-only change ignored: {}", f.field());
        }
        return place;
    }

    /** todo 5: the position-only changes left out of the check, by fact field (the probe's counter; per world: {@link #forget} clears it; a check of one answer that runs again counts again). */
    static final Map<String, Integer> IGNORED = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * todo 5 (games 2026-12-16: "re-planned while thinking" drops iron 219, coal 552 - coal's feet 377, cave 102, where 87,
     * seen 32: every one of those facts holds the bot's own position): two facts that differ by value agree when they say
     * the same about WHERE things are - the feet within {@code planner.feetSlack} (straight blocks), the where fact's feet
     * Y within it, any spot, room cell or cave with its distance from the bot left out, lists of them compared as bags (the
     * order is by distance). A block gone, a count changed, a spot new or another one picked are changes. Pure (JUnit:
     * PlannerPortSameTest).
     */
    static boolean samePlace(String field, Object a, Object b) {
        double slack = io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.feetSlack");
        if ("feet".equals(field) && a instanceof int[] x && b instanceof int[] y) {
            if (x.length != y.length || x.length < 3) return false;
            double dx = x[0] - y[0], dy = x[1] - y[1], dz = x[2] - y[2];
            return Math.sqrt(dx * dx + dy * dy + dz * dz) <= slack;
        }
        if (a instanceof io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact x && b instanceof io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact y) {
            if (x.feet() == null || y.feet() == null) return Deep.equal(x, y);
            return Math.abs(x.feet() - y.feet()) <= slack && Deep.equal(withFeet(x, null), withFeet(y, null));
        }
        return placeEqual(a, b);
    }

    private static io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact withFeet(io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact f, Integer feet) {
        return new io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact(f.kind(), f.lo(), f.hi(), f.block(), f.feature(), f.why(), f.bands(), feet);
    }

    /** todo 5: equal with every distance from the bot left out (Spot, CaveWay, Rooms; lists of them as bags). */
    static boolean placeEqual(Object a, Object b) {
        // review: the chain reads a spot's distance once as a decision - within the mine's sight it digs from here, beyond it
        // walks first (NeedChain: Step.Collect.MINE_SIGHT) - so a spot that crossed that line is a change
        if (a instanceof NeedChain.Spot x && b instanceof NeedChain.Spot y)
            return Deep.equal(noDist(x), noDist(y)) && (x.dist() > io.github.mojolowjo.entropybot.aa.moves.Step.Collect.MINE_SIGHT) == (y.dist() > io.github.mojolowjo.entropybot.aa.moves.Step.Collect.MINE_SIGHT);
        if (a instanceof NeedChain.CaveWay x && b instanceof NeedChain.CaveWay y) return Deep.equal(noDist(x), noDist(y)) && sameBag(x.more(), y.more());
        // todo 6 (game 2026-12-20, armor: 310 of 1031 drops "rooms", the cells the bot stood on growing as it walks): the
        // planner reads the cells only when placing near the bot failed here (NeedChain.roomWalk under hereFailed) -
        // with no such failure on either side the cells are not part of any answer
        if (a instanceof NeedChain.Rooms x && b instanceof NeedChain.Rooms y)
            return java.util.Objects.equals(x.hereFailed(), y.hereFailed()) && (x.hereFailed() == null || sameBag(x.cells(), y.cells()));
        // review: a list's head is the chain's first pick (the nearest, NeedChain's "first"): the same cell must head both;
        // the rest is a bag (its order is by distance)
        if (a instanceof List<?> x && b instanceof List<?> y && placeList(x) && placeList(y))
            return x.isEmpty() ? y.isEmpty() : !y.isEmpty() && placeEqual(x.get(0), y.get(0)) && sameBag(x.subList(1, x.size()), y.subList(1, y.size()));
        return Deep.equal(a, b);
    }

    /** A list of spots or caves (the facts whose order is by distance from the bot). */
    private static boolean placeList(List<?> l) {
        for (Object o : l) if (!(o instanceof NeedChain.Spot) && !(o instanceof NeedChain.CaveWay)) return false;
        return true;
    }

    /** The same elements, any order, each matched once by {@link #placeEqual}. */
    static boolean sameBag(List<?> a, List<?> b) {
        if (a.size() != b.size()) return false;
        boolean[] used = new boolean[b.size()];
        outer:
        for (Object x : a) {
            for (int i = 0; i < b.size(); i++) if (!used[i] && placeEqual(x, b.get(i))) { used[i] = true; continue outer; }
            return false;
        }
        return true;
    }

    static NeedChain.Spot noDist(NeedChain.Spot s) {
        return new NeedChain.Spot(s.x(), s.y(), s.z(), 0, s.block(), s.count(), s.gives(), s.bonusS(), s.unloaded(), s.cover(), s.coverBlock(), s.open());
    }

    static NeedChain.CaveWay noDist(NeedChain.CaveWay c) {
        return new NeedChain.CaveWay(c.x(), c.y(), c.z(), 0, c.ore(), c.family(), c.expected(), c.explored(), c.size(), c.unseenMinutes(), c.leftKeys(), c.entries(),
                List.of(), c.out(), c.inside(), c.basis(), c.passages(), c.lipOut(), c.density(), c.space());
    }

    /**
     * job-start (runs JAH 17, JAI 103, JAK 17 "re-planned while thinking: price ..."; JAK: COMPUTING -> COMPUTING with only
     * the queue words changed, each drop a new worker round while the bot stood): two answers of one walk agree for a result
     * when both are still computing - the words of why (queued, re-search waiting) do not change which way wins. A priced
     * walk is compared by value: D6's rule (D6WorkerTest, D6ReplayTest) is that an applied trip is the resolve on the facts
     * now, so a price margin would apply a stale price (rule 15). Pure.
     */
    static boolean samePrice(io.github.mojolowjo.entropybot.aa.PathPrice.Answer a, io.github.mojolowjo.entropybot.aa.PathPrice.Answer b) {
        if (a.kind() == io.github.mojolowjo.entropybot.aa.PathPrice.Kind.COMPUTING && b.kind() == a.kind()) return true;
        // job-planner-stick (worlds run 2, w079: 259 drops "price ... kind=ESTIMATED, reason=not known (timed out 31 s ago)
        // -> (timed out 34 s ago)", the same walk and seconds): an estimated walk's words carry the hold's running clock
        // (NotKnownHold.words) - for the log only; the plan reads its walk and that it is an estimate
        if (a.kind() == io.github.mojolowjo.entropybot.aa.PathPrice.Kind.ESTIMATED && b.kind() == a.kind()) return Deep.equal(a.walk(), b.walk());
        // todo 8 (review conflict 6: moving made the running walk a new question): two prices read from one kept path differ
        // only by the part of it already walked
        if (io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.priceCountdown") != 0 && a.sameWay(b)) return true;
        return Deep.equal(a, b);
    }

    /** job-planner-stick (pure): a held list as the set of its "key: why" lines, each without the world fact's appended words (WorldFacts.bare). */
    static java.util.Set<String> heldLines(List<?> held) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Object o : held) out.add(io.github.mojolowjo.entropybot.aa.brain.WorldFacts.bare(String.valueOf(o)));
        return out;
    }

    /** Item 25 (pure): two surface facts agree for a result - see {@link #same(PlanNodes.Fact, Object, Object, boolean)}. */
    static boolean sameSurface(NeedChain.Surface a, NeedChain.Surface b, boolean usesCell) {
        if (surfaceUnder(a) != surfaceUnder(b) || a.hole() != b.hole()) return false;
        if (!usesCell) return true;
        return a.depth() == b.depth() && a.x() == b.x() && a.y() == b.y() && a.z() == b.z() && a.floor() == b.floor()
                && java.util.Arrays.equals(a.top(), b.top()) && (a.dist() < 1) == (b.dist() < 1);   // structural: "the target is here" (NeedChain.surfaceWalk)
    }

    /** The explore leaf's own under-ground test (NeedChain: run EH's ruling - a hole round the feet is below the surface at any depth). */
    static boolean surfaceUnder(NeedChain.Surface s) {
        return s.under();       // job-hold-sight (rule 23 (2)): the one test, Surface.under
    }

    /** Item 25: the result's steps walk to a surface cell (a ToSurface step) - then the surface fact's cell matters to it. */
    static boolean usesSurfaceCell(PlannerWorker.Done r) {
        NeedChain.Legs l = r.legs();
        for (NeedChain.Chain c : new NeedChain.Chain[]{l == null ? null : l.chain(), l == null ? null : l.whole()}) {
            if (c == null || c.steps() == null) continue;
            for (io.github.mojolowjo.entropybot.aa.moves.Step s : c.steps()) if (s instanceof io.github.mojolowjo.entropybot.aa.moves.Step.ToSurface) return true;
        }
        return false;
    }

    /**
     * todo 6b B5 (design part 3.5): at a step end (the same run, a later step) the applied answer's facts the running step
     * changed are rebased to their live values and the bag to the live one; a new run starts over. Client tick.
     */
    private void rebase(State s, NeedChain.World w, Map<PlanNodes.Fact, Object> live, FactKinds.Progress p) {
        if (io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.ownProgress") == 0 || p == null || p.runId() < 0) return;
        if (p.runId() != s.progressRun) {
            resetProgress(s);
            s.progressRun = p.runId();
            s.progressIndex = p.index();
            return;
        }
        if (p.index() < s.progressIndex) s.progressIndex = p.index();           // review 1: the run's steps started over
        if (p.index() <= s.progressIndex) return;
        s.progressIndex = p.index();
        if (s.applied == null) return;
        // review 1 (06b): only what the step itself changed is rebased - its facts and its bag words ("bag" facts), never
        // the whole bag (an unplanned loss in the same check interval would be baked in)
        Map<PlanNodes.Fact, Object> base = s.progressBase == null ? new HashMap<>() : new HashMap<>(s.progressBase);
        Map<String, Integer> bagBase = s.progressBag == null ? new HashMap<>() : new HashMap<>(s.progressBag);
        Map<String, Integer> bagNow = startBag(s.applied.job(), w);
        for (PlanNodes.Fact f : s.lastProgress) {
            if (BAG.equals(f.field())) {
                bagBase.put((String) f.key(), bagNow.getOrDefault((String) f.key(), 0));
                continue;
            }
            Object v = live.containsKey(f) ? live.get(f) : timedAsk(w, f);
            live.put(f, v);
            base.put(f, v);
        }
        s.progressBase = base.isEmpty() ? null : base;
        s.progressBag = bagBase.isEmpty() ? null : bagBase;
        if (!s.lastProgress.isEmpty()) log.accept("planner: step " + p.index() + " began: " + s.lastProgress.size() + " fact(s) and bag word(s) the last step changed itself rebased");
        s.lastProgress = Set.of();
    }

    /** review 1 (06b): the field a bag word the running step changed is kept under in a verdict's progress facts. */
    static final String BAG = "bag";

    private static Set<PlanNodes.Fact> union(Set<PlanNodes.Fact> a, Set<PlanNodes.Fact> b) {
        if (b.isEmpty()) return a;
        Set<PlanNodes.Fact> out = new java.util.HashSet<>(a);
        out.addAll(b);
        return out;
    }

    private static void resetProgress(State s) {
        s.progressBase = null;
        s.progressBag = null;
        s.lastProgress = Set.of();
        s.progressIndex = -1;
        s.progressRun = -1;
    }

    /**
     * todo 6b B6 (design part 5; armor 06: 1734 asks): may a kept answer's notes ask the planner again now - at a step's
     * end (a new run or a later step), for news (a source seen for the first time, a gain), or planner.offerEveryS after
     * the last such ask. No: the notes are held (counted), the kept answer is served. Yes: said with what was held.
     * Never asked for a stale answer, a failed step or the first ask of a trip (those are not notes).
     */
    private boolean pace(State s, FactKinds.Progress p, boolean news, boolean landed, Verdict vd) {
        long now = tick.getAsLong();
        s.paceCause = null;
        // todo 13 D1: with the one door the pacing is the only gate, whatever planner.askPacing says
        if (door() || io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.askPacing") != 0) {
            FactKinds.Progress pr = p == null ? FactKinds.Progress.NONE : p;
            String why = landed ? STAND_PRICE : paceCause(now, s.lastBgAskTick, s.bgRun, s.bgIndex, pr, news);
            if (why == null) {
                hold(s, vd);
                return false;
            }
            s.paceCause = why;
            s.bgRun = pr.runId();
            s.bgIndex = pr.index();
        }
        hold(s, vd);
        int n = s.pendingNotes.size(), aw = 0, nw = 0;
        for (FactKinds.Kind k : s.pendingNotes.values()) { if (k == FactKinds.Kind.AWAITED) aw++; else if (k == FactKinds.Kind.NEWS) nw++; }
        log.accept("planner asked again: " + n + " note" + (n == 1 ? "" : "s") + " (" + aw + " awaited prices, " + nw + " new sources or gains, " + (n - aw - nw) + " other)");
        s.pendingNotes.clear();
        s.lastBgAskTick = now;
        return true;
    }

    /** 13 addendum 1: the ask's cause word when a stand's awaited price landed. */
    static final String STAND_PRICE = "stand's price";

    /** The answer is a stand for walks' prices: its first step is {@link io.github.mojolowjo.entropybot.aa.moves.Step.AwaitPaths}. */
    static boolean stands(PlannerWorker.Done r) {
        return hasSteps(r) && r.legs().chain().steps().get(0) instanceof io.github.mojolowjo.entropybot.aa.moves.Step.AwaitPaths;
    }

    /** The prices {@code r} read as computing that are known in {@code live} now ({@code base}: the facts rebased at a step's end). */
    static Set<PlanNodes.Fact> settled(PlannerWorker.Done r, Map<PlanNodes.Fact, Object> live, Map<PlanNodes.Fact, Object> base) {
        Set<PlanNodes.Fact> out = new java.util.HashSet<>();
        for (var e : r.read().facts().entrySet()) {
            Object kept = base != null && base.containsKey(e.getKey()) ? base.get(e.getKey()) : PlanNodes.unboxed(e.getValue());
            if (kept instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer a && live.get(e.getKey()) instanceof io.github.mojolowjo.entropybot.aa.PathPrice.Answer b
                    && FactKinds.settled(a, b)) out.add(e.getKey());
        }
        return out;
    }

    private static void hold(State s, Verdict vd) {
        for (int i = 0; i < vd.notes().size(); i++)
            s.pendingNotes.put(reason(vd.notes().get(i)), i < vd.noteKinds().size() ? vd.noteKinds().get(i) : FactKinds.Kind.OTHER);
    }

    /** todo 6b B6 (pure): a background ask is allowed at {@code now} - a step's end since the last, news, or planner.offerEveryS passed. */
    static boolean paceAllows(long now, long lastTick, long bgRun, int bgIndex, FactKinds.Progress p, boolean news) {
        return paceCause(now, lastTick, bgRun, bgIndex, p, news) != null;
    }

    /** todo 13 D1 (pure): the ask's cause words - "step end", "event" (news), "timer" - or null: held. */
    static String paceCause(long now, long lastTick, long bgRun, int bgIndex, FactKinds.Progress p, boolean news) {
        if (p.runId() >= 0 && (p.runId() != bgRun || p.index() > bgIndex)) return "step end";
        if (news) return "event";
        boolean due = now - lastTick >= io.github.mojolowjo.entropybot.aa.brain.Tuning.get("planner.offerEveryS") * io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS;
        return due ? "timer" : null;
    }

    /** todo 13: the one door is on (planner.oneDoor with planner.takeIfWorks). */
    static boolean door() { return takeIfWorks() && io.github.mojolowjo.entropybot.aa.moves.Steps.oneDoor(); }

    /** todo 13: planner.takeIfWorks - an answer is taken when it still works (AnswerWorks), not only when nothing it read moved. */
    static boolean takeIfWorks() { return io.github.mojolowjo.entropybot.aa.brain.Tuning.i("planner.takeIfWorks") != 0; }

    /** structural: the words an ignored line ends with when its fact moved but the answer still works */
    static final String MOVED = " (moved; the answer still works)";

    /**
     * todo 13 (design part W): {@link #verdict} (its counts and notes, as ever) then, with planner.takeIfWorks, the one
     * question that decides: does the answer still work ({@link AnswerWorks})? A fetch (a fact its copy lacked) is as
     * before: it goes around. Works: nothing stale, every moved fact said as ignored. Does not: one stale line "does not
     * work: ...", kind BROKEN. {@code applied}: the answer is the one running (checked from the running step on).
     */
    Verdict judge(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live, Map<PlanNodes.Fact, Object> base,
                  Map<String, Integer> baseBag, FactKinds.Progress pr, boolean applied) {
        Verdict vd = verdict(r, w, live, base, baseBag, pr);
        if (!takeIfWorks()) return vd;
        boolean fetch = false;
        for (String c : vd.stale()) fetch |= c.startsWith(MISS);
        if (fetch) {
            // a fetch round goes around whatever else moved: said and counted as the fetch it is (the moved facts are no drop)
            List<String> miss = new ArrayList<>(), ign = new ArrayList<>(vd.ignored());
            List<FactKinds.Kind> kinds = new ArrayList<>();
            for (int i = 0; i < vd.stale().size(); i++) {
                String c = vd.stale().get(i);
                if (c.startsWith(MISS)) { miss.add(c); kinds.add(vd.staleKind(i)); } else ign.add(c + MOVED);
            }
            return new Verdict(miss, vd.notes(), ign, kinds, vd.noteKinds(), vd.changes(), vd.progressFacts());
        }
        // an answer with no steps (no way, too large, a park) has nothing that works: any fact it read moving asks again,
        // as before (PlanBudgetTest: a tree seen deep in the cut tree)
        if (!hasSteps(r)) return vd;
        String why = works(r, w, live, pr, applied);
        List<String> ignored = new ArrayList<>(vd.ignored());
        if (why != null) return new Verdict(List.of("does not work: " + why), vd.notes(), ignored, List.of(FactKinds.Kind.BROKEN), vd.noteKinds(), vd.changes(), vd.progressFacts());
        if (applied && io.github.mojolowjo.entropybot.aa.moves.Steps.oneDoor()) {
            // todo 13 D1: a fact the running answer read moved and it still works - a note: the planner is asked again
            // at the next door (a step's end, news, the timer), never at once
            List<String> notes = new ArrayList<>(vd.notes());
            List<FactKinds.Kind> kinds = new ArrayList<>(vd.noteKinds());
            while (kinds.size() < notes.size()) kinds.add(FactKinds.Kind.OTHER);
            for (int i = 0; i < vd.stale().size(); i++) { notes.add(vd.stale().get(i) + MOVED); kinds.add(vd.staleKind(i)); }
            return new Verdict(List.of(), notes, ignored, List.of(), kinds, vd.changes(), vd.progressFacts());
        }
        for (String c : vd.stale()) ignored.add(c + MOVED);
        return new Verdict(List.of(), vd.notes(), ignored, List.of(), vd.noteKinds(), vd.changes(), vd.progressFacts());
    }

    /** todo 13: the AnswerWorks sentence for {@code r} now (null: it works); {@code live} holds every fact's answer now (verdict asked them). */
    String works(PlannerWorker.Done r, NeedChain.World w, Map<PlanNodes.Fact, Object> live, FactKinds.Progress pr, boolean applied) {
        Map<PlanNodes.Fact, Object> kept = new HashMap<>();
        for (var e : r.read().facts().entrySet()) kept.put(e.getKey(), PlanNodes.unboxed(e.getValue()));
        NeedChain.Chain ch = r.legs() == null ? null : r.legs().chain();
        if (ch == null) return null;
        int from = 0;
        boolean running = false;
        // review (Sonnet 1, finding 3): an applied answer with no healthy progress (between runs, a gap) is not judged - its
        // done steps would be dry-run against a bag they already spent; the steps' own checks are
        int at = applied && pr != null && pr.healthy() ? AnswerWorks.indexOf(ch.steps(), pr.running(), pr.index()) : -1;
        String failed = AnswerWorks.failedSince(ch.steps(), at, r.job().version(), failedUpTo);
        if (failed != null) return failed;
        if (applied && (pr == null || !pr.healthy())) return null;
        if (applied) {
            int i = at;
            if (i < 0) {
                unmatched++;                 // the running step is not one of this answer's (another order's, or expanded): nothing judged, its steps' own checks are
                return AnswerWorks.check(ch.steps(), ch.uses(), null, kept, live, ch.steps().size());
            }
            from = i;
            running = true;
        }
        return AnswerWorks.check(ch.steps(), ch.uses(), startBag(r.job(), w), kept, live, from, running);
    }

    /** todo 13: checks of an applied answer whose running step was not among its steps (the report's count). */
    private long unmatched;

    /** todo 13: answers taken with facts moved, and of them those a failed step ended (wrong take candidates, said each). */
    private long takenMoved, takenFailed;

    /** todo 13 A2: the fields of the facts fetch rounds found missing from the copy, summed. */
    private final Map<String, Integer> fetchFields = new java.util.TreeMap<>();

    static boolean hasSteps(PlannerWorker.Done r) {
        NeedChain.Chain ch = r.legs() == null ? null : r.legs().chain();
        return ch != null && ch.steps() != null && !ch.steps().isEmpty();
    }

    static int moved(Verdict vd) {
        int n = 0;
        for (String c : vd.ignored()) if (c.endsWith(MOVED)) n++;
        return n;
    }

    static String firstMoved(Verdict vd) {
        for (String c : vd.ignored()) if (c.endsWith(MOVED)) return c.substring(0, c.length() - MOVED.length());
        return "";
    }

    /** The game data's epoch of {@code r} (snapshot, start, end) is the live one now. */
    static boolean epochHolds(PlannerWorker.Done r, NeedChain.World w) {
        return r.epochStart() != null && Deep.equal(r.job().snap().epoch(), r.epochStart()) && Deep.equal(r.epochStart(), r.epochEnd())
                && Deep.equal(r.epochEnd(), NeedChain.dataEpoch(w));
    }

    /** The probe text: the last applied resolve's nodes and times, the drops, the requests in flight. */
    public String probe() {
        return String.format(Locale.ROOT, "planner: %s, resolve %.1f ms (worker), apply %.1f ms, snapshot %.1f ms, applied %d, kept %d, dropped %d (+%d fetches), stood past the cap %d, taken after drops %d, in flight %d, kept by the gap check %d (+%d with a note), position-only changes ignored %s, changes by kind %s, drops by kind %s, asks by cause %s",
                lastStats.text(), lastResolveNs / 1e6, lastApplyNs / 1e6, lastSnapNs / 1e6, resolves, kepts, drops, fetches, caps, takes, worker.inFlight(), gapKept, gapNotes,
                IGNORED.isEmpty() ? "none" : new java.util.TreeMap<>(IGNORED), changesByKind, dropsByKind, asksByCause);     // structural: ns per ms
    }

    /** A new world or AA off: the requests are forgotten (a late result of the old world is dropped by its version). */
    public void forget() {
        states.clear();
        IGNORED.clear();
        changesByKind.clear();
        dropsByKind.clear();
        asksByCause.clear();
        takenMoved = 0;
        takenFailed = 0;
        fetchFields.clear();
        unmatched = 0;
        io.github.mojolowjo.entropybot.aa.moves.Steps.DOOR.clear();
        io.github.mojolowjo.entropybot.aa.moves.Steps.STOOD_TICKS.set(0);
        io.github.mojolowjo.entropybot.aa.moves.Steps.STANDS.set(0);
        io.github.mojolowjo.entropybot.aa.moves.Steps.DRIVEN.clear();
        countsSaid = "";
        countsSaidAt = -1_000_000_000L;
    }

    /** Tests: the trips with a request kept. */
    Map<String, ?> states() { return new LinkedHashMap<>(states); }
}
