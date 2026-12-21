package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.judge.DeathLine;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;

import java.util.ArrayList;
import java.util.List;

/**
 * The bot's one brain: the task stack (plans/judgment.md, steps 1-5). The owner's orders run in the order given (the
 * {@link io.github.mojolowjo.entropybot.aa.judge.TaskStack}); nothing interrupts the running order but the death line
 * (mid-step) and, at a step end, a helper the forecasts push on top of it: eat or get food (FoodForecast, the food
 * need), heal (HeartForecast), a new pickaxe (ToolForecast). A helper ends when its own check is met, then the order
 * under it runs on.
 *
 * <p>m0j 2026-12-16 ("we are rebuilding it, anything old can just get thrown out"): the old scored picking is gone (the
 * challengers and urgent interrupts, the commitment margin, the worry line, the night exposure, the value flow, the
 * sequencer, the nested idle brain, the orders-only modes). A desire's score only says "wanted" (above 0); a wanted order
 * that is parked (infeasible) or cooling (Failures) cannot run now and waits its turn.
 *
 * <p>The stuck watchdog (2.3b): no progress (the {@link #progressSig} changes: position, bag, the task's progress, the
 * task itself) for {@code brain.stuckMs} halts the desire with a reason, counts a failure, cools it down (2 min doubling)
 * and logs an incident; the next tick picks again.
 *
 * <p>Pure (JUnit: JudgeScenariosTest, BrainJudge). Loader notes: none (the adapter fills the blackboard).
 */
public final class Brain extends Node {
    public static long stuckMs() { return Tuning.l("brain.stuckMs"); }
    public static long fastStuckMs() { return Tuning.l("brain.fastStuckMs"); }
    public static long cdBaseMs() { return Tuning.l("brain.cdBaseMs"); }
    public static long cdMaxMs() { return Tuning.l("brain.cdMaxMs"); }
    public static long gapMs() { return Tuning.l("brain.gapMs"); }
    public static long probeMs() { return Tuning.l("brain.probeMs"); }

    /** One desire's state at the last scoring (aa why): its score ("wanted" above 0) and why it cannot run now (null: it can). */
    public record Scored(Desire d, double score, String skip) {}

    private final List<Desire> desires = new ArrayList<>();
    /** Judgment step 2: the owner's orders in the order given (TaskStack); it picks what runs. */
    final io.github.mojolowjo.entropybot.aa.judge.TaskStack stack = new io.github.mojolowjo.entropybot.aa.judge.TaskStack();

    /** The task stack (aa why). */
    public io.github.mojolowjo.entropybot.aa.judge.TaskStack stack() { return stack; }
    private int running = -1;

    private long startedAt, lastProgressAt, lastMoveAt, lastTickAt = -1;
    private String moveSig;
    private boolean taskSeen;
    private String sig;
    /** AA_ROUND2 3: the one failure record (desire holds and fails in a row; the need pickers' option memories bind to it). */
    public Failures failures = new Failures();
    /** Review 2 (4): the blackboard fact holding the brain's {@link Failures} (option memories outside a need bind to it). */
    public static final String FAILURES_FACT = "aa.failures";
    private List<Scored> lastScored = List.of();
    /** Counters for aa status. */
    public long picks, stuck;
    /** The dashboard board's pick list: one finished choice (time ms, desire, score, the option it ran: null when the desire has none). */
    public record Pick(long t, String desire, double score, String option) {}
    public static int picksKept() { return Tuning.i("brain.picksKept"); }
    private final java.util.ArrayDeque<Pick> picked = new java.util.ArrayDeque<>();
    /** Names the option a desire's node ran (set by AaTree: a need picker's chosen way); null = none. */
    public java.util.function.Function<Desire, String> optionOf = d -> null;
    /** The last {@code brain.picksKept} picks, oldest first. */
    public List<Pick> lastPicks() { return List.copyOf(picked); }
    private void notePick(Desire d, Scored sc, long now) {
        String opt;
        try { opt = optionOf.apply(d); } catch (RuntimeException e) { opt = "option unreadable: " + e; }
        picked.addLast(new Pick(now, d.id, sc.score(), opt));
        while (picked.size() > picksKept()) picked.removeFirst();
    }
    private long bornAt = -1;
    private String probeLast;
    private long probeAt = -1;

    public Brain(String id, String label, Desire... ds) {
        super(id, label);
        for (Desire d : ds) desires.add(d);
        for (Desire d : ds) if (d.kind == Desire.Kind.OWNER) stack.order(d.id);      // judgment step 2 (review): orders given at build time too
    }

    /** B4: an owner goal joins the list (or replaces one with the same id). */
    public void add(Desire d) {
        if (d.kind == Desire.Kind.OWNER) stack.order(d.id);         // judgment step 2: a re-given order keeps its place
        else stack.remove(d.id);                                    // review: an order replaced by a non-order leaves the line
        for (int i = 0; i < desires.size(); i++)
            if (desires.get(i).id.equals(d.id)) {
                if (i == running) {                 // review: the old node's task must not be orphaned
                    desires.get(i).node.halt("replaced by a new " + d.id);
                    running = -1;
                }
                desires.set(i, d);
                return;
            }
        desires.add(d);
    }

    /** B4 (aa cancel / a goal reached): the desire leaves the list (halted if it runs); false when no such id. */
    public boolean remove(String id, String why) {
        boolean wasOrder = stack.orders().contains(id);
        stack.remove(id);
        cuts.forget(id);
        // judgment 6d: the line ends with an order met: come back (a -d line ends at the chest: its deposit was the last; a cancel or skip: stays)
        if (wasOrder) lineDone = stack.orders().isEmpty() && why != null && (why.contains("reached") || why.startsWith("build done"));
        if (id.equals(warnedFor)) warnedFor = null;
        if (id.equals(warnedHeart)) warnedHeart = null;
        if (id.equals(warnedTool)) warnedTool = null;
        if (id.equals(healFailedFor)) healFailedFor = null;
        for (int i = 0; i < desires.size(); i++) {
            if (!desires.get(i).id.equals(id)) continue;
            if (i == running) {
                desires.get(i).node.halt(why);
                running = -1;
                sig = null;
                taskSeen = false;
            } else if (running > i) running--;
            desires.remove(i);
            failures.forget(id);
            List<Scored> keep = new ArrayList<>();
            for (Scored s : lastScored) if (!s.d().id.equals(id)) keep.add(s);
            lastScored = keep;
            return true;
        }
        return false;
    }

