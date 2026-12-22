package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Node;

import java.util.function.Function;
import java.util.function.ToDoubleFunction;

/**
 * One desire in the brain's list. Its {@code node} does the work (an owner order's job, a helper's job); {@code score}
 * only says whether it is wanted now (above 0) or not (0 or below). The task stack ({@link Brain}) picks what runs: the
 * owner's orders in the order given, with a helper (food, heal, the death line's way out) on top when it pushes one.
 *
 * <ul>
 * <li>UPKEEP: a helper the stack pushes (the food need, heal, the safe move, a new pickaxe).</li>
 * <li>OWNER: the owner's order ({@code aa want}, {@code aa build}).</li>
 * </ul>
 * m0j 2026-12-16 ("we are rebuilding it, anything old can just get thrown out"): the old scored kinds (GATE, PROGRESS,
 * WANT), the night exposure, the trumps, the worry line, the grace and the value flow went with the old brain.
 *
 * <p>Pure (JUnit: AaBrainTest, TaskStackTest). Loader notes: none.
 */
public final class Desire {
    public enum Kind { UPKEEP, OWNER }

    public final String id;
    public final Kind kind;
    public final Node node;
    final ToDoubleFunction<Blackboard> score;
    /** The hand cost (seconds) until measured: the work left an order's food forecast reads (Brain.costOf). */
    double handCostS = 300;

    public Desire(String id, Kind kind, Node node, ToDoubleFunction<Blackboard> score) {
        this.id = id;
        this.kind = kind;
        this.node = node;
        this.score = score;
    }

    /** The hand cost estimate in seconds (used until 3 runs are measured). */
    public Desire cost(double seconds) {
        handCostS = seconds;
        return this;
    }

    /** Feasibility: the reason no path exists now (a required input has no source), else null. Parks the desire. */
    Function<Blackboard, String> infeasible = bb -> null;

    /** A wanted desire with no feasible path is parked (reason in aa status); re-checked on every scoring. */
    public Desire infeasible(Function<Blackboard, String> f) {
        infeasible = f;
        return this;
    }

    /** AA_ROUND2 1: the live cost in seconds (a need picker's chosen option), NaN = unknown: the hand/measured cost. */
    Function<Blackboard, Double> liveCost;

    public Desire liveCost(Function<Blackboard, Double> f) {
        liveCost = f;
        return this;
    }

    /** AA_ROUND2 2: why this desire could not start a task now (null: it can); asked before a helper is pushed. */
    Function<Blackboard, String> probe;

    public Desire probe(Function<Blackboard, String> f) {
        probe = f;
        return this;
    }

    /**
     * orders-tier (0.39.z9): told when a run of this desire ends as a failure (its node failed, or the stuck watchdog
     * halted it) with the reason; an owner order parks itself there (said once, no retry). Null: none.
     */
    java.util.function.BiConsumer<Blackboard, String> onFail;

    public Desire onFail(java.util.function.BiConsumer<Blackboard, String> f) {
        onFail = f;
        return this;
    }

    /** Calls {@link #onFail} (a failing hook is logged, never thrown into the brain). */
    void failedRun(Blackboard bb, String why) {
        if (onFail == null) return;
        try {
            onFail.accept(bb, why);
        } catch (RuntimeException e) {
            bb.port.log("brain: " + id + " fail hook failed: " + e);
        }
    }

    /** A failed try ends this tick's picking (the next order is tried at the next pick). */
    boolean lastTry;

    public Desire lastTry() {
        lastTry = true;
        return this;
    }

    /**
     * AA_ROUND2 3: the brain holds this desire itself (its node has no Cooldown): a failure after a started task cools it
     * (2 min doubling, Failures), a failure before any task rests it {@code noRunMs}, a success rests it {@code restMs}.
     */
    boolean selfCool;
    long noRunMs, restMs;

    public Desire cools(long noRunMs, long restMs) {
        selfCool = true;
        this.noRunMs = noRunMs;
        this.restMs = restMs;
        return this;
    }

    /** B3: how long the stuck watchdog waits without progress. */
    long stuckMs = Brain.stuckMs();

    /**
     * aa-night2 P0 3: the desire's own "done" predicate. A running helper ends when this says met (judgment step 3: a
     * helper ends when done or met, not on its score).
     */
    java.util.function.Predicate<Blackboard> met;

    public Desire met(java.util.function.Predicate<Blackboard> f) {
        met = f;
        return this;
    }

    /** The own predicate: TRUE met, FALSE unmet, null none set or it failed. */
    public Boolean metNow(Blackboard bb) {
        if (met == null) return null;
        try {
            return met.test(bb);
        } catch (RuntimeException e) {
            bb.port.log("brain: " + id + " met check failed: " + e);
            return null;
        }
    }

    @Override public String toString() { return id; }
}
