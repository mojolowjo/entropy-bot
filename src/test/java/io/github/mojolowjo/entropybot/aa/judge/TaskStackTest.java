package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Judgment step 2: the task stack's line of orders, and the brain's switch onto it. */
class TaskStackTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    @Test
    void ordersKeepTheOrderGivenAndAReGivenOrderKeepsItsPlace() {
        TaskStack s = new TaskStack();
        s.order("goal.iron");
        s.order("goal.coal");
        s.order("goal.iron");
        assertEquals(List.of("goal.iron", "goal.coal"), s.orders());
        assertTrue(s.remove("goal.iron"));
        assertFalse(s.remove("goal.iron"));
        assertEquals(List.of("goal.coal"), s.orders());
    }

    @Test
    void anOrderThatCannotRunIsPassedOverNotDropped() {
        TaskStack s = new TaskStack();
        s.order("a");
        s.order("b");
        s.order("c");
        assertEquals(List.of("b", "c"), s.tryOrder(id -> !id.equals("a")));
        assertEquals(List.of("a", "b", "c"), s.orders());
        assertEquals("stack: a (cannot run now) > b (running) > c (waits its turn)", s.text("b", id -> !id.equals("a")));
        assertEquals("stack: no order (idle)", new TaskStack().text(null, id -> true));
    }

    @Test
    void aHelperSitsOnTopOfTheOrdersAndLeavesWhenPopped() {
        TaskStack s = new TaskStack();
        s.order("goal.iron");
        s.push("needs.food", "eat: food 8");
        assertEquals("needs.food", s.helper());
        assertEquals("stack: needs.food (running: eat: food 8) > goal.iron (waits its turn)", s.text("needs.food", id -> true));
        s.pop();
        assertNull(s.helper());
        assertEquals(List.of("goal.iron"), s.orders());
    }

    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    static Desire order(String id, double[] score, int i) {
        return new Desire(id, Desire.Kind.OWNER, RunJob.of(id + ".job", TaskKind.WAIT, List.of(new Step.Obtain("do " + id, 1)), "brain"), b -> score[i]);
    }

    /** A later order with a higher score (the old picker's priority) does not cut the running one on the stack. */
    @Test
    void onTheStackAHigherScoredLaterOrderWaits() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 95};
        Brain br = new Brain("brain", "t");
        br.add(order("goal.a", sc, 0));
        br.tick(bb);
        br.add(order("goal.b", sc, 1).fresh(clock.now() + 600_000));
        for (int i = 0; i < 400; i++) {                     // 100 s: past the old 60 s minimum run
            clock.advance(250);
            port.step(1);
            br.tick(bb);
        }
        assertEquals("goal.a", br.runningDesire().id);
        assertEquals(1, port.started.size(), port.started.toString());
        assertTrue(br.whyLines(3).get(0).startsWith("stack: goal.a (running) > goal.b (waits its turn)"), br.whyLines(3).toString());
        port.done(1, "met");
        sc[0] = -1;
        clock.advance(250);
        br.tick(bb);                                        // goal.a ends
        clock.advance(250);
        br.tick(bb);                                        // the next in line starts
        assertEquals("goal.b", br.runningDesire().id);
    }

    /** The same case on the scored brain: the higher fresh order interrupts (the old behaviour, for contrast). */
    @Test
    void offTheStackTheHigherFreshOrderInterrupts() {
        double[] sc = {70, 95};
        Brain br = new Brain("brain", "t");
        br.add(order("goal.a", sc, 0));
        br.tick(bb);
        br.add(order("goal.b", sc, 1).fresh(clock.now() + 600_000));
        for (int i = 0; i < 400; i++) {
            clock.advance(250);
            port.step(port.started.size());
            br.tick(bb);
        }
        assertEquals("goal.b", br.runningDesire().id);
    }

    /** Only orders run on the stack: an upkeep desire scoring 100 never starts; cancelling an order takes it off the line. */
    @Test
    void onTheStackOnlyOrdersRunAndACancelLeavesTheLine() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 100};
        Brain br = new Brain("brain", "t", new Desire("needs.food", Desire.Kind.UPKEEP,
                RunJob.of("eat.job", TaskKind.FOOD, List.of(new Step.Obtain("do eat", 1)), "brain"), b -> sc[1]));
        br.tick(bb);
        assertNull(br.runningDesire());
        br.add(order("goal.a", sc, 0));
        clock.advance(250);
        br.tick(bb);
        assertEquals("goal.a", br.runningDesire().id);
        assertTrue(br.remove("goal.a", "aa cancel"));
        assertEquals(List.of(), br.stack().orders());
        clock.advance(250);
        br.tick(bb);
        assertNull(br.runningDesire());
        assertEquals(Set.of("obtain 1 do goal.a"), Set.copyOf(port.started.stream().map(t -> t.chain()).toList()));
    }

    /** Review 2: a food helper that ends at once (met without eating) rests the look-ahead; it does not loop every tick. */
    @Test
    void aHelperThatEndsAtOnceRestsInsteadOfLooping() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 50};
        Brain br = new Brain("brain", "t", new Desire("needs.food", Desire.Kind.UPKEEP,
                RunJob.of("eat.job", TaskKind.FOOD, List.of(new Step.Obtain("do eat", 1)), "brain"), b -> sc[1]));
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 9, 0f, 20f, 20, 600, false, false, false, 0.05, true);
        br.stepEnd = b -> true;
        br.add(order("goal.a", sc, 0));
        for (int i = 0; i < 400; i++) {                     // 100 s of ticks, a step end the whole time
            clock.advance(250);
            for (int id = 1; id <= port.started.size(); id++)
                if (port.started.get(id - 1).chain().contains("do eat")) port.done(id, "met");
            br.tick(bb);
        }
        long eats = port.started.stream().filter(t -> t.chain().contains("do eat")).count();
        assertTrue(eats >= 1 && eats <= 2, "eat starts " + eats + ": " + port.started);
        assertTrue(port.started.size() <= 5, port.started.toString());
    }

    /** Step 5: low hearts at a step end: the heal helper runs on top, ends at judge.healTo, the order goes on. */
    @Test
    void lowHeartsHealAtAStepEndThenTheOrderGoesOn() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70};
        Brain br = new Brain("brain", "t", io.github.mojolowjo.entropybot.aa.AaDesires.heal());
        bb.in.health = 8;
        bb.in.food = 20;
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 20, 5f, bb.in.health, 0, 600, false, false, false, 0.01, true);
        br.stepEnd = b -> true;
        br.add(order("goal.a", sc, 0));
        clock.advance(250);
        br.tick(bb);
        assertEquals("judge.heal", br.runningDesire().id, port.started.toString());
        assertTrue(port.started.get(0).chain().contains("wait 40"), port.started.toString());
        bb.in.health = 18;
        for (int i = 0; i < 3; i++) { clock.advance(250); port.step(1); br.tick(bb); }
        assertEquals("goal.a", br.runningDesire().id);
        assertNull(br.stack().helper());
    }

    /** Step 5: the pickaxe would break in the next stretch: the tool helper (a small order) runs on top, then leaves the list. */
    @Test
    void aWornPickaxeGetsANewOneOnTopAndTheHelperLeaves() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 70};
        Brain br = new Brain("brain", "t");
        int[] left = {30};
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 20, 5f, 20, 10, 600, false, false, false, 0.01, true, left[0], 0.5);
        br.stepEnd = b -> true;
        java.util.List<String> ended = new java.util.ArrayList<>();
        br.toolHelper = (b, why) -> order("goal.stone_pickaxe", sc, 1);
        br.toolHelperEnded = ended::add;
        br.add(order("goal.a", sc, 0));
        clock.advance(250);
        br.tick(bb);
        assertEquals("goal.stone_pickaxe", br.runningDesire().id, port.started.toString());
        assertEquals(java.util.List.of("goal.a"), br.stack().orders());
        left[0] = 161;                                       // the new one is in the bag
        port.done(1, "done");
        for (int i = 0; i < 4; i++) { clock.advance(250); port.step(port.started.size()); br.tick(bb); }
        assertEquals("goal.a", br.runningDesire().id);
        assertEquals(java.util.List.of("goal.stone_pickaxe"), ended);
        assertTrue(br.desires().stream().noneMatch(d -> d.id.equals("goal.stone_pickaxe")));
    }

    /** Review: a new-pickaxe helper that keeps failing is tried judge.toolTries (2) times per order, then only said. */
    @Test
    void aFailingPickaxeHelperIsTriedTwiceThenSaid() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 70};
        Brain br = new Brain("brain", "t");
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 20, 5f, 20, 10, 600, false, false, false, 0.01, true, 30, 0.5);
        br.stepEnd = b -> true;
        br.toolHelper = (b, why) -> order("goal.stone_pickaxe", sc, 1);
        br.add(order("goal.a", sc, 0));
        for (int i = 0; i < 1600; i++) {                     // 400 s: the helper fails each time it starts
            clock.advance(250);
            for (int id = 1; id <= port.started.size(); id++)
                if (port.started.get(id - 1).chain().contains("stone_pickaxe")) port.fail(id, "no way");
                else port.step(id);
            br.tick(bb);
        }
        assertEquals(2, port.started.stream().filter(t -> t.chain().contains("stone_pickaxe")).count(), port.started.toString());
        assertTrue(port.told.stream().anyMatch(l -> l.contains("2 tries to make a new one did not work")), port.told.toString());
        assertTrue(br.desires().stream().noneMatch(d -> d.id.equals("goal.stone_pickaxe")));
    }

    /** Review: a heal that gains nothing (no regeneration) is not tried again for that order; it is said once. */
    @Test
    void aHealThatGainsNothingIsNotRepeated() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70};
        Brain br = new Brain("brain", "t", io.github.mojolowjo.entropybot.aa.AaDesires.heal());
        bb.in.health = 8;
        bb.in.food = 20;
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 20, 5f, bb.in.health, 0, 600, false, false, false, 0.01, true);
        br.stepEnd = b -> true;
        br.add(order("goal.a", sc, 0));
        for (int i = 0; i < 1600; i++) {                     // 400 s; every wait ends with no heart gained
            clock.advance(250);
            for (int id = 1; id <= port.started.size(); id++)
                if (port.started.get(id - 1).chain().contains("wait")) port.done(id, "done");
                else port.step(id);
            br.tick(bb);
        }
        assertEquals(1, port.started.stream().filter(t -> t.chain().contains("wait")).count(), port.started.toString());
        assertEquals(1, port.told.stream().filter(l -> l.startsWith("hearts:")).count(), port.told.toString());
    }

    /** Review lead: a food helper that cannot start (no food, no source) must not keep the pickaxe check resting. */
    @Test
    void noFoodSourceDoesNotBlockTheNewPickaxe() {
        Tuning.set("judge.stack", 1);
        double[] sc = {70, 70};
        Brain br = new Brain("brain", "t", new Desire("needs.food", Desire.Kind.UPKEEP,
                RunJob.of("eat.job", TaskKind.FOOD, List.of(new Step.Obtain("do eat", 1)), "brain"), b -> 50)
                .infeasible(b -> "no food source known"));
        br.judgeFacts = b -> new JudgeFacts(clock.now(), 8, 0f, 20, 0, 600, false, false, false, 0.05, true, 30, 0.5);
        br.stepEnd = b -> true;
        br.toolHelper = (b, why) -> order("goal.stone_pickaxe", sc, 1);
        br.add(order("goal.a", sc, 0));
        for (int i = 0; i < 400; i++) {                      // 100 s: GET_FOOD fails every time it is asked
            clock.advance(250);
            for (int id = 1; id <= port.started.size(); id++) port.step(id);
            br.tick(bb);
        }
        assertTrue(port.started.stream().anyMatch(t -> t.chain().contains("stone_pickaxe")), port.started.toString());
    }
}
