package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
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
 * Judgment step 1: the real {@link Brain} behind the {@link Judge} face, on the task stack (stack always on since m0j
 * 2026-12-16: "We are rebuilding it. so anything old can just get thrown out"; the scored baseline is gone). The
 * desires are the owner's orders (wanted until met) and the food need (wanted while the test world has facts; with no
 * food carried it is parked, as FoodOptions.noSource parks it), which the stack runs as a helper at step ends.
 */
final class BrainJudge implements Judge {
    final Clock.Fake clock = new Clock.Fake(JudgeSim.START);
    final FakePort port = new FakePort();
    final Tracer tracer = new Tracer();
    final Blackboard bb = new Blackboard(clock, port, tracer);
    final Brain brain;
    private JudgeFacts f;
    private final Set<String> met = new HashSet<>();

    BrainJudge() {
        brain = new Brain("brain", "stack",
                new Desire("needs.food", Desire.Kind.UPKEEP, job(EAT), b -> f == null ? -1 : 1)
                        .infeasible(b -> f != null && f.foodCarried() == 0 ? "no food in the bag and no source known" : null));
        brain.judgeFacts = b -> f;                         // the forecast reads the test world's facts
        brain.stepEnd = b -> f != null && f.atStepEnd();   // step ends come from the test world too
    }

    private static RunJob job(String what) {
        return RunJob.of(what + ".job", TaskKind.WAIT, List.of(new Step.Obtain("do " + what, 1)), "brain");
    }

    @Override public void order(String id) {
        String what = Judge.orderId(id);
        brain.add(new Desire("order." + id, Desire.Kind.OWNER, job(what),
                b -> met.contains(id) ? -1 : 1));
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
        if (!port.started.isEmpty()) port.step(port.started.size());    // the world moves on: the stuck watchdog sees progress
        brain.tick(bb);
        Desire d = brain.runningDesire();
        if (d == null) return IDLE;
        return switch (d.id) {
            case "needs.food" -> EAT;
            default -> Judge.orderId(d.id.substring("order.".length()));
        };
    }

    @Override public List<String> told() { return List.copyOf(port.told); }
}