    public List<Desire> desires() { return desires; }

    /** The running desire, or null. */
    public Desire runningDesire() { return running < 0 ? null : desires.get(running); }

    /** The running desire's node, or null. */
    public Node runningChild() { return running < 0 ? null : desires.get(running).node; }

    // ---- wanted, parked, cooling ----

    /** A desire now: wanted (score above 0), or why it cannot run now (not wanted, parked, cooling). */
    Scored score(Blackboard bb, Desire d, long now) {
        double v;
        try {
            v = d.score.applyAsDouble(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: " + d.id + " score failed: " + e);
            return new Scored(d, -1, "score failed: " + e);
        }
        if (v <= 0) return new Scored(d, v, "not wanted");
        String parkedWhy = null;
        try {
            parkedWhy = d.infeasible.apply(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: " + d.id + " feasibility failed: " + e);
        }
        if (parkedWhy != null) return new Scored(d, 0, "parked: " + parkedWhy);
        long cu = failures.until(d.id, null);
        if (cu > now) return new Scored(d, v, "cooling " + (cu - now + 999) / 1000 + "s (" + failures.fails(d.id, null) + " fails)");  // structural: round up to whole seconds
        return new Scored(d, v, null);
    }

    /** The desire's live cost in seconds, NaN when it has none (or it failed: logged). */
    private static double liveCost(Blackboard bb, Desire d) {
        if (d.liveCost == null) return Double.NaN;
        try {
            Double c = d.liveCost.apply(bb);
            return c == null || c < 0 ? Double.NaN : c;
        } catch (RuntimeException e) {
            bb.port.log("brain: " + d.id + " live cost failed: " + e);
            return Double.NaN;
        }
    }

    /** B2 (2.9): measured runs per desire (the adapter loads and saves them; the food forecast's drain reads them). */
    public final BrainStats stats = new BrainStats();

    /** Every desire now, in list order. */
    public List<Scored> scoreAll(Blackboard bb) {
        long now = bb.clock.now();
        List<Scored> out = new ArrayList<>();
        for (Desire d : desires) out.add(score(bb, d, now));
        return out;
    }

    // ---- the tick ----

    @Override protected Status run(Blackboard bb) {
        long now = bb.clock.now();
        bb.fact(FAILURES_FACT, failures);
        if (bornAt < 0) bornAt = now;
        dropToolHelper();                                   // judgment step 5: the tool helper's order leaves between ticks
        if (stack.helper() != null && prevTickForWear >= 0) wearAt += now - prevTickForWear;   // review: helper time is no order wear
        prevTickForWear = now;
        boolean gap = lastTickAt >= 0 && now - lastTickAt > gapMs();
        long prevTick = lastTickAt;
        lastTickAt = now;
        if (running >= 0 && stack.helper() == null && desires.get(running).kind == Desire.Kind.OWNER)
            cuts.orderRuns(desires.get(running).id, bb.in.bag, stepEnd.test(bb));   // step 6b: what the order starts again from after a cut
        if (running >= 0) {
            Desire cur = desires.get(running);
            if (gap) {                                 // the slot was paused (held): that time is no stall
                startedAt += now - prevTick;
                lastProgressAt = lastMoveAt = now;
            }
            // judgment step 4: the death line is the one thing that cuts whatever runs, mid-step
            if (deathCheck(bb, now)) {                      // (false while the way out itself runs: it is already on top)
                String why = "death line: " + stack.text(null, x -> true);
                bb.port.log("brain: " + why);
                cur.node.halt(why);
                running = -1;
                return choose(bb, now, null);
            }
            lastScored = scoreAll(bb);                      // judgment step 2: for aa why and the parked / cooling reasons only
            // judgment step 3: between two steps of the running order, the forecast may put a helper on top of it
            if (cur.kind == Desire.Kind.OWNER && stack.helper() == null && stackHelper(bb, now)) {
                String why = "paused at a step end for " + stack.helper() + ": " + stack.text(null, x -> true);
                bb.port.log("brain: " + why);
                cur.node.halt(why);
                running = -1;
                return choose(bb, now, null);
            }
            Status s = cur.node.tick(bb);
            if (bb.task() != null) taskSeen = true;
            // judgment step 3: a helper ends when its own check is met (jobs, owner 2026-10-22: at a job boundary)
            boolean helperRun = cur.id.equals(stack.helper());
            if (s == Status.RUNNING && helperRun && !JobBoundary.mid() && Boolean.TRUE.equals(cur.metNow(bb))) {
                String why = "done: its own check is met: " + cur.id;
                bb.port.log("brain: ends " + cur.id + ": " + why);
                cur.node.halt(why);
                popHelper(now);
                running = -1;
                return choose(bb, now, cur);
            }
            if (s == Status.RUNNING) return watchdog(bb, cur, now);
            ended(bb, cur, s, now);
            running = -1;
            return s == Status.FAILURE ? fail(cur.node.reason()) : s;
        }
        return choose(bb, now, null);
    }

    /** Judgment step 2: the stack's orders that can run now (not parked, not cooling, wanted), first given first. */
    /** Judgment 6d: the helper that brings a finished line back (AaDesires.back). */
    public static final String BACK_HELPER = "judge.back";
    /** Judgment 6d: the line ended with an order met; the back helper is pushed once while the line stays empty. */
    private boolean lineDone;

    /** Judgment 7: the helper that cleans up at a line's end (AaDesires.clean), before the walk back. */
    public static final String CLEAN_HELPER = "judge.clean";
    private boolean cleaned;

    /** Judgment 6d + 7: the line ended with an order met and nothing else waits: clean up, then come back (each said once). */
    private void backCheck(Blackboard bb) {
        if (!lineDone) return;
        if (!stack.orders().isEmpty()) { lineDone = false; cleaned = false; return; }
        if (stack.helper() != null || pausedWhy != null) return;
        if (!cleaned) {
            cleaned = true;
            int ci = indexOf(CLEAN_HELPER);
            if (ci >= 0 && canStart(bb, desires.get(ci)) == null) {
                bb.port.log("brain: orders done: cleaning up first");
                bb.port.tellOwner("orders done: cleaning up first");
                stack.push(CLEAN_HELPER, "clean: the line is done");
                return;
            }
        }
        lineDone = false;
        cleaned = false;
        int bi = indexOf(BACK_HELPER);
        if (bi < 0) return;
        String cannot = canStart(bb, desires.get(bi));
        String where = bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.BACK_FACT) instanceof io.github.mojolowjo.entropybot.aa.AaDesires.BackTo t ? t.words() : null;
        String line = cannot == null ? "orders done: coming back to " + where : "orders done; staying here: " + cannot;
        bb.port.log("brain: " + line);
        bb.port.tellOwner(line);
        if (cannot == null) stack.push(BACK_HELPER, "back: the line is done");
    }

    private void stackOrder(List<Scored> all, Desire not, List<Integer> order, long nowMs) {
        if (pausedWhy != null) {                           // aa pause: only the death line's way out runs
            int si = SAFE_HELPER.equals(stack.helper()) ? indexOf(SAFE_HELPER) : -1;
            if (si >= 0 && helperRunnable(all.get(si))) order.add(si);
            return;
        }
        java.util.Map<String, Integer> at = new java.util.HashMap<>();
        for (int i = 0; i < all.size(); i++) {
            Scored s = all.get(i);
            if (s.d().kind == Desire.Kind.OWNER && s.skip() == null && s.d() != not) at.put(s.d().id, i);
        }
        String h = stack.helper();
        if (h != null && stack.orders().isEmpty() && !h.equals(SAFE_HELPER) && !h.equals(BACK_HELPER) && !h.equals(CLEAN_HELPER)) {   // a helper serves an order: none left, none needed (the death line serves the bot)
            leaveHelper();
            h = null;
        }
        if (h != null) {
            int hi = indexOf(h);
            Scored hs = hi < 0 ? null : all.get(hi);
            if (hs != null && helperRunnable(hs)) order.add(hi);
            else popHelper(nowMs);                            // gone, parked or cooling: the order runs on (and it rests)
        }
        for (String id : stack.tryOrder(at::containsKey)) order.add(at.get(id));
    }

    /**
     * m0j 2026-12-16 ("a pause should pause the whole chain of orders"): aa pause holds every order and the helpers that
     * serve them; nothing in the line runs until aa resume. The death line's way out still runs (it serves the bot, not an
     * order). Pausing halts what runs now; the order keeps its place and starts again from where it is on resume.
     * Not saved: a restart comes back unpaused.
     */
    public void pause(String why) {
        pausedWhy = why;
        Desire r = runningDesire();
        if (r != null && !SAFE_HELPER.equals(r.id)) halt("paused: " + why);
    }

    /** aa resume: the line runs again from its first order. */
    public void resume() { pausedWhy = null; }

    /** Why the line is held (aa pause), or null. */
    public String paused() { return pausedWhy; }

    private String pausedWhy;

    /** The order aa skip drops when no name is given: the one running, else the first in line; null when none. */
    public String headOrder() {
        Desire r = runningDesire();
        if (r != null && r.kind == Desire.Kind.OWNER) return r.id;
        List<String> line = stack.orders();
        return line.isEmpty() ? null : line.get(0);
    }

    private int indexOf(String id) {
        for (int i = 0; i < desires.size(); i++) if (desires.get(i).id.equals(id)) return i;
        return -1;
    }

    /** Judgment step 3: a helper runs on the stack's word, whatever its own score; never parked or cooling. */
    private static boolean helperRunnable(Scored s) { return s.skip() == null || s.skip().startsWith("not wanted"); }

    // ---- judgment step 6b: every cut leaves a mark on the order ----

    /** Step 6b: the marks helpers leave on the orders they cut (aa why). */
    final io.github.mojolowjo.entropybot.aa.judge.CutCounter cuts = new io.github.mojolowjo.entropybot.aa.judge.CutCounter();

    public io.github.mojolowjo.entropybot.aa.judge.CutCounter cuts() { return cuts; }

    /**
     * Step 6b (stress test finding A): a helper of {@code kind} is about to cut the order that runs (or the first in line).
     * The judge.cutLimit-th cut of one kind with nothing gained holds the order judge.cutRestS seconds, said; the next
     * order runs after the helper. The helper itself still runs (it serves the bot).
     */
    private void cutOrder(Blackboard bb, String kind, long now) {
        Desire r = runningDesire();
        String order = r != null && r.kind == Desire.Kind.OWNER ? r.id : null;
        if (order == null) {
            Desire first = firstOrder();
            order = first == null ? null : first.id;
        }
        if (order == null) return;
        int n = cuts.cut(order, kind, bb.in.bag);
        if (n < io.github.mojolowjo.entropybot.aa.judge.CutCounter.limit()) return;
        cuts.forget(order);
        long restMs = (long) (io.github.mojolowjo.entropybot.aa.judge.CutCounter.restS() * 1000);   // structural: s to ms
        String why = "cut " + n + " times by " + kind + " with nothing gained";
        failures.rest(order, restMs, now, why);
        io.github.mojolowjo.entropybot.save.SaveHook.trouble("stuck", why, order);
        String line = "order " + order + ": " + why + "; held " + Math.round(restMs / 60000.0) + " min, the next order runs (aa skip drops it)";   // structural: ms per minute
        bb.port.log("brain: " + line);
        bb.port.tellOwner(line);
    }

    // ---- judgment step 4: the death line on the stack ----

    /** The helper that takes the smallest safe move (AaDesires.safe: the adapter's way out). */
    public static final String SAFE_HELPER = "judge.safe";
    /** Blackboard facts: the body (DeathLine.Body, the adapter's each sense) and the last verdict (DeathLine.Verdict). */
    public static final String BODY_FACT = "judge.body";
    public static final String LINE_FACT = "judge.line";
    /** Step 6a: blackboard fact, the unknown heart loss verdict (HeartLoss.check, the adapter's each sense). */
    public static final String HURT_FACT = "judge.hurt";
    /** The death line's verdict for the facts (the known causes first, then hearts lost with no known cause); a test world sets its own. */
    public java.util.function.Function<Blackboard, DeathLine.Verdict> deathLine = b -> {
        DeathLine.Verdict v = b.fact(BODY_FACT) instanceof DeathLine.Body body ? DeathLine.at(body) : DeathLine.Verdict.NONE;
        if (!v.fires() && b.fact(HURT_FACT) instanceof DeathLine.Verdict h) v = h;
        return v;
    };
    private DeathLine.Verdict lastLine = DeathLine.Verdict.NONE;
    private long safeRestUntil = -1;
    /** Review 4: when each kind was last said (the throttle is per kind), and the ways out that ended with the line still on. */
    private final java.util.EnumMap<DeathLine.Call, Long> toldAt = new java.util.EnumMap<>(DeathLine.Call.class);
    private int safeFails;
    private boolean saidSpent;

    /**
     * Asks the death line (every tick on the stack: a few compares). When it fires: says it (once per kind a while),
     * and pushes the safe helper on top of whatever helper was there, unless there is no way out to take (then the
     * order runs on: nothing better to do) or the last way out just ended with the line still on. True when pushed.
     */
    private boolean deathCheck(Blackboard bb, long now) {
        DeathLine.Verdict v;
        try {
            v = deathLine.apply(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: death line failed: " + e);
            v = DeathLine.Verdict.NONE;
        }
        if (v == null) v = DeathLine.Verdict.NONE;
        lastLine = v;
        bb.fact(LINE_FACT, v);
        if (!v.fires()) {
            safeFails = 0;                                 // calm: the next danger gets its full tries
            saidSpent = false;
            return false;
        }
        int si = indexOf(SAFE_HELPER);
        boolean spent = safeFails >= DeathLine.safeTries();     // review 4: an order is not cut every few seconds for a way out that keeps failing
        boolean can = v.move() != DeathLine.Move.NONE && si >= 0 && !spent && now >= safeRestUntil && canStart(bb, desires.get(si)) == null;
        Long told = toldAt.get(v.call());
        if (told == null || now - told >= (long) (DeathLine.tellEveryS() * 1000) || spent && !saidSpent) {   // structural: s to ms
            toldAt.put(v.call(), now);
            if (spent) saidSpent = true;                   // giving up is news: said at once, not after the throttle
            String line = "danger: " + v.why() + (can ? "; getting safe first" : v.move() == DeathLine.Move.NONE ? "; nothing I can do about it"
                    : spent ? "; " + safeFails + " ways out did not help, carrying on" : "; no way out found yet");
            bb.port.log("brain: " + line);
            bb.port.tellOwner(line);
        }
        if (!can || SAFE_HELPER.equals(stack.helper())) return false;
        if (stack.helper() != null) leaveHelper();       // a meal waits: the food helper is asked again at the next step end
        // step 6b: one mark per danger episode (a way out that ended with the line still on is the same episode: safeFails)
        if (safeFails == 0) cutOrder(bb, v.call().name().toLowerCase(java.util.Locale.ROOT), now);
        stack.push(SAFE_HELPER, v.call().name().toLowerCase(java.util.Locale.ROOT) + ": " + v.why());
        io.github.mojolowjo.entropybot.save.SaveHook.trouble("danger", v.call().name().toLowerCase(java.util.Locale.ROOT) + ": " + v.why(), firstOrder() == null ? null : firstOrder().id);
        return true;
    }

    /** Step 4: the last verdict (aa why, the safe helper's job). */
    public DeathLine.Verdict lastLine() { return lastLine; }

    /** The helper that eats or gets food (the food need's desire). */
    public static final String FOOD_HELPER = "needs.food";
    /** The facts the forecast reads; the game's by default, a test world's in the scenarios. */
    public java.util.function.Function<Blackboard, io.github.mojolowjo.entropybot.aa.judge.JudgeFacts> judgeFacts = this::liveFacts;
    /** The order the forecast's warning was said for (once per order), and when the helper last could not start. */
    private String warnedFor;
    private long helperRestUntil = -1;
    /** Review (step 5): each helper rests on its own, so a food helper that cannot start does not silence hearts or the pickaxe. */
    private long healRestUntil = -1, toolRestUntil = -1;
    /** Step 3 review: a step end as the game sees it (no holding job runs); a test world sets its own. */
    public java.util.function.Predicate<Blackboard> stepEnd = b -> !JobBoundary.mid();
    /** Step 3 review: the forecast is asked once as a step end begins, then at most every brain.probeHoldMs while it lasts. */
    private boolean wasStepEnd;
    private long askedAt = -1;

    /** Step 5 review: every way a helper leaves the stack; the tool helper's order is then dropped from the list. */
    private void leaveHelper() {
        if (toolHelperId != null && toolHelperId.equals(stack.helper())) {
            toolHelperDrop = toolHelperId;
            toolHelperId = null;
        }
        if (HEAL_HELPER.equals(stack.helper())) healEnded = true;
        stack.pop();
    }

    /** 6d (stress test C2): the bag at the last step end it was full, and the order it was full for. */
    private java.util.Map<String, Integer> fullBag;
    private String fullFor;

    /**
     * 6d (stress test C2: "at about 2300 the bag is full ... it mines forever"): a full bag at two step ends in a row with
     * the bag unchanged between them holds the order judge.bagRestS seconds, said; the next order runs. Delivering to the
     * main chest mid-order is not built: it changes how an order counts (the bag vs the chest), m0j's call.
     */
    private void bagCheck(Blackboard bb, long now) {
        Desire r = runningDesire();
        Desire first = r != null && r.kind == Desire.Kind.OWNER ? r : firstOrder();
        if (first == null || bb.in.freeSlots > 0) { fullBag = null; fullFor = null; return; }
        java.util.Map<String, Integer> bag = java.util.Map.copyOf(bb.in.bag);
        boolean again = first.id.equals(fullFor) && bag.equals(fullBag);   // review: any bag change (a craft, a place) is work, not a full bag
        fullBag = bag;
        fullFor = first.id;
        if (!again) return;
        fullBag = null;
        fullFor = null;
        long restMs = (long) (Tuning.get("judge.bagRestS") * 1000);   // structural: s to ms
        failures.rest(first.id, restMs, now, "the bag is full");
        if (first == r) halt("the bag is full");
        long min = Math.round(restMs / 60000.0);   // structural: ms per minute
        String line = "order " + first.id + ": my bag is full and nothing more fits; held " + min + " min, the next order runs (empty my bag, or aa skip)";
        bb.port.log("brain: " + line);
        bb.port.tellOwner(line);
    }

    /** The helper leaves the stack; it rests the forecast's look-ahead before it can be pushed again (whatever its end). */
    private void popHelper(long now) {
        if (BACK_HELPER.equals(stack.helper()) || CLEAN_HELPER.equals(stack.helper())) {   // 6d, 7: no forecast's helpers: nothing rests
            leaveHelper();
            return;
        }
        if (SAFE_HELPER.equals(stack.helper())) {          // step 4: a way out that ended with the line still on waits a moment
            stack.pop();
            if (lastLine.fires()) {
                safeRestUntil = now + (long) (DeathLine.safeRetryS() * 1000);  // structural: s to ms
                safeFails++;
            }
            return;
        }
        String h = stack.helper();
        long until = now + (long) (io.github.mojolowjo.entropybot.aa.judge.FoodForecast.lookS() * 1000);  // structural: s to ms
        if (HEAL_HELPER.equals(h)) healRestUntil = until;
        else if (h != null && h.equals(toolHelperId)) toolRestUntil = until;
        else helperRestUntil = until;
        leaveHelper();
    }

    /**
     * The game's facts for the forecast: bar, saturation, the bag's food energy (FoodModel), the first order's cost in
     * seconds as the work left, the planned drain per second (FoodModel.plannedRate, NaN when hunger does not drain), a
     * step end = no holding job runs (JobBoundary: collects and climbs hold; between them is a boundary).
     */
    io.github.mojolowjo.entropybot.aa.judge.JudgeFacts liveFacts(Blackboard bb) {
        Desire o = firstOrder();
        double left = o == null ? Double.NaN : costOf(bb, o);
        TaskKind k = bb.task() == null ? null : bb.task().kind;
        double drain = bb.in.hungerDrains ? FoodModel.plannedRate(stats, k) / 60.0 : Double.NaN;  // structural: per minute to per second
        int carried = 0;                                  // review 2: nutrition only (the bar's units); saturation is not counted as bar
        for (var e : bb.in.bag.entrySet()) if (e.getValue() != null && e.getValue() > 0) carried += (int) (FoodModel.nutritionOf(e.getKey()) * e.getValue());
        long now = bb.clock.now();
        int toolLeft = bb.in.pickaxes > 0 ? bb.in.pickLeft : -1;
        String oid = o == null ? null : o.id;
        // review: a new order, a new pickaxe or one fewer (stored, dropped: no wear): measure again
        if (oid == null || !oid.equals(wearOrder) || toolLeft < 0 || toolLeft > wearLeft || bb.in.pickaxes != wearPicks) {
            wearOrder = oid;
            wearPicks = bb.in.pickaxes;
            wearLeft = toolLeft;
            wearAt = now;
        }
        double wear = io.github.mojolowjo.entropybot.aa.judge.ToolForecast.wear(wearLeft, toolLeft, (now - wearAt) / 1000.0);  // structural: ms to s
        return new io.github.mojolowjo.entropybot.aa.judge.JudgeFacts(now, bb.in.food, bb.in.saturation, bb.in.health,
                carried, left, false, false, false, drain, !JobBoundary.mid(), toolLeft, wear, bb.in.hungerDrains);
    }

    /** Step 5: the pickaxe wear measure: which order, its uses left and when it started (helper time is not counted). */
    private int wearPicks = -1;
    private String wearOrder;
    private int wearLeft = -1;
    private long wearAt;

    private Desire firstOrder() {
        for (String id : stack.orders()) {
            int i = indexOf(id);
            if (i >= 0) return desires.get(i);
        }
        return null;
    }

    /**
     * Judgment step 3: asks the forecast at a step end; pushes the food helper when it says eat or get food and the
     * helper can start; says the shortfall once per order otherwise. True when a helper was pushed.
     */
    private boolean stackHelper(Blackboard bb, long now) {
        boolean end = stepEnd.test(bb);
        boolean begins = end && !wasStepEnd;
        wasStepEnd = end;
        if (begins) bagCheck(bb, now);
        if (!end || firstOrder() == null || now < Math.min(helperRestUntil, Math.min(healRestUntil, toolRestUntil)) && !begins) return false;
        if (!begins && askedAt >= 0 && now - askedAt < probeHoldMs()) return false;     // review 2: not every tick (costOf is a planner price)
        askedAt = now;
        io.github.mojolowjo.entropybot.aa.judge.JudgeFacts f;
        try {
            f = judgeFacts.apply(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: judge facts failed: " + e);
            return false;
        }
        if (f == null || !f.atStepEnd()) return false;
        var v = io.github.mojolowjo.entropybot.aa.judge.FoodForecast.at(f);
        Desire first = firstOrder();
        String forOrder = first == null ? null : first.id;
        if (v.call() == io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.NONE) return heartsAndTools(bb, f, forOrder, now);
        if (v.call() != io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.SHORT && now >= helperRestUntil) {
            int hi = indexOf(FOOD_HELPER);
            String cannot = hi < 0 ? "no food need in this brain" : canStart(bb, desires.get(hi));
            if (cannot == null) {
                cutOrder(bb, "food", now);
                stack.push(FOOD_HELPER, (v.call() == io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.EAT ? "eat: " : "get food: ") + v.why());
                return true;
            }
            helperRestUntil = now + (long) (io.github.mojolowjo.entropybot.aa.judge.FoodForecast.lookS() * 1000);  // structural: s to ms
            v = new io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.SHORT,
                    v.why() + "; cannot get food: " + cannot);
        }
        if (v.call() == io.github.mojolowjo.entropybot.aa.judge.FoodForecast.Call.SHORT && forOrder != null && !forOrder.equals(warnedFor)) {
            warnedFor = forOrder;
            String line = "food: " + v.why() + "; carrying on with " + forOrder;
            bb.port.log("brain: " + line);
            bb.port.tellOwner(line);
        }
        return heartsAndTools(bb, f, forOrder, now);
    }

    // ---- judgment step 5: hearts and the pickaxe in the forecast ----

    /** The helper that heals (AaDesires.heal: eat if the bar is under 18, then wait). */
    public static final String HEAL_HELPER = "judge.heal";
    /** Blackboard fact: the heart forecast's verdict the heal helper runs on (HeartForecast.Verdict). */
    public static final String HEAL_FACT = "judge.healVerdict";
    /** Step 5: makes the tool helper (a small planner order for one more pickaxe; null: none can be made); the game side's. */
    public java.util.function.BiFunction<Blackboard, String, Desire> toolHelper = (b, why) -> null;
    /** Step 5: told when the tool helper's order leaves (the game side drops its goal). */
    public java.util.function.Consumer<String> toolHelperEnded = id -> {};
    private String toolHelperId, toolHelperDrop, warnedHeart, warnedTool;
    private long prevTickForWear = -1;
    /** Review: a heal that ended without a gained heart is not tried again for that order (no regeneration: gamerule, bar). */
    private boolean healEnded;
    private float healFrom = -1;
    private String healFailedFor, toolTriesFor;
    private int toolTries;

    /** Step 5, after the food forecast at a step end: heal first when hearts are low; a new pickaxe before the old one breaks. */
    private boolean heartsAndTools(Blackboard bb, io.github.mojolowjo.entropybot.aa.judge.JudgeFacts f, String forOrder, long now) {
        if (healEnded) {                                   // review: did the last heal gain anything?
            healEnded = false;
            if (healFrom >= 0 && f.health() <= healFrom) healFailedFor = forOrder;
        }
        if (forOrder == null || !forOrder.equals(toolTriesFor)) { toolTriesFor = forOrder; toolTries = 0; }
        var h = now < healRestUntil ? new io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.NONE, 0, null)
                : io.github.mojolowjo.entropybot.aa.judge.HeartForecast.at(f);
        if ((h.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.WAIT || h.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.EAT_WAIT)
                && forOrder != null && forOrder.equals(healFailedFor))
            h = new io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.LOW, 0, h.why() + "; the last heal gained nothing");
        if (h.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.WAIT || h.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.EAT_WAIT) {
            int hi = indexOf(HEAL_HELPER);
            bb.fact(HEAL_FACT, h);
            String cannot = hi < 0 ? "no heal helper in this brain" : canStart(bb, desires.get(hi));
            if (cannot == null) {
                healFrom = f.health();
                cutOrder(bb, "heal", now);
                stack.push(HEAL_HELPER, "heal: " + h.why());
                return true;
            }
            h = new io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.LOW, 0, h.why() + "; cannot: " + cannot);
        }
        if (h.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.LOW && forOrder != null && !forOrder.equals(warnedHeart)) {
            warnedHeart = forOrder;
            String line = "hearts: " + h.why() + "; carrying on with " + forOrder;
            bb.port.log("brain: " + line);
            bb.port.tellOwner(line);
        }
        var t = now < toolRestUntil ? new io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Call.NONE, null)
                : io.github.mojolowjo.entropybot.aa.judge.ToolForecast.at(f);
        if (t.call() == io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Call.NEW_TOOL) {
            Desire d;
            try {
                d = toolTries >= io.github.mojolowjo.entropybot.aa.judge.ToolForecast.tries() ? null : toolHelper.apply(bb, t.why());
            } catch (RuntimeException e) {
                bb.port.log("brain: tool helper failed: " + e);
                d = null;
            }
            if (d != null) {
                addHelper(d);
                toolTries++;                                   // review: a helper that fails or parks is not tried forever
                toolHelperId = d.id;
                cutOrder(bb, "pickaxe", now);
                stack.push(d.id, "new pickaxe: " + t.why());
                return true;
            }
            toolRestUntil = now + (long) (io.github.mojolowjo.entropybot.aa.judge.FoodForecast.lookS() * 1000);  // structural: s to ms
            t = new io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Verdict(io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Call.SHORT,
                    t.why().replace(": making a new one first", "") + (toolTries > 0 ? "; " + toolTries + " tries to make a new one did not work" : "; I cannot plan a new one"));
        }
        if (t.call() == io.github.mojolowjo.entropybot.aa.judge.ToolForecast.Call.SHORT && forOrder != null && !forOrder.equals(warnedTool)) {
            warnedTool = forOrder;
            String line = "pickaxe: " + t.why() + "; carrying on with " + forOrder;
            bb.port.log("brain: " + line);
            bb.port.tellOwner(line);
        }
        return false;
    }

    /** Step 5: a helper desire joins the list without joining the line of orders (it serves the order under it). */
    private void addHelper(Desire d) {
        for (int i = 0; i < desires.size(); i++)
            if (desires.get(i).id.equals(d.id)) {
                if (i == running) return;                      // structural guard: never swap a running node
                desires.set(i, d);
                return;
            }
        desires.add(d);
    }

    /** Step 5: the tool helper's desire leaves at the start of the next tick (never while a pick walks the list). */
    private void dropToolHelper() {
        if (toolHelperId != null && !toolHelperId.equals(stack.helper())) {   // review: it left some other way (an order's end, aa cancel)
            toolHelperDrop = toolHelperId;
            toolHelperId = null;
        }
        if (toolHelperDrop == null) return;
        String id = toolHelperDrop;
        toolHelperDrop = null;
        if (!id.equals(stack.helper()) && !stack.orders().contains(id)) {
            remove(id, "the new pickaxe helper ended");
            toolHelperEnded.accept(id);
        }
    }

    /** Judgment step 2: the aa why line of the stack ("stack: goal.iron (running) > goal.coal (waits its turn)"). */
    public String stackLine() {
        java.util.Set<String> can = new java.util.HashSet<>();
        for (Scored s : lastScored) if (s.skip() == null) can.add(s.d().id);
        Desire r = runningDesire();
        return stack.text(r == null ? null : r.id, can::contains);
    }

    /** AA_ROUND2 2: a helper's "cannot start" and the forecast are re-asked at most this often. */
    public static long probeHoldMs() { return Tuning.l("brain.probeHoldMs"); }

    /** AA_ROUND2 2: null when the desire could start now, else why not (infeasible, then its probe). */
    static String canStart(Blackboard bb, Desire d) {
        try {
            String why = d.infeasible.apply(bb);
            if (why != null) return why;
            return d.probe == null ? null : d.probe.apply(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: " + d.id + " probe failed: " + e);
            return "probe failed: " + e;
        }
    }

    /**
     * The stack picks: the death line and the forecasts' helpers first, then the helper on top (if any), then the orders
     * in the order given; the first that answers RUNNING or SUCCESS wins this tick.
     *
     * @param not a desire that just ended (not picked again this tick)
     */
    private Status choose(Blackboard bb, long now, Desire not) {
        deathCheck(bb, now);                              // step 4: the death line first, idle or not
        if (stack.helper() == null) stackHelper(bb, now);  // step 3: a meal before the next order starts
        backCheck(bb);                                     // 6d: a finished line comes back
        List<Scored> all = scoreAll(bb);
        lastScored = all;
        List<Integer> order = new ArrayList<>();
        stackOrder(all, not, order, now);
        StringBuilder why = new StringBuilder();
        for (int i : order) {
            Desire d = desires.get(i);
            Scored sc = all.get(i);
            bb.pickNote("brain: " + d.id + " (" + stack.text(d.id, x -> true) + ")");
            taskSeen = false;
            Status s = d.node.tick(bb);
            if (bb.task() != null) taskSeen = true;
            if (s == Status.RUNNING) {
                running = i;
                startedAt = lastProgressAt = lastMoveAt = now;
                sig = null;
                picks++;
                notePick(d, sc, now);
                probe(bb, d.id, "RUNNING");
                return s;
            }
            if (s == Status.SUCCESS) {
                picks++;
                notePick(d, sc, now);
                ended(bb, d, s, now);
                bb.pickNote(null);
                return s;
            }
            if (why.length() > 0) why.append("; ");
            why.append(d.node.reason());
            if (d.id.equals(stack.helper())) {            // judgment step 3: the helper could not start: the order runs on
                popHelper(now);
                bb.port.log("brain: " + d.id + " could not start: " + d.node.reason());
            }
            if (d.selfCool) ended(bb, d, s, now);
            else if (!taskSeen)
                failures.rest(d.id, io.github.mojolowjo.entropybot.aa.core.Cooldown.noRunMsV(), now, d.node.reason());      // round 4A N: a no-task fail rests every desire (A1)
            if (d.lastTry) break;
        }
        bb.pickNote(null);
        if (order.isEmpty()) {
            if (pausedWhy != null) return fail("paused (" + pausedWhy + "): aa resume runs the orders again");
            probe(bb, "nothing", "no order can run");
            return fail("no order can run");
        }
        return fail(why.toString());
    }

    /**
     * The work left in an order in seconds for the food forecast: its live cost, else measured / hand.
     */
    double costOf(Blackboard bb, Desire d) {
        double live = liveCost(bb, d);
        return Double.isNaN(live) ? stats.cost(d.id, d.handCostS) : live;
    }

    /** A run ended: counted, a failure after a real task cools the desire down. */
    private void ended(Blackboard bb, Desire d, Status s, long now) {
        if (d.id.equals(stack.helper())) {                 // judgment step 3: the helper is done: the order under it runs again
            popHelper(now);                                 // review 2: every helper end rests it (a met need must not loop)
        }
        if (s == Status.SUCCESS) {
            failures.succeeded(d.id);
            if (d.selfCool && d.restMs > 0) {
                failures.rest(d.id, d.restMs, now, "done just now (a rest before it runs again)");
                // 0.39.z42: an order's rest between legs is a Tuning value (goals.legRestMs), said when it is taken
                if (d.kind == Desire.Kind.OWNER) bb.port.log(d.id + ": waiting " + d.restMs / 1000 + " s before the next leg (goals.legRestMs)");  // structural: milliseconds per second
            }
            onEnd(d, true, taskSeen, now - startedAt);
            taskSeen = false;
            return;
        }
        d.failedRun(bb, d.node.reason());                 // orders-tier: an owner order parks itself (said once, no retry)
        if (taskSeen) {
            // a self-cooling desire is held here (2 min doubling), a need by its own cooldown
            if (d.selfCool) failures.failed(d.id, null, d.node.reason(), now, bb.in);
            else failures.counted(d.id, null, d.node.reason());
            onEnd(d, false, true, now - startedAt);
        } else if (d.selfCool && d.noRunMs > 0) {
            // AA_ROUND2 3: a failure before any task rests it
            failures.rest(d.id, d.noRunMs, now, d.node.reason());
        } else if (!d.selfCool) {
            // review 2 (4, 07:52: seven picks in 60 s, each a one-second no-task fail): a need that failed without
            // starting a task rests NO_RUN_MS in the one record
            failures.rest(d.id, io.github.mojolowjo.entropybot.aa.core.Cooldown.noRunMsV(), now, d.node.reason());
        }
        taskSeen = false;
    }

    /** B2: a measured run. */
    void onEnd(Desire d, boolean ok, boolean ran, long ms) {
        if (ran) stats.record(d.id, ok, ms / 1000.0);       // B2 (2.9): only runs that started a task are measured  // structural: milliseconds per second
    }

    private Status watchdog(Blackboard bb, Desire cur, long now) {
        String s = progressSig(bb);
        Object plan = bb.fact("planning");          // review: an ask waiting for the owner's aa pick is no stall
        boolean asking = plan != null && (plan.toString().contains("asking the owner")
                || plan.toString().contains(io.github.mojolowjo.entropybot.aa.Need.WAIT_FACTS));      // review 2: a bounded settle wait is no stall
        if (!s.equals(sig) || asking || (bb.task() != null && bb.task().paused())) {
            sig = s;
            lastProgressAt = now;
            // small-2: the second clock - the position and the bag
            String m = moveSigOf(bb);
            if (!m.equals(moveSig)) {
                moveSig = m;
                lastMoveAt = now;
            }
            return Status.RUNNING;
        }
        String m = moveSigOf(bb);
        if (!m.equals(moveSig)) {
            moveSig = m;
            lastMoveAt = now;
        }
        // small-2: standing still with the bag unchanged and no task progress for FAST_STUCK_MS is a stall; the long
        // clock stays for work that moves or collects (a desire with its own patience, a shelter, keeps only its own)
        boolean waiting = bb.task() != null && bb.task().spec() != null && bb.task().spec().kind() == io.github.mojolowjo.entropybot.aa.core.TaskKind.WAIT;     // a wait stands still on purpose
        boolean fast = !waiting && cur.stuckMs == stuckMs() && now - lastMoveAt >= fastStuckMs() && now - lastProgressAt >= fastStuckMs();
        if (!fast && now - lastProgressAt < cur.stuckMs) return Status.RUNNING;
        // 0.39.z71 (D2 3.2): the step monitor (monitor.stallS) sits below this watch; it firing means the monitor said nothing
        bb.port.log("brain: outer watch fired: the step monitor said nothing (" + cur.id + ", " + (now - lastProgressAt) / 1000 + " s" + (fast ? ", no move, no bag change" : "") + ")");  // structural: milliseconds per second
        // 0.39.z48 (run I 03:18:04): an owner order's stall is the z33 source fact of its running step ("stuck 40 s at
        // <step>"): the order re-plans without it instead of parking (as z46's 180 s watch); needs keep their halt below
        if (cur.kind == Desire.Kind.OWNER && bb.task() != null) {
            long secs = (now - lastProgressAt) / 1000;  // structural: milliseconds per second
            var np = bb.port.noProgress(bb.taskId(), io.github.mojolowjo.entropybot.aa.moves.FactChange.STALL_STUCK + secs + " s");   // FK fix review: the stall word (FactChange.isStall reads it)
            // 0.39.z70 (D2 3.1, run O P5): an ended typed run is not halted here either; its task reads the run's own end next
            if (np != io.github.mojolowjo.entropybot.aa.core.JobPort.NoProgress.NOT_MINE) {
                bb.port.log("brain: " + cur.id + " " + io.github.mojolowjo.entropybot.aa.moves.FactChange.STALL_STUCK + secs + " s" + (fast ? " (no move, no bag change)" : "")
                        + (np == io.github.mojolowjo.entropybot.aa.core.JobPort.NoProgress.REPLANNED ? " - re-planned on the step's source fact"
                        : np == io.github.mojolowjo.entropybot.aa.core.JobPort.NoProgress.MONITORED ? " - left to the step monitor, which judges the running step (monitor.stallS; rule 23: one reader)"
                        : " - the typed run has ended; its own end is read next"));
                sig = progressSig(bb);
                moveSig = moveSigOf(bb);
                lastProgressAt = now;
                lastMoveAt = now;
                return Status.RUNNING;
            }
        }
        stuck++;
        String why = "stuck: " + cur.id + " made no progress for " + (now - lastProgressAt) / 1000 + "s" + (fast ? " (no move, no bag change)" : "");  // structural: milliseconds per second
        bb.port.log("brain " + why + " - halted, cooling down, the next desire runs");
        bb.port.incident("aa " + why);
        io.github.mojolowjo.entropybot.save.SaveHook.trouble("stuck", why, cur.id);
        cur.node.halt(why);
        failed(bb, cur.id, why, now);
        cur.failedRun(bb, why);                            // orders-tier: an owner order parks itself (said once, no retry)
        if (taskSeen) onEnd(cur, false, true, now - startedAt);
        taskSeen = false;
        running = -1;
        return fail(why);
    }

    /** A failure in a row: the desire cools down 2 min, doubling to 16 min. */
    void failed(Blackboard bb, String id, String why, long now) { failures.failed(id, null, why, now, bb.in); }

    public int streak(String id) { return failures.fails(id, null); }

    /** What counts as progress: the position, the bag, the task and its progress, the planner working. */
    /** small-2: position and bag only. */
    static String moveSigOf(Blackboard bb) {
        var in = bb.in;
        return (in.pos == null ? "" : in.pos[0] + "," + in.pos[1] + "," + in.pos[2]) + "|" + (in.bag == null ? 0 : in.bag.hashCode());
    }

    static String progressSig(Blackboard bb) {
        var in = bb.in;
        StringBuilder b = new StringBuilder();
        if (in.pos != null) b.append(in.pos[0]).append(',').append(in.pos[1]).append(',').append(in.pos[2]);
        // AA_ROUND2 6: the whole bag map (any item, modded too), not a list of named counts
        b.append('|').append(in.bag == null ? 0 : in.bag.hashCode());
        b.append('|').append(bb.taskId()).append(',').append(bb.task() == null ? -1 : bb.task().progressValue());
        return b.toString();
    }

    private void probe(Blackboard bb, String what, String reason) {
        String key = what + " " + reason.replaceAll("\\d+", "#");
        long now = bb.clock.now();
        if (key.equals(probeLast) && now - probeAt < probeMs()) return;
        probeLast = key;
        probeAt = now;
        bb.port.log("brain picked " + what + " -> " + reason);
    }

    // ---- for aa why / aa status ----

    /** The stack line, then the desires ("needs.food UPKEEP 1 - not wanted"), the running one first (top n). */
    public List<String> whyLines(int n) {
        List<Scored> s = new ArrayList<>(lastScored);
        Desire r = runningDesire();
        s.sort((a, b) -> Boolean.compare(b.d() == r, a.d() == r));
        List<String> out = new ArrayList<>();
        out.add(stackLine());                           // judgment step 2: the stack first (aa why, aa status)
        for (Scored x : s) {
            if (out.size() >= n + 1) break;
            out.add(x.d().id + " " + x.d().kind + " " + Math.round(x.score()) + (x.skip() != null ? " - " + x.skip() : "")
                    + (r == x.d() ? " (running)" : ""));
        }
        return out;
    }

    public List<Scored> lastScored() { return lastScored; }

    /** AA_ROUND2 3: "held: desire/option reason (n min)" per failure record holding now (aa why). */
    public List<String> heldLines(long now) { return new ArrayList<>(failures.describe(now)); }

    /** "picks 12 (3.1/min), stuck 0" for aa status. */
    public String counters(long now) {
        double min = Math.max(1, (now - Math.max(0, bornAt)) / 60000.0);  // structural: milliseconds per minute
        return "brain: picks " + picks + " (" + Math.round(picks / min * 10) / 10.0 + "/min), stuck halts " + stuck  // structural: rounded to one decimal for the text
                + ", held " + failures.heldCount(now);
    }

    @Override public void halt(String why) {
        if (running >= 0) desires.get(running).node.halt(why);
        running = -1;
        sig = null;
        taskSeen = false;
    }

    @Override public List<Node> children() {
        List<Node> k = new ArrayList<>();
        for (Desire d : desires) k.add(d.node);
        return k;
    }
}
