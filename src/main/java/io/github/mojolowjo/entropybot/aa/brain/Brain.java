package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.judge.DeathLine;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * BRAIN_PLAN 2.1-2.3b (B1): one scored list of desires in the task slot, replacing the ladder and the idle chooser.
 *
 * <p>No desire runs: every desire is scored, the ones below 0 or cooling down are left out, the rest are tried from the
 * highest down (an urgent UPKEEP ranks above everything, so an owner goal never starves the bot); the first that
 * answers RUNNING or SUCCESS wins this tick (a rung that is met fails at once, as on the ladder). The last winner gets
 * {@link #BONUS} (ties go to the earlier desire).
 *
 * <p>A desire runs: it is ticked to its end. Only an UPKEEP at {@link #URGENT}+ or an OWNER goal just given that beats
 * the running one's score + {@link #BONUS} interrupts it (an owner goal only after {@link #MIN_RUN_MS}).
 *
 * <p>The stuck watchdog (2.3b): no progress (the {@link #progressSig} changes: position, bag, the task's progress, the
 * task itself) for {@link #STUCK_MS} halts the desire with a reason, counts a failure, cools it down (2 min doubling)
 * and logs an incident; the next tick picks the next best.
 */
public final class Brain extends Node {
    public static double bonus() { return Tuning.get("margin"); }
    public static double urgentV() { return Tuning.get("urgent"); }
    public static long minRunMs() { return Tuning.l("brain.minRunMs"); }
    public static long stuckMs() { return Tuning.l("brain.stuckMs"); }
    public static long fastStuckMs() { return Tuning.l("brain.fastStuckMs"); }
    public static long waitMaxS() { return Tuning.l("brain.waitMaxS"); }
    public static long waitMinS() { return Tuning.l("brain.waitMinS"); }
    public static long cdBaseMs() { return Tuning.l("brain.cdBaseMs"); }
    public static long cdMaxMs() { return Tuning.l("brain.cdMaxMs"); }
    public static long gapMs() { return Tuning.l("brain.gapMs"); }
    public static long probeMs() { return Tuning.l("brain.probeMs"); }

    /** One scored desire for {@code aa why}. */
    /** @param parked AA_ROUND2 4: the value a parked desire would have (it flows to a GATE prerequisite), else 0 */
    public record Scored(Desire d, double score, double rank, String parts, String skip, double own, double parked) {
        Scored(Desire d, double score, double rank, String parts, String skip) { this(d, score, rank, parts, skip, score, 0); }

        Scored(Desire d, double score, double rank, String parts, String skip, double own) { this(d, score, rank, parts, skip, own, 0); }
    }

    private final List<Desire> desires = new ArrayList<>();
    /** Judgment step 2: the owner's orders in the order given (TaskStack); it picks what runs while {@link #stackOn} is true. */
    final io.github.mojolowjo.entropybot.aa.judge.TaskStack stack = new io.github.mojolowjo.entropybot.aa.judge.TaskStack();

    /**
     * Judgment step 2 (m0j 2026-12-05): {@code judge.stack} 1 = the task stack picks (the outer brain only): the orders in
     * the order given, no challenger ever interrupts, no other desire runs; 0 = the scored picking as before.
     */
    public static boolean stackOn() { return Tuning.get("judge.stack") >= 1; }

    /** The task stack (aa why). */
    public io.github.mojolowjo.entropybot.aa.judge.TaskStack stack() { return stack; }
    private int running = -1, lastWinner = -1;
    /** small-4: blackboard fact, when the earliest Failures hold lapses (ms, 0 = none). */
    public static final String NEXT_LAPSE_FACT = "aa.nextLapseAt";

    /** small-4: seconds the idle wait lasts: min(60, until the next hold lapses), at least 3. */
    public static int waitSeconds(long now, long nextLapseAt) {
        if (nextLapseAt <= now) return (int) waitMaxS();
        return (int) Math.max(waitMinS(), Math.min(waitMaxS(), (nextLapseAt - now + 999) / 1000));  // structural: round up to whole seconds
    }

    private long startedAt, lastProgressAt, lastMoveAt, lastTickAt = -1;
    private String moveSig;
    private boolean taskSeen;
    private String sig;
    /** AA_ROUND2 3: the one failure record (desire holds and fails in a row; the rung pickers' option memories bind to it). */
    public Failures failures = new Failures();
    /** Review 2 (4): the blackboard fact holding the outer brain's {@link Failures} (option memories outside a rung bind to it). */
    public static final String FAILURES_FACT = "aa.failures";
    private List<Scored> lastScored = List.of();
    /** Counters for aa status. */
    public long picks, interrupts, stuck;
    /** The dashboard board's pick list: one finished choice (time ms, desire, score, the option it ran: null when the desire has none). */
    public record Pick(long t, String desire, double score, String option) {}
    public static int picksKept() { return Tuning.i("brain.picksKept"); }
    private final java.util.ArrayDeque<Pick> picked = new java.util.ArrayDeque<>();
    /** Names the option a desire's node ran (set by AaTree: an idle set's inner pick, a rung picker's chosen way); null = none. */
    public java.util.function.Function<Desire, String> optionOf = d -> null;
    /** The last {@link #PICKS_KEPT} picks, oldest first. */
    public List<Pick> lastPicks() { return List.copyOf(picked); }
    private void notePick(Desire d, Scored sc, long now) {
        String opt;
        try { opt = optionOf.apply(d); } catch (RuntimeException e) { opt = "option unreadable: " + e; }
        picked.addLast(new Pick(now, d.id, sc.score(), opt));
        while (picked.size() > picksKept()) picked.removeFirst();
    }
    public final Map<Desire.Kind, Long> interruptsByKind = new EnumMap<>(Desire.Kind.class);
    private long bornAt = -1;
    private String probeLast;
    private long probeAt = -1;

    public Brain(String id, String label, Desire... ds) {
        super(id, label);
        for (Desire d : ds) desires.add(d);
        for (Desire d : ds) if (d.kind == Desire.Kind.OWNER) stack.order(d.id);      // judgment step 2 (review): orders given at build time too
        // review 2 (4): a nested option set keeps no record of its own: it shares this brain's one record
        for (Desire d : ds) if (d.node instanceof Brain b && b.nested) b.failures = failures;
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
        stack.remove(id);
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
            if (lastWinner == i) lastWinner = -1;
            else if (lastWinner > i) lastWinner--;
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

    // ---- scoring ----

    /** A desire's score now (0..100+, below 0 = not wanted) with its parts. */
    Scored score(Blackboard bb, Desire d, long now) {
        double v;
        try {
            v = Only.apply(d.id, d.kind, d.score.applyAsDouble(bb));     // simple-tools: 'aa only <need>' silences the others
        } catch (RuntimeException e) {
            bb.port.log("brain: " + d.id + " score failed: " + e);
            return new Scored(d, -1, -1, "score failed", "score failed: " + e);
        }
        // needs-ruling 0.39.z32: while an order is wanted only a worry over its line keeps its score (Worry)
        String worry = null;
        if (orderGate && !orderPrereqs.contains(d.id)) {
            String silent = Worry.silences(d, v);
            if (silent != null) return new Scored(d, 0, 0, "silent: " + silent, "not wanted: " + silent);
            if (Worry.over(d, v)) {
                worry = Worry.text(d, v);
                worries.add(d.id);
            }
        }
        String parkedWhy = null;
        if (v >= 0 && v < 100) {                       // feasibility: no source for a required input = parked, not worth 38  // structural: the score scale tops at 100 (the owner's aa do); under it a desire is not an order
            try {
                parkedWhy = d.infeasible.apply(bb);
            } catch (RuntimeException e) {
                bb.port.log("brain: " + d.id + " feasibility failed: " + e);
            }
        }
        String skip = v < 0 ? "not wanted" : null;
        long cu = failures.until(d.id, null);
        // the owner's aa do (100) is never held by the brain's own cooling (the rung forgets its cooldown itself)
        if (skip == null && cu > now && v < 100) skip = "cooling " + (cu - now + 999) / 1000 + "s (" + failures.fails(d.id, null) + " fails)";  // structural: the score scale tops at 100; round up to whole seconds
        String parts = String.valueOf(Math.round(v));
        if (d.detail != null) {
            try {
                parts = d.detail.apply(bb);
            } catch (RuntimeException e) {
                bb.port.log("brain: " + d.id + " detail failed: " + e);
            }
        }
        double live = parkedWhy != null ? Double.NaN : liveCost(bb, d);
        if (d.kind == Desire.Kind.PROGRESS && v >= 0 && v < 100) {  // structural: the score scale tops at 100 (the owner's aa do)
            // B2 (2.2, 2.9): value x P(success) / (1 + cost / C), cost and P measured after 3 runs; AA_ROUND2 1: the
            // picker's live cost first
            double p = Curves.pSuccess(failures.fails(d.id, null), stats.n(d.id), stats.ok(d.id));
            double c = Double.isNaN(live) ? stats.cost(d.id, d.handCostS) : live;
            double value = v;
            v = Curves.progress(value, p, c);
            parts = "value " + Math.round(value) + " x P " + Math.round(p * 100) / 100.0 + " / cost " + Math.round(c) + "s "  // structural: percent
                    + (!Double.isNaN(live) ? "live" : stats.n(d.id) >= BrainStats.minRuns() ? "measured" : "hand");
        } else if (d.kind == Desire.Kind.UPKEEP && v >= 0 && v < Tuning.get("urgent") && !Double.isNaN(live)) {
            // AA_ROUND2 1: a far source does not pull the bot off a task it is close to finishing; urgent is never divided
            double value = v;
            v = value / (1 + live / Curves.costC());
            parts = "value " + Math.round(value) + " / cost " + Math.round(live) + "s live";
        }
        Desire.Exposure ex = workExposure(bb, d);
        if (v >= 0 && v < 100 && ex != Desire.Exposure.ANY && Night.hostile(bb)) {  // structural: the score scale tops at 100 (the owner's aa do)
            // AA_ROUND2 4 (was B3's +/-10): the night's danger makes surface work dearer and work under ground cheaper;
            // review 2 item 1: before the urgent test, so post-death tools at the surface (98) fall under the shelter
            double danger = danger(bb), m = exposureFactor(ex, danger);
            v = v >= Tuning.get("urgent") ? v * m : Math.min(Tuning.get("urgent") - 1, v * m);      // review: the night never makes a desire urgent
            parts += " night x" + Math.round(m * 100) / 100.0 + " (danger " + Math.round(danger * 100) / 100.0 + ")";  // structural: percent
        }
        if (worry != null) parts += " " + worry;
        if (parkedWhy != null) return new Scored(d, 0, 0, "parked (infeasible)", "parked: " + parkedWhy, 0, cu > now ? 0 : Math.max(0, v));
        double rank = v + (urgent(d, v) ? 1000 : 0);
        double pv = 0;
        if (d.parkedValue != null) {
            try {
                pv = Math.max(0, d.parkedValue.applyAsDouble(bb));
            } catch (RuntimeException e) {
                bb.port.log("brain: " + d.id + " parked value failed: " + e);
            }
        }
        // chop C: a desire at 0 never starts (it would be ended as 'its reason is gone' 5 s later, every 5 s); the brain's
        // idle is the wait option, which keeps its own score
        if (skip == null && v <= 0) skip = "not wanted (score 0 never starts)";
        return new Scored(d, v, rank, parts, skip, v, pv);
    }

    /** The night's danger now (Costs.nightDanger at the current facts); 0 when monsters do not spawn (day, Peaceful). */
    public static double danger(Blackboard bb) {
        if (!Night.hostile(bb)) return 0;
        var in = bb.in;
        return Costs.nightDanger(in.difficulty, in.armorPoints, in.health, in.maxHealth, in.torchesNear, in.hostilesNear);
    }

    /** Under this much ground over the bot it is not at the surface (AaLadder.SURFACE_DEPTH). */
    static int surfaceDepth() { return Tuning.i("brain.surfaceDepth"); }

    /**
     * AA_ROUND4 B1: blackboard fact, an {@code IntBinaryOperator} (x, z) -> the surface's y there (the heightmap the adapter
     * keeps; {@link Integer#MIN_VALUE} = not loaded).
     */
    public static final String SURFACE_Y_FACT = "aa.surfaceY";

    /**
     * AA_ROUND4 B1 (danger where the work is): the night factor follows the site of the work, not a label. A trumping or
     * night-proof desire (shelter, hide, sleep, danger, the owner's help) is never discounted. A desire with a site (its
     * chosen option's target, the base...) is UNDER when the site is {@link #SURFACE_DEPTH}+ under the surface there (the
     * heightmap fact; unknown: the bot's own surface), else SURFACE. A desire with no site keeps its label as an override
     * (idle stone/coal UNDER, wood SURFACE); an ANY one with no site goes by where the bot is.
     */
    static Desire.Exposure workExposure(Blackboard bb, Desire d) {
        if (d.nightProof || d.trumps) return Desire.Exposure.ANY;
        Site s = d.siteOf(bb);
        if (s == null) {
            if (d.exposure != Desire.Exposure.ANY) return d.exposure;
            return bb.in.underDepth >= surfaceDepth() ? Desire.Exposure.UNDER : Desire.Exposure.SURFACE;
        }
        return siteUnder(bb, s) ? Desire.Exposure.UNDER : Desire.Exposure.SURFACE;
    }

    /** The site is SURFACE_DEPTH+ under the surface above it (the heightmap; else the bot's surface: its y + ground over it). */
    static boolean siteUnder(Blackboard bb, Site s) {
        int surface = Integer.MIN_VALUE;
        if (bb.fact(SURFACE_Y_FACT) instanceof java.util.function.IntBinaryOperator h) {
            try {
                surface = h.applyAsInt(s.x(), s.z());
            } catch (RuntimeException e) {
                bb.port.log("brain: surface height failed: " + e);
            }
        }
        if (surface == Integer.MIN_VALUE) {
            int[] me = bb.in.pos;
            if (me == null || me.length < 3) return false;  // structural: a position has 3 coordinates
            surface = me[1] + Math.max(0, bb.in.underDepth);
        }
        return s.y() <= surface - surfaceDepth();
    }

    /** SURFACE 1 / (1 + danger), UNDER 1 + danger / 2, ANY 1. */
    public static double exposureFactor(Desire.Exposure e, double danger) {
        return switch (e) {
            case SURFACE -> 1 / (1 + danger);
            case UNDER -> 1 + danger / 2;
            case ANY -> 1;
        };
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

    static boolean urgent(Desire d, double v) { return d.kind == Desire.Kind.UPKEEP && v >= Tuning.get("urgent"); }

    /** B2 (2.9): measured runs per desire (the adapter loads and saves them). */
    public final BrainStats stats = new BrainStats();

    /**
     * Every desire scored now, in list order. B2 (2.2): a wanted desire whose {@code prereq} names another wanted desire
     * lifts it to at least {@link Curves#FLOW} of its score (two rounds, so a chain flows); interrupts use the own score only.
     */
    public List<Scored> scoreAll(Blackboard bb) {
        long now = bb.clock.now();
        // needs-ruling 0.39.z32: the owner's orders first; one wanted (and the full set on) gates the rest (Worry)
        Scored[] first = new Scored[desires.size()];
        boolean wanted = false;
        orderGate = false;
        worries.clear();
        for (int i = 0; i < first.length; i++) {
            Desire d = desires.get(i);
            if (d.kind != Desire.Kind.OWNER) continue;
            first[i] = score(bb, d, now);
            if (first[i].skip() == null && first[i].score() > 0) wanted = true;
        }
        orderGate = Worry.gates(wanted);
        lastGate = orderGate;
        // an order's own prerequisite (Goals.prereq: the need its chain waits on) is part of the order, never silenced
        orderPrereqs.clear();
        if (orderGate) for (int i = 0; i < first.length; i++) {
            if (first[i] == null || first[i].skip() != null || first[i].score() <= 0) continue;
            try {
                String p = desires.get(i).prereq.apply(bb);
                if (p != null) orderPrereqs.add(p);
            } catch (RuntimeException e) {
                bb.port.log("brain: " + desires.get(i).id + " prereq failed: " + e);
            }
        }
        List<Scored> out = new ArrayList<>();
        for (int i = 0; i < first.length; i++) out.add(first[i] != null ? first[i] : score(bb, desires.get(i), now));
        orderGate = false;
        Map<String, Integer> at = new HashMap<>();
        for (int i = 0; i < out.size(); i++) at.put(out.get(i).d().id, i);
        // AA_ROUND2 4: an under-ground stock-up that could run now (not held, not parked): the night shelter may yield to it
        for (Scored s : out)
            if (s.d().kind == Desire.Kind.UPKEEP && s.d().exposure == Desire.Exposure.UNDER && s.skip() == null && s.score() > 0) bb.fact(UNDER_WANTED_FACT, now);
        double[] own = new double[out.size()], flow = new double[out.size()];
        String[] from = new String[out.size()];
        for (int i = 0; i < own.length; i++) own[i] = out.get(i).score();
        for (int round = 0; round < 2; round++) {
            double[] next = new double[own.length];
            String[] nf = new String[own.length];
            for (int i = 0; i < own.length; i++) {
                if (own[i] < 0) continue;
                String p;
                try {
                    p = out.get(i).d().prereq.apply(bb);
                } catch (RuntimeException e) {
                    p = null;
                }
                Integer j = p == null ? null : at.get(p);
                if (j == null || j == i || own[j] < 0) continue;
                // AA_ROUND2 4: a desire parked by a gate gives the value it would have to that gate
                double base = out.get(j).d().kind == Desire.Kind.GATE ? Math.max(own[i], out.get(i).parked()) : own[i];
                // a prerequisite is worth at least FLOW of what it unlocks (the best giver; values never add up past it)
                double give = Tuning.get("flow") * Math.max(base, base + flow[i]) - own[j];
                if (give <= next[j]) continue;
                next[j] = give;
                nf[j] = null;
                nf[j] = "(at least " + Math.round(Tuning.get("flow") * 100) + "% of " + out.get(i).d().id + ": +" + Math.round(give) + ")";
            }
            flow = next;
            from = nf;
        }
        for (int i = 0; i < out.size(); i++) {
            if (flow[i] <= 0) continue;
            Scored s = out.get(i);
            double v = s.score() + flow[i];
            out.set(i, new Scored(s.d(), v, s.rank() + flow[i], s.parts() + " " + from[i], s.skip(), s.own(), s.parked()));
        }
        return out;
    }

    // ---- the tick ----

    @Override protected Status run(Blackboard bb) {
        long now = bb.clock.now();
        if (!nested) bb.fact(FAILURES_FACT, failures);
        if (!nested) bb.fact(NEXT_LAPSE_FACT, nextLapse(now));      // small-4: the idle wait ends when the next hold does (nested holds too)
        bonus = Personality.of(bb).get("margin");          // B3 (2.4): the commitment margin is the personality's
        if (bornAt < 0) bornAt = now;
        dropToolHelper();                                   // judgment step 5: the tool helper's order leaves between ticks
        if (stacked() && stack.helper() != null && prevTickForWear >= 0) wearAt += now - prevTickForWear;   // review: helper time is no order wear
        prevTickForWear = now;
        boolean gap = lastTickAt >= 0 && now - lastTickAt > gapMs();
        long prevTick = lastTickAt;
        lastTickAt = now;
        if (running >= 0) {
            Desire cur = desires.get(running);
            if (gap) {                                 // the slot was paused (danger, held): that time is no stall
                startedAt += now - prevTick;
                lastProgressAt = lastMoveAt = now;
            }
            // judgment step 4: the death line is the one thing that cuts whatever runs, mid-step
            if (stacked() && deathCheck(bb, now)) {         // (false while the way out itself runs: it is already on top)
                String why = "death line: " + stack.text(null, x -> true);
                bb.port.log("brain: " + why);
                cur.node.halt(why);
                running = -1;
                return choose(bb, now, null);
            }
            // judgment step 2: on the stack nothing else interrupts the running order
            Scored beat = stacked() ? stackScore(bb) : challenger(bb, cur, now);
            // judgment step 3: between two steps of the running order, the forecast may put a meal on top of it
            if (stacked() && cur.kind == Desire.Kind.OWNER && stack.helper() == null && stackHelper(bb, now)) {
                String why = "paused at a step end for " + stack.helper() + ": " + stack.text(null, x -> true);
                bb.port.log("brain: " + why);
                cur.node.halt(why);
                running = -1;
                return choose(bb, now, null);
            }
            if (beat != null) {
                interrupts++;
                interruptTimes.addLast(now);
                interrupter = beat.d();
                interruptsByKind.merge(beat.d().kind, 1L, Long::sum);
                String why = (beat.d().kind == Desire.Kind.OWNER ? "urgent: the owner's new goal " : "urgent: ") + beat.d().id + " "
                        + Math.round(beat.score()) + " beat " + cur.id + " " + Math.round(curScore) + " + " + Math.round(bonus);
                bb.port.log("brain switch: " + why);
                cur.node.halt(why);
                if (beat.d().kind == Desire.Kind.OWNER) beat.d().freshUntil = -1;
                running = -1;
                return choose(bb, now, cur);
            }
            // jobs (owner 2026-10-22): the replan, the goal-met and the reason-gone checks wait for a job boundary
            boolean mid = JobBoundary.mid();
            if (!mid) replanWhileRunning(bb, now);
            Status s = cur.node.tick(bb);
            if (bb.task() != null) taskSeen = true;
            mid = JobBoundary.mid();
            Scored mine = mid || lastScored.size() <= running ? null : lastScored.get(running);
            Boolean metNow = mine == null || s != Status.RUNNING ? null : cur.metNow(bb);
            // aa-switch2 (r2-iron: "night.sleep wanted -1" 0.5 s after its pick): a score <= 0 ends the task only after
            // ZERO_END_MS without a break, and never while the desire's own probe answer is held (a flicker); met = done at once
            boolean helperRun = stacked() && cur.id.equals(stack.helper());     // judgment step 3: a helper ends when done or met, not on its score
            boolean goneNow = s == Status.RUNNING && mine != null && reasonGone(mine, metNow)
                    && (Boolean.TRUE.equals(metNow) || !probeFlicker(cur, now)) && (!helperRun || Boolean.TRUE.equals(metNow));
            if (!goneNow || gap) goneSince = -1;
            else if (goneSince < 0) goneSince = now;
            if (goneNow && (Boolean.TRUE.equals(metNow) || now - goneSince >= zeroEndMs())) {          // day-check: the reason is gone; the commitment margin must not keep it alive
                // aa-gate: the desire's own check met = its work is done (a met rung, day for the shelter, healed): no pointless switch
                String why = (Boolean.TRUE.equals(metNow) ? "done: its own check is met: " : "its reason is gone: ") + cur.id + " wanted " + Math.round(mine.score()) + " (" + mine.parts() + ")";
                bb.port.log("brain: ends " + cur.id + ": " + why);
                cur.node.halt(why);
                if (helperRun) popHelper(now);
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

    /** aa-switch2: how long a running desire's score must stay at or below 0 before the day-check ends it. */
    public static long zeroEndMs() { return Tuning.l("brain.zeroEndMs"); }
    /** aa-switch2: since when the running desire's reason has been gone without a break (-1: it is not). */
    private long goneSince = -1;

    /** aa-switch2: the running desire's own "cannot start" probe answer is held: its -1 is that flicker, not a gone reason. */
    private boolean probeFlicker(Desire cur, long now) {
        Held h = probeHeld.get(cur.id);
        return h != null && now - h.at() < probeHoldMs();
    }

    /** day-check: a running desire (not the owner's) whose desire fell to 0 or below, or is no longer wanted, ends. */
    static boolean reasonGone(Scored c) { return reasonGone(c, null); }

    /**
     * aa-night2 P0 3: with the running desire's own predicate ({@code met}, null = none) that alone decides: a gate whose
     * flow dried up (score -1 while its climb still runs) is not a gone reason ("needs.surface wanted -1" live).
     */
    static boolean reasonGone(Scored c, Boolean met) {
        if (c.d().kind == Desire.Kind.OWNER) return false;
        if (met != null) return met;
        return c.score() <= 0 && (c.skip() == null || c.skip().startsWith("not wanted"));
    }

    /** aa-night2 P0 1: the food bar under which eating beats a trumping (night) desire. */
    public static int trumpFood() { return Tuning.i("trumpFood"); }

    /**
     * aa-night2 P0 1: a desire marked {@link Desire#trumps()} at its full score ({@link Costs#SHELTER_MAX}: the full night
     * at the surface) beats the running one whatever its number and the commitment margin; only food under
     * {@link #TRUMP_FOOD} and another trumping desire keep running.
     */
    static boolean trumps(Blackboard bb, Scored s, Desire cur) { return trumps(bb, s, cur, 0); }

    /**
     * AA_STEP2 1 (round 5: "urgent: danger 99 beat night.hide 99 + 15" and back every ~3 s): a running desire at the cap
     * itself is never trumped; the commitment margin decides between two at the cap, so they cannot alternate.
     */
    static boolean trumps(Blackboard bb, Scored s, Desire cur, double curScore) {
        if (curScore >= Tuning.get("shelterMax")) return false;
        // AA_CLEANUP 4: a desire that trumps the trumping ones (danger) beats a running shelter or hide at its full score too
        if (!s.d().trumps || s.own() < Tuning.get("shelterMax") || (cur.trumps && !(s.d().overTrumps && !cur.overTrumps))) return false;
        return !(cur.id.equals("needs.food") && bb.in.food < Tuning.get("trumpFood"));
    }

    /** needs-ruling 0.39.z32: the order gate while scoring (Worry), the last scoring's gate, and the worries over their line then. */
    private boolean orderGate, lastGate;
    private final java.util.Set<String> worries = new java.util.HashSet<>(), orderPrereqs = new java.util.HashSet<>();

    /** needs-ruling 0.39.z32: an order gated the last scoring (aa why). */
    public boolean orderGated() { return lastGate; }

    private double curScore;
    /** The commitment bonus now (the personality's margin, default {@link #BONUS}). */
    private double bonus = Tuning.get("margin");

    private Scored challenger(Blackboard bb, Desire cur, long now) {
        List<Scored> all = scoreAll(bb);
        lastScored = all;
        Scored c = all.get(running);
        curScore = Math.max(0, c.score());
        wouldNote.clear();
        List<Scored> cands = new ArrayList<>();
        for (Scored s : all) {
            // 100 is the owner's aa do (its command preempts by itself): never an interrupt here
            boolean canUrge = s.d() != cur && s.skip() == null && s.score() < 100 && urgent(s.d(), s.own());  // structural: the score scale tops at 100 (the owner's aa do)
            if (!canUrge) s.d().urgentSince = -1;          // review: the grace starts afresh every time
            if (s.d() == cur || s.skip() != null || s.score() >= 100) continue;  // structural: the score scale tops at 100 (the owner's aa do)
            // needs-ruling 0.39.z32: a worry over its line preempts the running order's step, mid-job too (Worry)
            if (lastGate && cur.kind == Desire.Kind.OWNER && worries.contains(s.d().id)) {
                cands.add(s);
                continue;
            }
            // jobs (owner 2026-10-22): mid-job only danger (a trumping desire) and starving food interrupt; the rest waits for the boundary
            if (JobBoundary.mid() && !s.d().trumps && !(s.d().id.equals("needs.food") && bb.in.food < Tuning.get("trumpFood"))) continue;
            // grace: an urgent challenger with a grace waits that long after it turned urgent (the running step finishes)
            if (canUrge) {
                if (s.d().urgentSince < 0) s.d().urgentSince = now;
                if (now - s.d().urgentSince < s.d().graceMs) continue;
            }
            boolean owner = s.d().kind == Desire.Kind.OWNER && s.d().freshUntil > now && now - startedAt >= minRunMs();
            // AA_STEP2 review 1: the cap guard is only between trumping desires; food under TRUMP_FOOD and the owner's
            // fresh order still beat a running trumping one (danger waiting out the night at 99)
            if (cur.trumps && !s.d().trumps && (owner || s.d().id.equals("needs.food") && bb.in.food < Tuning.get("trumpFood") && s.score() > 0)) {
                cands.add(s);
                continue;
            }
            // and the other way round: starving food keeps the slot against a trumping desire (no flip back)
            if (s.d().trumps && cur.id.equals("needs.food") && bb.in.food < Tuning.get("trumpFood")) continue;
            if (!urgent(s.d(), s.own()) && !owner) continue;
            if (urgent(cur, c.own()) && !urgent(s.d(), s.own())) continue;     // an owner goal never breaks urgent upkeep
            // urgent upkeep breaks an owner goal whatever its number; otherwise the challenger must beat score + bonus
            boolean overOwner = urgent(s.d(), s.own()) && cur.kind == Desire.Kind.OWNER;
            if (!overOwner && !trumps(bb, s, cur, curScore) && s.score() <= curScore + bonus) continue;
            cands.add(s);
        }
        if (cands.isEmpty()) return null;
        cands.sort((a, b) -> Double.compare(b.rank(), a.rank()));
        // AA_ROUND2 2: at most MAX_INTERRUPTS_PER_MIN; over the cap a challenger waits
        while (!interruptTimes.isEmpty() && now - interruptTimes.peekFirst() >= 60_000) interruptTimes.removeFirst();  // structural: the interrupt limit counts per minute (60 000 ms)
        if (interruptTimes.size() >= maxInterruptsPerMin()) {
            // director 2026-10-19: upkeep at CAP_EXEMPT+ (starving) is not capped; it still needs the probe below
            cands.removeIf(s -> {
                boolean exempt = s.d().kind == Desire.Kind.UPKEEP && s.own() >= Tuning.get("capExempt");
                if (!exempt) wouldNote.put(s.d().id, "interrupt cap");
                return !exempt;
            });
            if (cands.isEmpty()) return null;
        }
        // AA_ROUND2 2: only a challenger that can start a task may halt the running one
        for (Scored s : cands) {
            // a "cannot start" answer is kept PROBE_HOLD_MS (a rung probe asks the planner and re-scores options)
            Held held = probeHeld.get(s.d().id);
            String why;
            if (held != null && now - held.at() < probeHoldMs()) why = held.why();
            else {
                why = canStart(bb, s.d());
                if (why == null) probeHeld.remove(s.d().id);
                else probeHeld.put(s.d().id, new Held(why, now));
            }
            if (why == null) return s;
            wouldNote.put(s.d().id, why);
        }
        return null;
    }

    /** Judgment step 2: this brain picks by the task stack (the outer brain, the switch on). */
    private boolean stacked() { return !nested && stackOn(); }

    /** Judgment step 2: the scoring still runs for aa why and the parked / cooling reasons; it never names a challenger. */
    private Scored stackScore(Blackboard bb) {
        lastScored = scoreAll(bb);
        wouldNote.clear();
        return null;
    }

    /** Judgment step 2: the stack's orders that can run now (not parked, not cooling, wanted), first given first. */
    private void stackOrder(List<Scored> all, Desire not, List<Integer> order, long nowMs) {
        java.util.Map<String, Integer> at = new java.util.HashMap<>();
        for (int i = 0; i < all.size(); i++) {
            Scored s = all.get(i);
            if (s.d().kind == Desire.Kind.OWNER && s.skip() == null && s.score() > 0 && s.d() != not) at.put(s.d().id, i);
        }
        String h = stack.helper();
        if (h != null && stack.orders().isEmpty() && !h.equals(SAFE_HELPER)) {   // a helper serves an order: none left, none needed (the death line serves the bot)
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

    private int indexOf(String id) {
        for (int i = 0; i < desires.size(); i++) if (desires.get(i).id.equals(id)) return i;
        return -1;
    }

    /** Judgment step 3: a helper runs on the stack's word, whatever its own score (orders-only mode silences it); never parked or cooling. */
    private static boolean helperRunnable(Scored s) { return s.skip() == null || s.skip().startsWith("not wanted"); }

    // ---- judgment step 3: the food forecast on the stack ----

    // ---- judgment step 4: the death line on the stack ----

    /** The helper that takes the smallest safe move (AaDesires.safe: the adapter's way out). */
    public static final String SAFE_HELPER = "judge.safe";
    /** Blackboard facts: the body (DeathLine.Body, the adapter's each sense) and the last verdict (DeathLine.Verdict). */
    public static final String BODY_FACT = "judge.body";
    public static final String LINE_FACT = "judge.line";
    /** The death line's verdict for the facts; a test world sets its own. */
    public java.util.function.Function<Blackboard, DeathLine.Verdict> deathLine =
            b -> b.fact(BODY_FACT) instanceof DeathLine.Body body ? DeathLine.at(body) : DeathLine.Verdict.NONE;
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
        if (!stacked()) return false;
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
        stack.push(SAFE_HELPER, v.call().name().toLowerCase(java.util.Locale.ROOT) + ": " + v.why());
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

    /** The helper leaves the stack; it rests the forecast's look-ahead before it can be pushed again (whatever its end). */
    private void popHelper(long now) {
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
        for (Scored s : lastScored) if (s.skip() == null && s.score() > 0) can.add(s.d().id);
        Desire r = runningDesire();
        return stack.text(r == null ? null : r.id, can::contains);
    }

    /** AA_ROUND2 2: a challenger's "cannot start" is re-asked at most this often. */
    public static long probeHoldMs() { return Tuning.l("brain.probeHoldMs"); }
    public static int maxInterruptsPerMin() { return Tuning.i("brain.maxInterruptsPerMin"); }
    /** Blackboard fact: when an UNDER upkeep desire last could run (ms). */
    public static final String UNDER_WANTED_FACT = "aa.underWantedAt";
    /** Upkeep this urgent is exempt from the cap (probe and false-interrupt cooldown still apply). */
    public static double capExempt() { return Tuning.get("capExempt"); }
    private record Held(String why, long at) {}
    private final Map<String, Held> probeHeld = new HashMap<>();
    private final java.util.ArrayDeque<Long> interruptTimes = new java.util.ArrayDeque<>();
    /** Per challenger id: why it would interrupt but does not (aa why). */
    private final Map<String, String> wouldNote = new HashMap<>();
    /** The last interrupt's challenger (checked on the choose right after the halt), or null. */
    private Desire interrupter;
    /** Counters for aa status: interrupts whose challenger failed at once. */
    public long falseInterrupts;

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

    /** @param not a desire just interrupted (not picked again this tick) */
    private Status choose(Blackboard bb, long now, Desire not) {
        if (stacked()) {                                      // the helpers first: a step-5 helper may join the list before it is scored
            deathCheck(bb, now);                              // step 4: the death line first, idle or not
            if (stack.helper() == null) stackHelper(bb, now);  // step 3: a meal before the next order starts
        }
        List<Scored> all = scoreAll(bb);
        lastScored = all;
        wouldNote.clear();
        List<Integer> order = new ArrayList<>();
        if (stacked()) {                                      // judgment step 2: the orders in the order given, nothing else
            stackOrder(all, not, order, now);
        }
        else {
            for (int i = 0; i < all.size(); i++) if (all.get(i).skip() == null && all.get(i).d() != not) order.add(i);
            order.sort((a, b) -> Double.compare(rankOf(all, b), rankOf(all, a)));     // stable: a tie keeps list order
            if (!nested) sequence(bb, all, order, now);
        }
        StringBuilder why = new StringBuilder();
        Desire checkFalse = interrupter;
        interrupter = null;
        for (int k = 0; k < order.size(); k++) {
            int i = order.get(k);
            Desire d = desires.get(i);
            Scored sc = all.get(i);
            bb.pickNote("brain: " + d.id + " " + Math.round(sc.score()) + (i == lastWinner ? "+" + Math.round(bonus) : "") + " [" + sc.parts() + "]" + top3(all, i));
            taskSeen = false;
            Status s = d.node.tick(bb);
            if (bb.task() != null) taskSeen = true;
            if (s == Status.RUNNING) {
                running = i;
                lastWinner = i;
                startedAt = lastProgressAt = lastMoveAt = now;
                goneSince = -1;
                sig = null;
                picks++;
                notePick(d, sc, now);
                probe(bb, d.id, "RUNNING (" + Math.round(sc.score()) + top3(all, i) + ")");
                return s;
            }
            if (s == Status.SUCCESS) {
                lastWinner = i;
                picks++;
                notePick(d, sc, now);
                ended(bb, d, s, now);
                bb.pickNote(null);
                return s;
            }
            if (why.length() > 0) why.append("; ");
            why.append(d.node.reason());
            if (stacked() && d.id.equals(stack.helper())) {            // judgment step 3: the helper could not start: the order runs on
                popHelper(now);
                bb.port.log("brain: " + d.id + " could not start: " + d.node.reason());
            }
            if (d == checkFalse && taskSeen) ended(bb, d, s, now);     // it started a task: a real run, not a false interrupt
            else if (d.selfCool && d != checkFalse) ended(bb, d, s, now);
            else if (!taskSeen && d != checkFalse && !(d.node instanceof Brain))
                failures.rest(d.id, io.github.mojolowjo.entropybot.aa.core.Cooldown.noRunMsV(), now, d.node.reason());      // round 4A N: a no-task fail rests every desire (A1)
            if (d == checkFalse && !taskSeen) {
                // AA_ROUND2 2: the interrupter could not even start: a false interrupt. It cools down (its own streak),
                // and the interrupted desire is tried next (its commitment bonus kept: lastWinner untouched)
                falseInterrupts++;
                bb.tracer.counts.pointless++;
                failed(bb, d.id, "false interrupt: " + d.node.reason(), now);
                d.failedRun(bb, d.node.reason());
                bb.port.log("brain: false interrupt by " + d.id + ": " + d.node.reason());
                if (not != null) {
                    int ni = desires.indexOf(not);
                    if (ni >= 0 && all.get(ni).skip() == null) order.add(k + 1, ni);
                }
                continue;
            }
            if (d.lastTry) break;
        }
        bb.pickNote(null);
        if (order.isEmpty()) {
            probe(bb, "nothing", "no desire can run");
            return fail("no desire can run");
        }
        return fail(why.toString());
    }

    // ---- AA_ROUND3 2: order planning within the horizon ----

    /** Blackboard fact: the horizon in seconds ({@code aa horizon}, an Integer); absent: {@link Sequencer#DEFAULT_HORIZON_S}. */
    public static final String HORIZON_FACT = "aa.horizon";
    public static long planEveryMs() { return Tuning.l("brain.planEveryMs"); }
    private Sequencer.Plan plan;
    private long planAt = -1;
    /** The plan's next after a SUCCESS (runs without the ranking deciding while its site is near), or null. */
    private String planNext;
    private String planNote;

    public static int horizon(Blackboard bb) {
        return bb.fact(HORIZON_FACT) instanceof Integer h && h > 0 ? h : Sequencer.defaultHorizonS();
    }

    static Site here(Blackboard bb) {
        int[] p = bb.in.pos;
        return p == null ? null : new Site(bb.in.dimension, p[0], p[1], p[2], 0);
    }

    /**
     * A desire's own cost in seconds for the sequencer: live, else measured/hand; AREAS (0.39.2): plus the soft way back
     * when its site lies farther from the nearest base area than the bot stands (AreaFacts.awayS, the old WayBack's
     * return leg as a price, not a scripted leg).
     */
    double costOf(Blackboard bb, Desire d) {
        double live = liveCost(bb, d);
        double c = Double.isNaN(live) ? stats.cost(d.id, d.handCostS) : live;
        Site s = d.siteOf(bb);
        if (s != null && !Double.isNaN(c)) c += io.github.mojolowjo.entropybot.aa.core.AreaFacts.awayS(bb.in.pos, new int[]{s.x(), s.y(), s.z()}, bb.in.nearestBase);
        return c;
    }

    /** Builds the plan from the ranked runnable list (winner first). */
    Sequencer.Plan buildPlan(Blackboard bb, List<Scored> all, List<Integer> order) {
        List<Sequencer.Item> items = new ArrayList<>();
        for (int i : order) {
            if (items.size() >= Sequencer.k()) break;
            Scored s = all.get(i);
            if (s.score() <= 0) continue;
            items.add(new Sequencer.Item(s.d().id, costOf(bb, s.d()), s.d().siteOf(bb)));
        }
        planHorizon = horizon(bb);
        return Sequencer.build(here(bb), items, planHorizon);
    }

    private int planHorizon = Sequencer.defaultHorizonS();

    /**
     * Rebuilds the plan and puts its first (or, right after a plan step ended SUCCESS, its next while that is still
     * wanted and its site within {@link Site#SAME}) at the head of {@code order}. Never over urgent upkeep or the owner's
     * aa do (a top rank of 100+).
     */
    private void sequence(Blackboard bb, List<Scored> all, List<Integer> order, long now) {
        String next = planNext;
        planNext = null;
        if (order.isEmpty()) return;
        try {
            plan = buildPlan(bb, all, order);
            planAt = now;
        } catch (RuntimeException e) {
            bb.port.log("brain: plan failed: " + e);
            plan = null;
            return;
        }
        Scored top = all.get(order.get(0));
        if (top.rank() >= 100) { planNote = null; planNext = next; return; }     // review: the next waits out urgent work  // structural: the score scale tops at 100 (the owner's aa do)
        String want = null;
        if (next != null) {
            int j = indexOf(all, order, next);
            Site site = j < 0 ? null : all.get(j).d().siteOf(bb);
            Site me = here(bb);
            if (j >= 0 && all.get(j).score() > 0 && site != null && me != null && site.near(me)) {
                want = next;
                planNote = "plan next " + next + " (its site is near, no re-pick)";
            } else planNote = "plan next " + next + " dropped (" + (j < 0 ? "not runnable" : all.get(j).score() <= 0 ? "not wanted" : "its site moved away") + "): the normal pick";
            bb.port.log("brain: " + planNote);
        }
        if (want == null && plan != null && plan.steps().size() > 1) want = plan.first();
        if (want == null) return;
        int j = indexOf(all, order, want);
        if (j < 0) return;
        order.remove(Integer.valueOf(j));
        order.add(0, j);
    }

    private static int indexOf(List<Scored> all, List<Integer> order, String id) {
        for (int i : order) if (all.get(i).d().id.equals(id)) return i;
        return -1;
    }

    /** "plan: iron (at ..) then coal (same place, saves 40 s)" for aa why, or null before the first plan. */
    public String planText() {
        if (plan == null) return null;
        return "plan (horizon " + planHorizon + " s): " + plan.text() + (planNote == null ? "" : "; " + planNote);
    }

    public Sequencer.Plan plan() { return plan; }

    /** Every {@link #PLAN_EVERY_MS} while a desire runs the plan is rebuilt for aa why. */
    private void replanWhileRunning(Blackboard bb, long now) {
        if (nested || planAt >= 0 && now - planAt < planEveryMs()) return;
        List<Scored> all = lastScored;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) if (all.get(i).skip() == null) order.add(i);
        order.sort((a, b) -> Double.compare(rankOf(all, b), rankOf(all, a)));
        if (running >= 0 && running < all.size()) {          // the running desire is the plan's first
            order.remove(Integer.valueOf(running));
            order.add(0, running);
        }
        planAt = now;
        try {
            plan = order.isEmpty() ? null : buildPlan(bb, all, order);
        } catch (RuntimeException e) {
            bb.port.log("brain: plan failed: " + e);
        }
    }

    private double rankOf(List<Scored> all, int i) {
        return all.get(i).rank() + (i == lastWinner ? bonus : 0);
    }

    private String top3(List<Scored> all, int skip) {
        List<Scored> s = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) if (i != skip && all.get(i).skip() == null) s.add(all.get(i));
        s.sort((a, b) -> Double.compare(b.rank(), a.rank()));
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(3, s.size()); i++) b.append(i == 0 ? "; next " : ", ").append(s.get(i).d().id).append(' ').append(Math.round(s.get(i).score()));
        return b.toString();
    }

    /** A run ended: counted, a failure after a real task lowers P and cools the desire down. */
    private void ended(Blackboard bb, Desire d, Status s, long now) {
        if (stacked() && d.id.equals(stack.helper())) {                 // judgment step 3: the helper is done: the order under it runs again
            popHelper(now);                                              // review 2: every helper end rests it (a met rung must not loop)
        }
        if (s == Status.SUCCESS) {
            failures.succeeded(d.id);
            if (!nested && plan != null) planNext = plan.next(d.id);      // AA_ROUND3 2: the plan's next runs while near
            if (d.selfCool && d.restMs > 0) {
                failures.rest(d.id, d.restMs, now, "done just now (a rest before it runs again)");
                // 0.39.z42: an order's rest between legs is a Tuning value (goals.legRestMs), said when it is taken
                if (d.kind == Desire.Kind.OWNER) bb.port.log(d.id + ": waiting " + d.restMs / 1000 + " s before the next leg (goals.legRestMs)");  // structural: milliseconds per second
            }
            if (d.kind == Desire.Kind.WANT) Wants.done(bb, d.id, now);   // B3: boredom starts over
            onEnd(d, true, taskSeen, now - startedAt);
            taskSeen = false;
            return;
        }
        d.failedRun(bb, d.node.reason());                 // orders-tier: an owner order parks itself (said once, no retry)
        if (taskSeen) {
            // P(success) drops; a self-cooling desire is held here (2 min doubling), a rung by its own cooldown
            if (d.selfCool && !d.optionHolds) failures.failed(d.id, null, d.node.reason(), now, bb.in);
            else failures.counted(d.id, null, d.node.reason());
            onEnd(d, false, true, now - startedAt);
        } else if (d.selfCool && d.noRunMs > 0) {
            // AA_ROUND2 3 (was the idle Cooldown's ranOnly): a failure before any task rests it, the next option gets its turn
            failures.rest(d.id, d.noRunMs, now, d.node.reason());
        } else if (!d.selfCool && !(d.node instanceof Brain)) {      // a nested option set (idle) gives its next option the turn
            // review 2 (4, 07:52: seven picks in 60 s, each a one-second no-task fail): a rung that failed without
            // starting a task rests NO_RUN_MS in the one record, so the next desire gets its turn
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

    /** The last scored list, highest first: "needs.iron 40 [..]" lines (top n). */
    public List<String> whyLines(int n) {
        List<Scored> s = new ArrayList<>(lastScored);
        s.sort((a, b) -> Double.compare(b.rank(), a.rank()));
        List<String> out = new ArrayList<>();
        if (stacked()) out.add(stackLine());           // judgment step 2: the stack first (aa why, aa status)
        for (Scored x : s) {
            if (out.size() >= n + (stacked() ? 1 : 0)) break;
            String would = wouldNote.get(x.d().id);
            out.add(x.d().id + " " + x.d().kind + " " + Math.round(x.score()) + " [" + x.parts() + "]" + (x.skip() != null ? " - " + x.skip() : "")
                    + (would != null ? " - would interrupt, but: " + would : "")
                    + (runningDesire() == x.d() ? " (running)" : ""));
        }
        return out;
    }

    public List<Scored> lastScored() { return lastScored; }

    /** Why this challenger would interrupt but does not (the last scoring), or null (the dashboard's live tree). */
    public String wouldWhy(String id) { return wouldNote.get(id); }

    /** AA_ROUND2 3: "held: desire/option reason (n min)" per failure record holding now (aa why). */
    public List<String> heldLines(long now) {
        List<String> out = new ArrayList<>(failures.describe(now));
        for (Desire d : desires) if (d.node instanceof Brain b && b.failures != failures) out.addAll(b.heldLines(now));
        return out;
    }

    // ---- idle as one desire (director 2026-10-19): a nested brain is one desire's option set ----

    /** This brain is one desire's option set inside another brain (it leaves the lapse fact to the outer one). */
    private boolean nested;

    public Brain nested() {
        nested = true;
        return this;
    }

    /** The earliest hold lapse here or in a nested brain (ms), 0 none. */
    public long nextLapse(long now) {
        long best = failures.nextLapse(now);
        for (Desire d : desires) {
            if (!(d.node instanceof Brain b)) continue;
            long l = b.nextLapse(now);
            if (l > 0 && (best <= 0 || l < best)) best = l;
        }
        return best;
    }

    /** Scores the options now and keeps the list (the outer desire's score, aa why, the live tree). */
    public List<Scored> scoreOptions(Blackboard bb) {
        lastScored = scoreAll(bb);
        return lastScored;
    }

    /** "picks 12 (3.1/min), interrupts 0, stuck 0" for aa status. */
    public String counters(long now) {
        double min = Math.max(1, (now - Math.max(0, bornAt)) / 60000.0);  // structural: milliseconds per minute
        return "brain: picks " + picks + " (" + Math.round(picks / min * 10) / 10.0 + "/min), interrupts " + interrupts  // structural: rounded to one decimal for the text
                + (interruptsByKind.isEmpty() ? "" : " " + interruptsByKind) + " (false " + falseInterrupts + "), stuck halts " + stuck + ", held " + failures.heldCount(now);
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
