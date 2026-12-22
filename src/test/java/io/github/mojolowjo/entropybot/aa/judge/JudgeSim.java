package io.github.mojolowjo.entropybot.aa.judge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongPredicate;

/**
 * Judgment step 1: a tiny world for the judgment scenarios. It holds the facts (food, saturation, health, bread in the
 * bag, the orders' work left, night, a close hostile), asks a {@link Judge} every 250 ms (AaRuntime ticks the brain
 * every 5 client ticks) what runs, plays that for the tick, and reports back done or failed. It counts every switch
 * and every CUT-OFF: something left before it was done or failed (an order, a meal, getting safe) - the flip-flop
 * m0j wants gone. Not a game: the drain is a scenario number (food points per second of order work), a bread takes
 * 1.6 s (the game's 32 ticks) and gives 5 food and 6 saturation (vanilla), starving takes half a heart every 4 s.
 */
final class JudgeSim {
    static final long TICK_MS = 250;
    static final long START = 10_000_000;
    static final long EAT_MS = 1_600;

    // the world
    int food = 20, bread;
    float saturation = 5, health = 20;
    double drainPerS;
    boolean surface = true;
    LongPredicate night = t -> false, threat = t -> false;
    final Map<String, Double> work = new LinkedHashMap<>();
    /** The order's work comes in steps of this many seconds (the planner's steps); leaving at a step end is a pause. */
    double stepS = 60;
    private final Map<String, Double> total = new HashMap<>();
    /** Orders given later: time since start (ms) -> order id with its work (s). */
    final TreeMap<Long, Map.Entry<String, Double>> later = new TreeMap<>();

    /** One run of one thing: what, from, to (ms since start), how it ended (done, failed, cut by X). */
    record Run(String what, long from, long to, String end) {}

    /** The scenario's outcome. */
    record Result(List<Run> runs, int switches, List<String> cutOffs, int eats, int failedEats, List<String> ordersDone,
                  long endMs, int foodEnd, float healthEnd, List<String> told) {
        String text() {
            StringBuilder b = new StringBuilder("switches " + switches + ", cut-offs " + cutOffs.size() + " " + cutOffs
                    + ", eats " + eats + " (failed " + failedEats + "), orders done " + ordersDone + ", end " + endMs / 1000
                    + " s, food " + foodEnd + ", health " + healthEnd + ", told " + told);
            for (Run r : runs) b.append("\n  ").append(r.from / 1000.0).append("-").append(r.to / 1000.0).append(" s ").append(r.what).append(" (").append(r.end).append(")");
            return b.toString();
        }
    }

    JudgeSim order(String id, double workS) {
        work.put(id, workS);
        total.put(id, workS);
        return this;
    }

    JudgeSim orderAt(long atMs, String id, double workS) {
        later.put(atMs, Map.entry(id, workS));
        total.put(id, workS);
        return this;
    }

