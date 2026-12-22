package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.moves.DryRun;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.StepId;
import io.github.mojolowjo.entropybot.aa.moves.StepNeeds;
import io.github.mojolowjo.entropybot.aa.moves.Steps;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * todo 13 (design 13-take-if-it-works, m0j 2026-12-21 "ok lets do that"; the six 06b games threw 1,137 planner answers
 * away because a fact they read had moved while they thought - the bot moves and mines the whole time): a planner answer
 * is TAKEN WHEN IT STILL WORKS, not only when nothing it read has changed. This replaces "never act on a stale answer"
 * (rule 15's planner half) while planner.takeIfWorks is on. It works when, from step {@code from} on:
 * <ul>
 * <li>W2: every step that takes or uses a block at a named cell ({@link #namesBlock}) still has it - a spot that was in a
 * seen list the answer read at that cell is in that list now;</li>
 * <li>W3: the bag covers the steps (the step runner's own dry run, {@link DryRun#look});</li>
 * <li>W4: no walk the answer read was a walk and is unreachable now ({@link FactKinds#lost}).</li>
 * <li>13 addendum 2: no step of it failed after it was asked ({@link #failedSince}).</li>
 * </ul>
 * Nothing else is looked at: estimates, caves, the surface, mobs, the feet, holds and ranks may all have moved. A wrong
 * take costs one step: the step fails or its start check refuses it, and that is a look at the plan (the door). A fact the
 * answer read that its copy lacked (a fetch) is not for this class: the port goes around again as before. Pure (JUnit:
 * AnswerWorksTest). Loader notes: none.
 */
public final class AnswerWorks {
    private AnswerWorks() {}

    /**
     * Null: the answer works from step {@code from}; else one sentence saying what does not. {@code uses}: the chain's plan
     * counts per step (null: none), {@code bagNow}: the live bag (null: not readable - W3 not judged), {@code kept} / {@code
     * now}: each fact as the answer read it and as it is now (a fact missing from {@code now} is not judged).
     */
    public static String check(List<Step> steps, List<Map<String, Integer>> uses, Map<String, Integer> bagNow,
                               Map<PlanNodes.Fact, Object> kept, Map<PlanNodes.Fact, Object> now, int from) {
        return check(steps, uses, bagNow, kept, now, from, false);
    }

    /**
     * As above; {@code running}: step {@code from} is the one running now - its own target going is its progress (W2 starts
     * after it) and its own needs are its start's and end's checks (the dry run's judgeFirst false), as the step runner's.
     */
    public static String check(List<Step> steps, List<Map<String, Integer>> uses, Map<String, Integer> bagNow,
                               Map<PlanNodes.Fact, Object> kept, Map<PlanNodes.Fact, Object> now, int from, boolean running) {
        if (steps == null || steps.isEmpty()) return null;
        int start = Math.max(0, from);
        // W4: a walk the steps take (its cell is a step's cell) that was a walk is no walk now; a losing way's walk is not judged
        java.util.Set<List<Integer>> cells = new java.util.HashSet<>();
        // review (Sonnet 1, finding 5): the running step's own walk is its own check (its end, its failure), never W4's
        for (int i = running ? start + 1 : start; i < steps.size(); i++) {
            List<Integer> c = Steps.wantedCell(steps.get(i));
            if (c != null) cells.add(c);
        }
        for (var e : kept.entrySet()) {
            if (!"price".equals(e.getKey().field()) || !now.containsKey(e.getKey())) continue;
            if (!(e.getKey().key() instanceof NeedChain.PathKey k) || !cells.contains(List.of(k.x(), k.y(), k.z()))) continue;
            if (e.getValue() instanceof PathPrice.Answer a && now.get(e.getKey()) instanceof PathPrice.Answer b && FactKinds.lost(a, b))
                return "the walk to " + cellWords(e.getKey().key()) + " is " + b.kind().name().toLowerCase(java.util.Locale.ROOT) + " now"
                        + (b.reason() == null ? "" : " (" + b.reason() + ")");
        }
        // W2: the named things still exist
        for (int i = running ? start + 1 : start; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (!namesBlock(s)) continue;
            List<Integer> c = cellOf(s);
            if (c == null) continue;
            String gone = gone(c, kept, now);
            if (gone != null) return "step " + (i + 1) + " (" + s.text() + "): nothing there now (" + gone + ")";
        }
        // W3: the bag covers the steps
        if (bagNow != null && start < steps.size()) {
            List<StepNeeds> needs = new ArrayList<>();
            for (int i = start; i < steps.size(); i++)
                needs.add(StepNeeds.of(steps.get(i)).withUses(uses != null && i < uses.size() ? uses.get(i) : null));
            DryRun.Outcome dry = DryRun.look(steps, start, needs, bagNow, !running);
            if (dry.shortage() != null) return "the bag runs short: " + dry.shortage().text();
        }
        return null;
    }

    /**
     * W2's side of each step kind: true for the steps that take or use a block at their cell (a collect, a tree's cut, a
     * mine at a cell, a station taken or walked to). Every other kind passes: walks (their target is a place, its walk is
     * W4), crafts and smelts (W3), explores, caves, strips, tunnels, stands (their own find is their end). Pure.
     */
    public static boolean namesBlock(Step s) {
        return s instanceof Step.Collect || s instanceof Step.ChopTree || s instanceof Step.MineAt || s instanceof Step.TakeStation
                || s instanceof Step.ToStation;
    }

    /** The cell a W2 step names: its target ({@link Steps#wantedCell}), a collect's or a cut's spot. Null: none. Pure. */
    static List<Integer> cellOf(Step s) {
        if (s instanceof Step.Collect k && k.at() != null && k.at().length >= 3) return List.of(k.at()[0], k.at()[1], k.at()[2]);
        if (s instanceof Step.ChopTree t && t.at() != null && t.at().length >= 3) return List.of(t.at()[0], t.at()[1], t.at()[2]);
        return Steps.wantedCell(s);
    }

    /**
     * 13 addendum 2 (step 0b coal 2026-12-22 04:10:28: answer 119 was asked before the caving step ended, landed after it and
     * named the same cave again): the sentence for the first step from {@code from} on that failed after the answer
     * {@code serial} was asked, null: none. {@code failed}: each failed step and the last request out when it failed.
     */
    public static String failedSince(List<Step> steps, int from, long serial, Map<StepId, Long> failed) {
        if (steps == null || failed.isEmpty()) return null;
        for (int i = Math.max(0, from); i < steps.size(); i++) {
            Long upTo = failed.get(StepId.of(steps.get(i)));
            if (upTo != null && serial <= upTo) return "asked before the failure of " + steps.get(i).text();
        }
        return null;
    }

    /** The index of {@code running} in {@code steps} (by value, arrays by content), -1: not one of them. Pure. */
    public static int indexOf(List<Step> steps, Step running) { return indexOf(steps, running, -1); }

    /**
     * As above; {@code hint}: the runner's own index - taken when the step there is the running one (review, Sonnet 1,
     * finding 2: two equal steps in one chain, the second running, matched the first). Pure.
     */
    public static int indexOf(List<Step> steps, Step running, int hint) {
        if (steps == null || running == null) return -1;
        if (hint >= 0 && hint < steps.size() && io.github.mojolowjo.entropybot.aa.Deep.equal(steps.get(hint), running)) return hint;
        for (int i = 0; i < steps.size(); i++) if (io.github.mojolowjo.entropybot.aa.Deep.equal(steps.get(i), running)) return i;
        return -1;
    }

    /** The seen fact that had a spot at {@code cell} and has none there now ("seen minecraft:raw_iron"), null: none such. */
    static String gone(List<Integer> cell, Map<PlanNodes.Fact, Object> kept, Map<PlanNodes.Fact, Object> now) {
        for (var e : kept.entrySet()) {
            if (!"seen".equals(e.getKey().field()) || !(e.getValue() instanceof List<?> was) || !now.containsKey(e.getKey())) continue;
            if (!has(was, cell)) continue;
            Object n = now.get(e.getKey());
            // review (Sonnet 1, finding 4; 06b: a seen list is the nearest spots, a window that slides as the bot walks): gone
            // only when the list now still reaches as far as the spot was - a spot past the window's edge may still be there
            if (!(n instanceof List<?> is) || !has(is, cell) && reaches(is, distAt(was, cell))) return "seen " + e.getKey().key();
        }
        return null;
    }

    /** The spot's distance at {@code cell} in {@code spots} (as read), NaN: none. */
    private static double distAt(List<?> spots, List<Integer> cell) {
        for (Object o : spots)
            if (o instanceof NeedChain.Spot sp && sp.x() == cell.get(0) && sp.y() == cell.get(1) && sp.z() == cell.get(2)) return sp.dist();
        return Double.NaN;
    }

    /** The list holds a spot at least {@code d} away (or is empty: nothing seen at all). NaN: not known, judged as reaching. */
    private static boolean reaches(List<?> spots, double d) {
        if (spots.isEmpty() || Double.isNaN(d)) return true;
        for (Object o : spots) if (o instanceof NeedChain.Spot sp && sp.dist() >= d) return true;
        return false;
    }

    private static boolean has(List<?> spots, List<Integer> cell) {
        for (Object o : spots)
            if (o instanceof NeedChain.Spot sp && sp.x() == cell.get(0) && sp.y() == cell.get(1) && sp.z() == cell.get(2)) return true;
        return false;
    }

    private static String cellWords(Object key) {
        if (key instanceof NeedChain.PathKey k) return k.end() == io.github.mojolowjo.entropybot.aa.PathPrice.End.LEVEL ? "level y " + k.y() : k.x() + " " + k.y() + " " + k.z();
        return String.valueOf(key);
    }
}
