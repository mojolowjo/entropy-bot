package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.aa.moves.FactChange;
import io.github.mojolowjo.entropybot.aa.moves.FailKind;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.Steps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 7 parts a, c, d and the strict failure rule (design plans/todo-designs/07a-failed-steps.md). Game logs of the
 * seeded world, 2026-12-16: iron (10:11:22.283 the craft failed on a stale planner answer, 10:11:22.294 parked as "the same
 * way failed twice" on that same answer, 29 raw iron in the bag) and coal 64 (149 veins dropped on their first walk). Fake
 * hands of {@link Z70StepCheckTest}; ticks at 20 a second (game fact).
 */
class FailedStepsTest {
    @AfterEach
    void clear() {
        TestData.clear();
        FactChange.clear();
        Tuning.reset();
    }

    static final Step STRIP_K1 = Z70StepCheckTest.STRIP_K1;

    /** A re-planner that answers the strip again, each time as the next answer of {@code answers}; counts the fresh asks. */
    static final class Planner implements Steps.Replanner {
        final List<String> asked = new ArrayList<>(), fresh = new ArrayList<>();
        final Supplier<Steps.Answer> answers;
        final java.util.Set<String> tries = new java.util.HashSet<>();

        Planner(Supplier<Steps.Answer> answers) { this.answers = answers; }

        @Override public Steps.Routine replan(Step failed, FactChange.Fact fact, String why) {
            asked.add(fact.key());
            return new Steps.Routine(List.of(STRIP_K1), null).withAnswer(answers.get());
        }
        long upTo = Long.MIN_VALUE;
        @Override public long failedNow(Step failed) { return upTo; }
        @Override public void wantFresh(String why) { fresh.add(why); }
        @Override public java.util.Set<String> tries() { return tries; }
    }

    static Z70StepCheckTest.Hands failingStrip() {
        Z70StepCheckTest.Hands h = new Z70StepCheckTest.Hands();
        h.status = s -> Car.Status.failed("walk ended at y 70");
        h.fact = s -> Z70StepCheckTest.stripFact("walk ended at y 70 short of y 16");
        return h;
    }

    static Steps.Answer fresh(long n) { return new Steps.Answer(n, true, "planner answer " + n); }

    static Steps.Answer stale(long n) { return new Steps.Answer(n, false, "planner answer " + n + " taken stale (rule 7)"); }

    /**
     * Iron replay (d): the step fails on planner answer 17; the re-plan hands back the same answer 17 (kept) and it fails
     * again from the same cell with the same bag: no park - the strike does not count, a fresh answer is asked. Answer 18
     * then fails the same way: the second honest strike parks, with both answers, both reasons and the bag.
     */
    @Test
    void theSameAnswerTwiceAsksAFreshOneAndTwoFreshAnswersPark() {
        Z70StepCheckTest.Hands h = failingStrip();
        long[] next = {17, 17, 18};
        int[] i = {0};
        Planner p = new Planner(() -> fresh(next[Math.min(i[0]++, next.length - 1)]));
        Steps run = new Steps(h);
        run.start("goal.iron", List.of(STRIP_K1), null, 0, p, fresh(17));
        run.tick(1);                                  // strike 1 on answer 17: re-planned, answer 17 again
        assertTrue(run.running(), run.why());
        assertEquals(17, run.answer().serial());
        run.tick(2);                                  // the same try on the same answer 17: not counted
        assertTrue(run.running(), "the same answer is no second strike: " + run.why());
        assertEquals(1, p.fresh.size(), p.fresh.toString());
        assertTrue(p.fresh.get(0).contains("the same planner answer as its last failure"), p.fresh.toString());
        assertTrue(h.logged.stream().anyMatch(l -> l.contains("not counted as a strike; a fresh planner answer is asked")), h.logged.toString());
        run.tick(3);                                  // answer 18 (fresh): strike 2 of the same try - answer 17 vs 17? no: re-planned to 18 first
        // tick 2 re-planned to answer 17 (the 2nd entry); tick 3 fails on it again, not counted; the re-plan gives 18
        run.tick(4);                                  // fails on answer 18: the second honest strike
        assertEquals(Steps.Phase.FAILED, run.phase(), run.why());
        assertTrue(run.why().contains("the same way failed twice from the same place with the same bag"), run.why());
        assertTrue(run.why().contains("first try on planner answer 17: ") && run.why().contains("second try on planner answer 18: "), run.why());
        assertTrue(run.why().contains("; in the bag: "), run.why());
    }

    /**
     * 13 addendum 2 (step 0b coal 2026-12-22 04:10:28.144-.186): answer 118 failed while 119 was already asked; 119 landed and
     * named the same step again. Its failure is no second strike (it did not know of the first): a fresh answer is asked, and
     * 120, asked after the failures, is the real second one.
     */
    @Test
    void anAnswerAskedBeforeTheFailureIsNoSecondStrike() {
        Z70StepCheckTest.Hands h = failingStrip();
        long[] next = {119, 120};
        int[] i = {0};
        Planner p = new Planner(() -> fresh(next[Math.min(i[0]++, next.length - 1)]));
        p.upTo = 119;
        Steps run = new Steps(h);
        run.start("goal.coal", List.of(STRIP_K1), null, 0, p, fresh(118));
        run.tick(1);                                  // strike 1 on 118 with 119 out: re-planned to 119
        assertEquals(119, run.answer().serial());
        run.tick(2);                                  // 119 fails the same way: not counted
        assertTrue(run.running(), "119 was asked before the failure: " + run.why());
        assertEquals(1, p.fresh.size(), p.fresh.toString());
        run.tick(3);                                  // 120, asked after it: the second strike
        assertEquals(Steps.Phase.FAILED, run.phase(), run.why());
        assertTrue(run.why().contains("second try on planner answer 120: "), run.why());
    }

    /**
     * (d): an answer taken stale by rule 7 is no strike - a fresh answer is asked. If the planner still answers stale for
     * that try (it cannot settle), that failure counts (review 1: no endless loop), and the next honest one parks.
     */
    @Test
    void aStaleAnswerCountsOnlyAfterAFreshAsk() {
        Z70StepCheckTest.Hands h = failingStrip();
        List<Steps.Answer> seq = List.of(stale(18), fresh(19));
        int[] i = {0};
        Planner p = new Planner(() -> seq.get(Math.min(i[0]++, seq.size() - 1)));
        Steps run = new Steps(h);
        run.start("goal.iron", List.of(STRIP_K1), null, 0, p, stale(17));
        run.tick(1);                                  // on stale 17: not counted, a fresh answer asked
        assertTrue(run.running(), run.why());
        assertEquals(1, p.fresh.size(), p.fresh.toString());
        assertTrue(p.fresh.get(0).contains("not fresh"), p.fresh.toString());
        assertNull(run.lastFailed(), "no strike kept on a stale answer");
        run.tick(2);                                  // stale 18 after the fresh ask: counted (strike 1)
        assertTrue(run.running(), run.why());
        assertEquals(18, run.lastFailed().serial());
        assertTrue(h.logged.stream().anyMatch(l -> l.contains("stale again after a fresh answer was asked: counted")), h.logged.toString());
        run.tick(3);                                  // fresh 19: strike 2
        assertEquals(Steps.Phase.FAILED, run.phase(), run.why());
        assertTrue(run.why().contains("planner answer 18") && run.why().contains("planner answer 19"), run.why());
    }

    /** steps.parkNeedsFresh 0 restores today's rule: the same answer twice parks at once. */
    @Test
    void parkNeedsFreshOffParksAsBefore() {
        Tuning.set("steps.parkNeedsFresh", 0);
        Z70StepCheckTest.Hands h = failingStrip();
        Planner p = new Planner(() -> fresh(17));
        Steps run = new Steps(h);
        run.start("goal.iron", List.of(STRIP_K1), null, 0, p, fresh(17));
        run.tick(1);
        run.tick(2);
        assertEquals(Steps.Phase.FAILED, run.phase(), run.why());
        assertTrue(run.why().contains("the same way failed twice"), run.why());
        assertEquals(List.of(), p.fresh);
    }

    /** The failure record (a): where it stood, where it wanted, the reason class and the answer, said in the log. */
    @Test
    void aFailureCarriesWhereAndWhy() {
        Z70StepCheckTest.Hands h = failingStrip();
        Planner p = new Planner(() -> fresh(18));
        Steps run = new Steps(h);
        run.start("goal.iron", List.of(STRIP_K1), null, 0, p, fresh(17));
        run.tick(1);
        Steps.Attempt a = run.lastFailed();
        assertEquals(List.of(-55, 70, -60), a.end());
        assertEquals(List.of(-72, 16, -99), a.wanted());
        assertEquals(17, a.serial());
        assertTrue(a.fresh());
        assertTrue(h.logged.stream().anyMatch(l -> l.contains("[stood -55 70 -60, wanted -72 16 -99, ") && l.contains("planner answer 17]")), h.logged.toString());
        assertEquals(FailKind.NO_ROUTE, FailKind.of("source collect minecraft:coal", "couldn't get there (no path)"));
        assertEquals(FailKind.MISSING_ITEM, FailKind.of("bag minecraft:crafting_table", "1 crafting_table not in the bag (missing 3 oak_planks)"));
        assertEquals(FailKind.TOOL, FailKind.of("bag pickaxe tier>=2", "no pickaxe of tier 2"));
        assertEquals(FailKind.TIMED_OUT, FailKind.of("source x", "timed out after 600 s"));
        assertEquals(FailKind.OTHER, FailKind.of(null, null));
    }

    /**
     * Patch first (c), coal: the first walk failure towards a vein keeps the vein (rung 2: another approach from the feet of
     * now, said); the next walk failure towards it in this order drops it (rung 3, said).
     */
    @Test
    void aVeinIsKeptOnItsFirstWalkFailure() {
        Z70StepCheckTest.Hands h = new Z70StepCheckTest.Hands();
        Step walk = new Step.Walk(-74, 46, 68, 10);
        h.status = s -> Car.Status.failed("no path to -74 46 68");
        h.fact = s -> new FactChange.Fact("source collect minecraft:coal_ore", "couldn't get there (no path)");
        List<String> asked = new ArrayList<>();
        Steps.Replanner rp = new Steps.Replanner() {
            final java.util.Set<String> tries = new java.util.HashSet<>();
            @Override public Steps.Routine replan(Step failed, FactChange.Fact fact, String why) {
                asked.add(fact.key());
                return new Steps.Routine(List.of(walk), null);
            }
            @Override public java.util.Set<String> tries() { return tries; }
        };
        Steps run = new Steps(h);
        run.start("goal.coal", List.of(walk), 0, rp);
        run.tick(1);
        assertEquals(1, asked.size());
        assertTrue(asked.get(0).startsWith(FactChange.WALK_SHORT), "the vein is kept: " + asked);
        assertTrue(h.logged.stream().anyMatch(l -> l.contains("rung 2 - another approach; collect minecraft:coal_ore kept")), h.logged.toString());
        h.feet = new int[]{-60, 50, 60};              // the next try from elsewhere
        run.tick(2);
        assertEquals("source collect minecraft:coal_ore", asked.get(1), asked.toString());
        assertTrue(h.logged.stream().anyMatch(l -> l.contains("rung 3 - collect minecraft:coal_ore dropped")), h.logged.toString());
    }

    /** steps.patchFirst 0: the first walk failure drops the vein, as before. */
    @Test
    void patchFirstOffDropsAtOnce() {
        Tuning.set("steps.patchFirst", 0);
        Z70StepCheckTest.Hands h = new Z70StepCheckTest.Hands();
        Step walk = new Step.Walk(-74, 46, 68, 10);
        h.status = s -> Car.Status.failed("no path to -74 46 68");
        h.fact = s -> new FactChange.Fact("source collect minecraft:coal_ore", "couldn't get there (no path)");
        List<String> asked = new ArrayList<>();
        Steps run = new Steps(h);
        run.start("goal.coal", List.of(walk), 0, (failed, fact, why) -> { asked.add(fact.key()); return new Steps.Routine(List.of(walk), null); });
        run.tick(1);
        assertEquals(List.of("source collect minecraft:coal_ore"), asked);
    }

    /**
     * Strict rule: a helper or the death line cutting in is a pause. Today's code already does it (Steps.pause / resume:
     * the step keeps its place and starts again from the feet of now; the order's cut is Node.halt, a SUCCESS end that
     * records no failure): no try is recorded, nothing is re-planned, nothing dropped.
     */
    @Test
    void aCutInIsAPauseNotAFailure() {
        Z70StepCheckTest.Hands h = new Z70StepCheckTest.Hands();
        List<String> asked = new ArrayList<>();
        Steps run = new Steps(h);
        run.start("goal.iron", List.of(STRIP_K1), 0, (failed, fact, why) -> { asked.add(fact.key()); return null; });
        run.tick(1);
        run.pause("paused at a step end for judge.food");
        assertTrue(run.paused());
        h.feet = new int[]{-50, 70, -50};
        run.resume();
        run.tick(2);
        assertTrue(run.running(), run.why());
        assertEquals(STRIP_K1, run.steps().get(0));
        assertNull(run.lastFailed(), "no try recorded");
        assertEquals(List.of(), asked, "nothing re-planned, nothing dropped");
        assertEquals(2, h.started.size(), "the same step started again: " + h.started);
    }

    /** The order's re-planner names its routines by the answer its planner served while it made them. */
    @Test
    void routinesCarryTheirAnswer() {
        Steps.Routine r = new Steps.Routine(List.of(STRIP_K1), null);
        assertNull(r.answer());
        assertEquals(17, r.withAnswer(fresh(17)).answer().serial());
        assertEquals(Set.of(), Set.of());
    }
}
