package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Water plugging (m0j 2026-11-29: plug the hole the water comes from, then pass without being pushed): which holes a
 * route planned on a {@code PlugView} needs plugged, and where. The route's wet cells are the dried cells its moves
 * pass through (feet and head, from each move's start to its end); a hole is plugged before the first move through its
 * water, from the start of a move within {@code reach} of it (the latest dry one, else the latest). A hole no start
 * reaches makes the whole plan a "no" with its reason.
 *
 * <p>Pure (JUnit: PlugsTest). Loader notes: none.
 */
public final class PlugPlan {
    /** At the start of move {@code step}: plug these sources, then wait until these cells are no longer water. */
    public record Task(int step, List<BetterBlockPos> sources, List<BetterBlockPos> wet) {}

    public final List<Task> tasks;
    public final int sources;
    public final String why;

    private PlugPlan(List<Task> tasks, int sources, String why) {
        this.tasks = tasks;
        this.sources = sources;
        this.why = why;
    }

    public boolean ok() { return why == null; }

    /** The cells a move passes through at the feet and the head, from its start to its end. */
    static List<BetterBlockPos> cells(Step s) {
        List<BetterBlockPos> out = new ArrayList<>();
        int x0 = Math.min(s.src().x, s.dest().x), x1 = Math.max(s.src().x, s.dest().x);
        int z0 = Math.min(s.src().z, s.dest().z), z1 = Math.max(s.src().z, s.dest().z);
        int y0 = Math.min(s.src().y, s.dest().y), y1 = Math.max(s.src().y, s.dest().y) + 1;   // structural: the head's cell
        for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) out.add(new BetterBlockPos(x, y, z));
        return out;
    }

    /** The holes the route needs plugged, or a "no" with the reason; an empty plan when it passes no dried cell. */
    public static PlugPlan of(List<Step> steps, Map<BetterBlockPos, List<BetterBlockPos>> dried, double reach) {
        Map<BetterBlockPos, Integer> firstWet = new java.util.LinkedHashMap<>();       // source -> the first move through its water
        Map<BetterBlockPos, Set<BetterBlockPos>> wetOf = new java.util.HashMap<>();
        Set<BetterBlockPos> allWet = new java.util.HashSet<>();
        for (int i = 0; i < steps.size(); i++) {
            for (BetterBlockPos c : cells(steps.get(i))) {
                List<BetterBlockPos> src = dried.get(c);
                if (src == null) continue;
                allWet.add(c);
                for (BetterBlockPos s : src) {
                    firstWet.putIfAbsent(s, i);
                    wetOf.computeIfAbsent(s, k -> new LinkedHashSet<>()).add(c);
                }
            }
        }
        if (firstWet.isEmpty()) return new PlugPlan(List.of(), 0, null);
        for (Step st : steps)                                                  // a plugged hole on the route walls the route (review of job-plug)
            for (BetterBlockPos c : cells(st))
                if (firstWet.containsKey(c)) return new PlugPlan(List.of(), 0, "the hole at " + c + " is on the route itself");
        TreeMap<Integer, Task> byStep = new TreeMap<>();
        for (Map.Entry<BetterBlockPos, Integer> e : firstWet.entrySet()) {
            BetterBlockPos s = e.getKey();
            int stand = -1;
            for (int k = e.getValue(); k >= 0; k--) {
                BetterBlockPos at = steps.get(k).src();
                double dx = at.x + 0.5 - (s.x + 0.5), dy = at.y + 1.62 - (s.y + 0.5), dz = at.z + 0.5 - (s.z + 0.5);   // structural: the eyes over the feet
                if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
                if (!allWet.contains(at) && !allWet.contains(at.above())) {
                    stand = k;
                    break;
                }
                if (stand < 0) stand = k;
            }
            if (stand < 0) return new PlugPlan(List.of(), 0, "no move of the route starts within reach of the hole at " + s);
            Task t = byStep.get(stand);
            List<BetterBlockPos> srcs = t == null ? new ArrayList<>() : new ArrayList<>(t.sources());
            List<BetterBlockPos> wet = t == null ? new ArrayList<>() : new ArrayList<>(t.wet());
            srcs.add(s);
            for (BetterBlockPos c : wetOf.get(s)) if (!wet.contains(c)) wet.add(c);
            byStep.put(stand, new Task(stand, srcs, wet));
        }
        return new PlugPlan(List.copyOf(byStep.values()), firstWet.size(), null);
    }
}
