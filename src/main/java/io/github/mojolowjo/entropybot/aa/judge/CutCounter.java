package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Judgment step 6b (plans/judgment-stress-test.md finding A: "an interrupt is not allowed to be free"): every helper that
 * cuts an order leaves a mark on that order, by kind (the death line's call, food, heal, pickaxe). Marks count only while
 * the order gains nothing: when, since the order last took over again, the bag came to hold more of anything or the order
 * finished a step (it went mid-step and reached a step end again), its marks go. The {@code judge.cutLimit}th mark of one kind with nothing gained is the escalation: the stack holds the order
 * for {@code judge.cutRestS} seconds, says so, and the next order runs. One counter on the stack instead of a new timer in
 * each helper; it ends the deep dive (A1: swim down, air, up, down again) and the lava beside the ore (A2).
 *
 * <p>Pure (JUnit: CutCounterTest, JudgeScenariosTest). Loader notes: none.
 */
public final class CutCounter {
    private final Map<String, Map<String, Integer>> counts = new HashMap<>();
    /** The bag when each order last took over again after a cut (what "gained" is measured against). */
    private final Map<String, Map<String, Integer>> snap = new HashMap<>();
    private final Set<String> needSnap = new HashSet<>();
    /** Orders seen mid-step since they took over again, and orders that then reached a step end (a step done). */
    private final Set<String> sawMid = new HashSet<>(), stepDone = new HashSet<>();

    public static int limit() { return Tuning.i("judge.cutLimit"); }
    public static double restS() { return Tuning.get("judge.cutRestS"); }

    /**
     * The order runs on its own (no helper on top): the bag it starts again from, once after each cut; and whether it
     * stands at a step end now (a step finished since it took over again is a gain).
     */
    public void orderRuns(String order, Map<String, Integer> bag, boolean atStepEnd) {
        if (order == null) return;
        if (needSnap.remove(order)) {
            snap.put(order, Map.copyOf(bag));
            sawMid.remove(order);
            stepDone.remove(order);
        } else if (!atStepEnd) sawMid.add(order);
        else if (sawMid.contains(order)) stepDone.add(order);
    }

    /** A helper of {@code kind} cuts {@code order}: the marks of that kind since the order last gained anything. */
    public int cut(String order, String kind, Map<String, Integer> bag) {
        if (order == null) return 0;
        Map<String, Integer> was = snap.get(order);
        if (was != null && (gained(bag, was) || stepDone.contains(order))) counts.remove(order);
        int n = counts.computeIfAbsent(order, k -> new HashMap<>()).merge(kind, 1, Integer::sum);
        needSnap.add(order);
        return n;
    }

    /** The marks of an order, by kind (aa why). */
    public Map<String, Integer> marks(String order) {
        Map<String, Integer> m = counts.get(order);
        return m == null ? Map.of() : Map.copyOf(m);
    }

    /** The order left (done, cancelled, skipped) or was held: its marks go. */
    public void forget(String order) {
        counts.remove(order);
        snap.remove(order);
        needSnap.remove(order);
        sawMid.remove(order);
        stepDone.remove(order);
    }

    /** More of any item than before (eating and wear only take away: no gain). */
    public static boolean gainedOver(Map<String, Integer> now, Map<String, Integer> was) { return gained(now, was); }

    static boolean gained(Map<String, Integer> now, Map<String, Integer> was) {
        for (var e : now.entrySet()) {
            Integer before = was.get(e.getKey());
            if (e.getValue() != null && e.getValue() > (before == null ? 0 : before)) return true;
        }
        return false;
    }
}
