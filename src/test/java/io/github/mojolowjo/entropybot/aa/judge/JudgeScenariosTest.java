package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Judgment step 1 (m0j 2026-12-05, plans/judgment.md 6.1): the flip-flop cases as scenarios, run on today's scored
 * brain ({@link BrainJudge}) as the baseline. Each scenario is a small world ({@link JudgeSim}); the counts that
 * matter are switches and CUT-OFFS (something left half done). The task stack (step 2 on) must pass {@link #calm} on
 * every scenario it covers.
 */
class JudgeScenariosTest {
    static final long MIN = 60_000;

    @AfterEach
    void reset() { Tuning.reset(); }

    // ---- the scenarios ----

    /**
     * AA_STEP2 round 5 ("urgent: danger 99 beat night.hide 99 + 15", and back every ~3 s): night at the surface while a
     * hostile comes and goes (2 s close, 1 s gone), no order.
     */
    static JudgeSim dangerVsNightHide() {
        JudgeSim s = new JudgeSim();
        s.night = t -> true;
        s.threat = t -> t % 3_000 < 2_000;
        return s;
    }

    /** aa-switch2 (r2-iron, 0.38.b2): night.sleep picked, "wanted -1" half a second later: the night flag flickers. */
    static JudgeSim nightFlicker() {
        JudgeSim s = new JudgeSim();
        s.night = t -> t % 10_000 >= 500;        // night, gone for half a second every 10 s
        return s;
    }

    /**
     * needs-ruling 0.39.z32 (worry food 60): a 10 min mining order, food 14 with saturation 0, 4 bread, a fast drain
     * (1 food point per 20 s of work: 30 points for the order, a test speed).
     */
    static JudgeSim hungerWhileMining() {
        JudgeSim s = new JudgeSim().order("iron", 600);
        s.food = 14;
        s.saturation = 0;
        s.bread = 4;
        s.drainPerS = 1 / 20.0;
        return s;
    }

    /** m0j question 4 (2026-12-05): a 5 min order, food 8, no food in the bag and none known. */
    static JudgeSim hungryWithNoFood() {
        JudgeSim s = new JudgeSim().order("stone", 300);
        s.food = 8;
        s.saturation = 0;
        s.drainPerS = 1 / 60.0;
        return s;
    }

    /** m0j question 2 (2026-12-05): orders run in the order given; a second order given mid-way waits its turn. */
    static JudgeSim secondOrderWaits() {
        return new JudgeSim().order("logs", 120).orderAt(30_000, "coal", 60);
    }

    /** A hostile walks by for 5 s during an order, health full: not a reason to stop (the death line is). */
    static JudgeSim passingHostile() {
        JudgeSim s = new JudgeSim().order("sand", 120);
        s.threat = t -> t >= 40_000 && t < 45_000;
        return s;
    }

    // ---- the checks ----

    /** The task stack's bar: nothing is ever cut off half done, and every order is done. */
    static void calm(JudgeSim.Result r, List<String> orders) {
        assertEquals(List.of(), r.cutOffs(), r.text());
        assertTrue(r.ordersDone().containsAll(orders), r.text());
    }

    static JudgeSim.Result run(Supplier<JudgeSim> scenario, Judge j, long maxMs) {
        JudgeSim.Result r = scenario.get().run(j, maxMs);
        System.out.println("[judge] " + j.getClass().getSimpleName() + ": " + r.text());
        return r;
    }

    // ---- the harness itself ----

    /** A judge that only runs the orders, in the order given (step 2's floor): it cuts nothing and finishes them all. */
    static class OrdersOnly implements Judge {
        final java.util.ArrayDeque<String> open = new java.util.ArrayDeque<>();

        @Override public void order(String id) { open.addLast(id); }

        @Override public void done(String what) { if (what.startsWith(ORDER)) open.remove(what.substring(ORDER.length())); }

        @Override public void failed(String what, String why) {}

        @Override public String tick(JudgeFacts f) { return open.isEmpty() ? IDLE : Judge.orderId(open.peekFirst()); }

        @Override public List<String> told() { return List.of(); }
    }

    @Test
    void theHarnessCountsNoCutOffsForAJudgeThatOnlyRunsOrders() {
        var r = run(JudgeScenariosTest::secondOrderWaits, new OrdersOnly(), 5 * MIN);
        calm(r, List.of("logs", "coal"));
        assertEquals(1, r.switches(), r.text());
        assertEquals(180, r.endMs() / 1000, r.text());
    }

    @Test
    void aMealMidStepIsACutOffAndAMealAtAStepEndIsNot() {
        Judge eatsAt = new OrdersOnly() {
            boolean ate;

            @Override public void done(String what) {
                if (what.equals(EAT)) ate = true;
                super.done(what);
            }

            @Override public String tick(JudgeFacts f) {
                long t = f.ms() - JudgeSim.START;
                return !ate && t >= 60_000 ? EAT : super.tick(f);       // 60 s = the first step's end
            }
        };
        JudgeSim s = new JudgeSim().order("iron", 120);
        s.bread = 1;
        var r = s.run(eatsAt, 5 * MIN);
        calm(r, List.of("iron"));
        assertEquals(1, r.eats(), r.text());
        s = new JudgeSim().order("iron", 120);
        s.bread = 1;
        s.stepS = 50;                                                   // now 60 s is mid-step
        Judge eatsAt2 = new OrdersOnly() {
            boolean ate;

            @Override public void done(String what) {
                if (what.equals(EAT)) ate = true;
                super.done(what);
            }

            @Override public String tick(JudgeFacts f) { return !ate && f.ms() - JudgeSim.START >= 60_000 ? EAT : super.tick(f); }
        };
        r = s.run(eatsAt2, 5 * MIN);
        assertEquals(List.of("order:iron by eat at 60.0 s"), r.cutOffs(), r.text());
    }

    // ---- today's brain: the baseline (what it does now, measured; the stack must do better where it says so) ----

    /** Danger and the night shelter, both at 99: the shelter takes over 2 s in and the danger desire is left half done. */
    @Test
    void oldBrainDangerVsNightHide() {
        var r = run(JudgeScenariosTest::dangerVsNightHide, new BrainJudge(false), 4 * MIN);
        assertEquals(List.of("safe by hide at 2.0 s"), r.cutOffs(), r.text());
        assertEquals(1, r.switches(), r.text());         // the brakes hold it at one switch now (it was every ~3 s)
    }

    /** The night flicker: the 5 s zero-end brake keeps the shelter (it was cancelled half a second in). */
    @Test
    void oldBrainNightFlicker() {
        var r = run(JudgeScenariosTest::nightFlicker, new BrainJudge(false), 2 * MIN);
        assertEquals(List.of(), r.cutOffs(), r.text());
        assertEquals(1, r.switches(), r.text());
    }

    /** Hunger while mining: food crosses the worry line (60) three times and each time the order is cut mid-step for one bread. */
    @Test
    void oldBrainHungerWhileMining() {
        var r = run(JudgeScenariosTest::hungerWhileMining, new BrainJudge(false), 20 * MIN);
        assertEquals(3, r.cutOffs().size(), r.text());
        assertTrue(r.cutOffs().stream().allMatch(c -> c.startsWith("order:iron by eat")), r.text());
        assertEquals(3, r.eats(), r.text());
        assertEquals(List.of("iron"), r.ordersDone(), r.text());
    }

    /** No food and no source: the food desire is parked; the order runs on and nothing is said (m0j wants one warning). */
    @Test
    void oldBrainHungryWithNoFood() {
        var r = run(JudgeScenariosTest::hungryWithNoFood, new BrainJudge(false), 10 * MIN);
        assertEquals(List.of(), r.cutOffs(), r.text());
        assertEquals(List.of(), r.told(), r.text());
        assertEquals(List.of("stone"), r.ordersDone(), r.text());
    }

    /** Orders in the order given: the old brain does it too (both score 70, the running one keeps the margin). */
    @Test
    void oldBrainSecondOrderWaits() {
        var r = run(JudgeScenariosTest::secondOrderWaits, new BrainJudge(false), 5 * MIN);
        calm(r, List.of("logs", "coal"));
        assertEquals(1, r.switches(), r.text());
    }

    /** A hostile passing by for 5 s at full health cuts the order (danger 99 trumps); the stack only stops for the death line. */
    @Test
    void oldBrainPassingHostile() {
        var r = run(JudgeScenariosTest::passingHostile, new BrainJudge(false), 5 * MIN);
        assertEquals(List.of("order:sand by safe at 40.0 s"), r.cutOffs(), r.text());
        assertEquals(List.of("sand"), r.ordersDone(), r.text());
    }

    // ---- the task stack (step 2: orders only; step 3: meals at step ends; the death line comes in step 4) ----

    /**
     * A hostile coming and going at night with no order: only orders and their helpers run on the stack, so it stands
     * idle (the old brain cut 1). This checks "nothing but orders runs", not danger handling (that is step 4's).
     */
    @Test
    void stackDangerVsNightHideStaysIdle() {
        var r = run(JudgeScenariosTest::dangerVsNightHide, new BrainJudge(true), 4 * MIN);
        assertEquals(List.of(), r.cutOffs(), r.text());
        assertEquals(0, r.switches(), r.text());
    }

    @Test
    void stackNightFlickerStaysIdle() {
        var r = run(JudgeScenariosTest::nightFlicker, new BrainJudge(true), 2 * MIN);
        assertEquals(0, r.switches(), r.text());
    }

    /** The passing hostile no longer cuts the order (the old brain cut it at 40 s). */
    @Test
    void stackPassingHostileKeepsTheOrder() {
        var r = run(JudgeScenariosTest::passingHostile, new BrainJudge(true), 5 * MIN);
        calm(r, List.of("sand"));
        assertEquals(0, r.switches(), r.text());
        assertEquals(120, r.endMs() / 1000, r.text());
    }

    @Test
    void stackSecondOrderWaitsItsTurn() {
        var r = run(JudgeScenariosTest::secondOrderWaits, new BrainJudge(true), 5 * MIN);
        calm(r, List.of("logs", "coal"));
        assertEquals("order:logs", r.runs().get(0).what(), r.text());
        assertEquals("order:coal", r.runs().get(r.runs().size() - 1).what(), r.text());
        assertTrue(r.endMs() <= 181_000, "at most one 250 ms brain tick between the two orders: " + r.text());
    }

    /**
     * Step 3: hunger while mining. The meals go between steps only (no cut-off; the old brain cut the order mid-step 3
     * times), and the forecast says once at the start that the bag does not cover the whole order.
     */
    @Test
    void stackHungerWhileMiningEatsOnlyAtStepEnds() {
        var r = run(JudgeScenariosTest::hungerWhileMining, new BrainJudge(true), 20 * MIN);
        calm(r, List.of("iron"));
        assertEquals(3, r.eats(), r.text());
        assertTrue(r.runs().stream().filter(x -> x.what().equals("order:iron")).allMatch(x -> x.end().equals("done") || x.end().startsWith("paused at a step end")), r.text());
        assertEquals(1, r.told().size(), r.text());
        assertTrue(r.told().get(0).startsWith("food: not enough food to finish"), r.text());
        assertTrue(r.foodEnd() >= 7, "never under the floor at the end: " + r.text());
    }

    /** Step 3: no food and no source: one warning (m0j question 4), the order runs on uncut. */
    @Test
    void stackHungryWithNoFoodSaysSoOnce() {
        var r = run(JudgeScenariosTest::hungryWithNoFood, new BrainJudge(true), 10 * MIN);
        calm(r, List.of("stone"));
        assertEquals(1, r.told().size(), r.text());
        assertTrue(r.told().get(0).contains("cannot get food: no food in the bag"), r.text());
    }

    /** Peaceful (hunger does not drain): the forecast says nothing and no meal is taken, whatever the bar. */
    @Test
    void stackOnPeacefulNeverEats() {
        JudgeSim s = new JudgeSim().order("iron", 300);
        s.food = 6;
        s.bread = 3;
        var r = run(() -> s, new BrainJudge(true), 10 * MIN);
        calm(r, List.of("iron"));
        assertEquals(0, r.eats(), r.text());
        assertEquals(List.of(), r.told(), r.text());
    }

    /** Three orders given at once run first given first, each to its end. */
    @Test
    void stackRunsThreeOrdersInTheOrderGiven() {
        JudgeSim s = new JudgeSim().order("a", 30).order("b", 30).order("c", 30);
        var r = s.run(new BrainJudge(true), 5 * MIN);
        calm(r, List.of("a", "b", "c"));
        assertEquals(List.of("a", "b", "c"), r.ordersDone(), r.text());
    }
}
