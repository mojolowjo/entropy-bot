package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Curves;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.Personality;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import io.github.mojolowjo.entropybot.aa.moves.Step;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Judgment step 1: the real {@link Brain} behind the {@link Judge} face: with {@code stack} false today's scored
 * picking with its real brakes (the baseline), with {@code stack} true the same brain on the task stack (judge.stack 1,
 * step 2), so the scenarios measure both on the same desires. The desires are the ones that act while
 * an order runs (AaDesires, needs-ruling 0.39.z32): the owner's order (ownerBase 70, fresh for Goals.freshMs), the food
 * need (the bar's curve {@link Curves#food}, at least 1, preempts an order over needs.worryFood; the stock part of
 * AaDesires.foodScore is left out; with no food carried it is parked, as FoodOptions.noSource parks it), the danger desire (99 with a hostile close, trumps everything, preempts over
 * needs.worryDanger), the night shelter (99 at night at the surface, trumps) and the idle wait (aaScorer.waitScore 10).
 */
final class BrainJudge implements Judge {
    /** true: the brain picks by the task stack (judge.stack 1, judgment step 2); false: the scored brain. */
    final boolean stack;
    final Clock.Fake clock = new Clock.Fake(JudgeSim.START);
    final FakePort port = new FakePort();
    final Tracer tracer = new Tracer();
    final Blackboard bb = new Blackboard(clock, port, tracer);
    final Brain brain;
    private JudgeFacts f;
    private final Set<String> met = new HashSet<>();

    BrainJudge(boolean stack) {
        this.stack = stack;
        brain = new Brain("brain", "old",
                new Desire("needs.food", Desire.Kind.UPKEEP, job(EAT), b -> f == null ? -1 : Math.max(1, Curves.food(f.food())))
                        .preemptsOrder("needs.worryFood")
                        .infeasible(b -> f != null && f.foodCarried() == 0 ? "no food in the bag and no source known" : null),
                new Desire("danger", Desire.Kind.UPKEEP, job(SAFE), b -> f != null && f.threat() ? 99 : -1)
                        .trumps().overTrumps().preemptsOrder("needs.worryDanger"),
                new Desire("night.hide", Desire.Kind.UPKEEP, job(HIDE), b -> f != null && f.night() && f.surface() ? 99 : -1).trumps(),
                new Desire("idle.wait", Desire.Kind.UPKEEP, job(IDLE), b -> 10));
        brain.judgeFacts = b -> f;                         // the forecast reads the test world's facts
        brain.stepEnd = b -> f != null && f.atStepEnd();   // step ends come from the test world too
    }

    private static RunJob job(String what) {
        return RunJob.of(what + ".job", TaskKind.WAIT, List.of(new Step.Obtain("do " + what, 1)), "brain");
    }

    @Override public void order(String id) {
        String what = Judge.orderId(id);
        brain.add(new Desire("order." + id, Desire.Kind.OWNER, job(what),
                b -> met.contains(id) ? -1 : Personality.of(b).get("ownerBase")).fresh(clock.now() + Goals.freshMs()));
    }

    @Override public void done(String what) {
        if (what.startsWith(ORDER)) met.add(what.substring(ORDER.length()));
        long id = running(what);
        if (id <= 0) throw new IllegalStateException("no running task for " + what + " (the FakePort chain text changed?)");
        port.done(id, "done");
    }

    @Override public void failed(String what, String why) {
        long id = running(what);
        if (id <= 0) throw new IllegalStateException("no running task for " + what + " (the FakePort chain text changed?)");
        port.fail(id, why);
    }

    /** The port's task id of the running job for this thing (ids count from 1 in start order), or -1. */
    private long running(String what) {
        for (int i = port.started.size() - 1; i >= 0; i--) {
            long id = i + 1;
            if (port.started.get(i).chain().equals("obtain 1 do " + what) && port.states.get(id) != null
                    && port.states.get(id).state() == io.github.mojolowjo.entropybot.aa.core.JobPort.State.RUNNING) return id;
        }
        return -1;
    }

    @Override public String tick(JudgeFacts facts) {
        f = facts;
        clock.t = facts.ms();
        bb.in.food = facts.food();
        io.github.mojolowjo.entropybot.aa.brain.Tuning.set("judge.stack", stack ? 1 : 0);
        if (!port.started.isEmpty()) port.step(port.started.size());    // the world moves on: the stuck watchdog sees progress
        brain.tick(bb);
        Desire d = brain.runningDesire();
        if (d == null) return IDLE;
        return switch (d.id) {
            case "needs.food" -> EAT;
            case "danger" -> SAFE;
            case "night.hide" -> HIDE;
            case "idle.wait" -> IDLE;
            default -> Judge.orderId(d.id.substring("order.".length()));
        };
    }

    @Override public List<String> told() { return List.copyOf(port.told); }
}