    Result run(Judge j, long maxMs) {
        for (String id : work.keySet()) j.order(id);
        List<Run> runs = new ArrayList<>();
        List<String> cut = new ArrayList<>(), done = new ArrayList<>();
        int switches = 0, eats = 0, failedEats = 0;
        String cur = null;
        boolean curEnded = false;
        long curFrom = 0, eatFrom = -1;
        double hunger = 0;
        long starveAt = -1;
        Map<String, Double> left = work;
        long t = 0;
        for (; t <= maxMs; t += TICK_MS) {
            long now = START + t;
            while (!later.isEmpty() && later.firstKey() <= t) {
                var e = later.pollFirstEntry().getValue();
                left.put(e.getKey(), e.getValue());
                j.order(e.getKey());
            }
            // with orders: the scenario ends when they are all done; without: it runs to maxMs
            if (!total.isEmpty() && left.isEmpty() && later.isEmpty() && (cur == null || curEnded || Judge.IDLE.equals(cur))) break;
            String run = left.isEmpty() ? null : left.keySet().iterator().next();
            boolean stepEnd = run == null || atStepEnd(Judge.orderId(run), left);
            JudgeFacts f = new JudgeFacts(now, food, saturation, health, bread * 5, run == null ? Double.NaN : left.get(run),
                    night.test(t), surface, threat.test(t), drainPerS > 0 ? drainPerS : Double.NaN, stepEnd);
            String what = j.tick(f);
            if (!what.equals(cur) || curEnded) {
                if (cur != null) {
                    if (!what.equals(cur)) switches++;
                    if (!curEnded && atStepEnd(cur, left)) runs.add(new Run(cur, curFrom, t, "paused at a step end for " + what));
                    else if (!curEnded && !Judge.IDLE.equals(cur)) {
                        cut.add(cur + " by " + what + " at " + t / 1000.0 + " s");
                        runs.add(new Run(cur, curFrom, t, "cut by " + what));
                    } else if (!curEnded) runs.add(new Run(cur, curFrom, t, "left for " + what));
                }
                cur = what;
                curEnded = false;
                curFrom = t;
                eatFrom = -1;
            }
            // play the tick
            if (what.startsWith(Judge.ORDER)) {
                String id = what.substring(Judge.ORDER.length());
                Double w = left.get(id);
                if (w == null) throw new IllegalStateException("the judge runs " + what + ", which is no open order");
                hunger += drainPerS * TICK_MS / 1000.0;
                while (hunger >= 1) {
                    hunger -= 1;
                    if (saturation >= 1) saturation -= 1;
                    else if (food > 0) food--;
                }
                w -= TICK_MS / 1000.0;
                if (w <= 0) {
                    left.remove(id);
                    done.add(id);
                    j.done(what);
                    end(runs, what, curFrom, t + TICK_MS, "done");
                    curEnded = true;
                } else left.put(id, w);
            } else if (what.equals(Judge.EAT)) {
                if (bread == 0) {
                    failedEats++;
                    j.failed(what, "no food in the bag");
                    end(runs, what, curFrom, t + TICK_MS, "failed");
                    curEnded = true;
                } else {
                    if (eatFrom < 0) eatFrom = t;
                    if (t + TICK_MS - eatFrom >= EAT_MS) {
                        bread--;
                        food = Math.min(20, food + 5);
                        saturation = Math.min(food, saturation + 6);
                        eats++;
                        j.done(what);
                        end(runs, what, curFrom, t + TICK_MS, "done");
                        curEnded = true;
                    }
                }
            } else if (what.equals(Judge.SAFE) && !threat.test(t) || what.equals(Judge.HIDE) && dayFor(t, 10_000)) {
                j.done(what);
                end(runs, what, curFrom, t + TICK_MS, "done");
                curEnded = true;
            }
            if (food == 0) {
                if (starveAt < 0) starveAt = t;
                if (t - starveAt >= 4_000) {
                    health = Math.max(0, health - 1);
                    starveAt = t;
                }
            } else starveAt = -1;
        }
        if (cur != null && !curEnded) runs.add(new Run(cur, curFrom, t, "still running"));
        return new Result(runs, switches, cut, eats, failedEats, done, t, food, health, j.told());
    }

    /** The order stands at the end of one of its steps (or has not started): leaving it now cuts nothing. */
    private boolean atStepEnd(String what, Map<String, Double> left) {
        if (!what.startsWith(Judge.ORDER)) return false;
        String id = what.substring(Judge.ORDER.length());
        Double l = left.get(id);
        if (l == null) return true;
        double doneS = total.get(id) - l, into = doneS % stepS;
        return into < 1e-6 || stepS - into < 1e-6;
    }

    private static void end(List<Run> runs, String what, long from, long to, String how) { runs.add(new Run(what, from, to, how)); }

    /** Day (no night) for the last {@code ms}: a shelter is done once the night is really over. */
    private boolean dayFor(long t, long ms) {
        for (long x = Math.max(0, t - ms); x <= t; x += TICK_MS) if (night.test(x)) return false;
        return true;
    }

    /** How often each thing started (a run that is cut and picked again counts twice). */
    static Map<String, Integer> starts(Result r) {
        Map<String, Integer> m = new HashMap<>();
        for (Run x : r.runs()) m.merge(x.what(), 1, Integer::sum);
        return m;
    }
}
