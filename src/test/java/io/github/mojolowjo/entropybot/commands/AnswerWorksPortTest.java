package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.Playbook;
import io.github.mojolowjo.entropybot.aa.brain.BatchWay;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import io.github.mojolowjo.entropybot.aa.Deep;

import static io.github.mojolowjo.entropybot.commands.D6WorkerTest.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 13 (design part W, tests to write first; the twins of D6WorkerTest's and PlannerStickTest's old-rule tests): with
 * planner.takeIfWorks a worker answer whose read facts moved while it thought is taken while it still works - a dearer
 * walk to the tree it cuts is no reason to throw it away; a walk the plan takes that became unreachable is.
 */
class AnswerWorksPortTest {
    @BeforeEach
    void on() {
        PlanNodes.forgetMine();
        PlanNodes.on(true);
        Tuning.set("planner.offers", 0);
    }

    @AfterEach
    void off() {
        PlanNodes.defaultOn();
        PlanNodes.forgetMine();
        TestData.clear();
        Tuning.reset();
        BatchWay.clear();
    }

    @Test
    void twentyAnswersInARow_eachWithAMovedWalk_areAllTaken_noDrop() throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        PlannerWorker worker = new PlannerWorker();
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        untilApplied(port, worker, pb, live, 30);
        int moved = 0;
        for (int i = 0; i < 20; i++) {
            port.forgetAnswers("test: a new ask");                                       // each round a fresh worker answer
            long seen = worker.landed();
            port.legs("b1", pb, Set.of(), live.world());
            awaitLanding(worker, seen);
            live.walks.put("12,64,0", PathPrice.Answer.priced(new PathPrice.Walk(13 + i)));   // dearer while it thought, still a walk
            NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
            assertFalse(NeedChain.thinking(l.chain()), "round " + i + ": taken, it works: " + l.chain().why());
            moved++;
        }
        assertEquals(20, moved);
        assertTrue(log.stream().noneMatch(x -> x.contains("re-planned while thinking")), log.toString());
        assertTrue(log.stream().anyMatch(x -> x.contains("taken: it works;")), log.toString());
    }

    @Test
    void theTreeThePlanCutsWasGoneBeforeItLanded_doesNotWork_dropped() throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        PlannerWorker worker = new PlannerWorker();
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        NeedChain.Legs a = untilApplied(port, worker, pb, live, 30);
        assertInstanceOf(io.github.mojolowjo.entropybot.aa.moves.Step.ChopTree.class, a.chain().steps().get(0), "the plan cuts a tree first: " + a.chain().steps());
        int[] at = ((io.github.mojolowjo.entropybot.aa.moves.Step.ChopTree) a.chain().steps().get(0)).at();
        port.forgetAnswers("test");
        long seen = worker.landed();
        port.legs("b1", pb, Set.of(), live.world());
        awaitLanding(worker, seen);
        live.trees.removeIf(t -> t.x() == at[0] && t.z() == at[2]);                      // the tree the answer names is gone
        NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
        List<String> broken = new ArrayList<>();
        for (String x : log) if (x.contains("re-planned while thinking: does not work:")) broken.add(x);
        assertFalse(broken.isEmpty(), "said as does not work: " + log);
        assertTrue(broken.get(0).contains("nothing there now"), broken.get(0));
        assertTrue(NeedChain.thinking(l.chain()), "dropped, a fresh ask: " + l.chain().why());
        assertTrue(port.counts().contains("BROKEN"), port.counts());
    }

    /**
     * 13 addendum 2 (step 0b coal 2026-12-22 04:10:28): the answer was asked, then a step it names failed, then it landed: not
     * taken, said, and the answer asked after the failure is (it may name the step again: a real second opinion).
     */
    @Test
    void askedBeforeAFailure_namingTheFailedStep_isNotTaken_theNextOneIs() throws InterruptedException {
        List<String> log = failWhileThinking(true);
        assertTrue(log.stream().anyMatch(x -> x.contains("asked before the failure of ")), log.toString());
    }

    /** 13 addendum 2: the failed step is not one the landing answer names: taken as before. */
    @Test
    void askedBeforeAFailure_ofAnotherStep_isTaken() throws InterruptedException {
        List<String> log = failWhileThinking(false);
        assertTrue(log.stream().noneMatch(x -> x.contains("asked before the failure of ")), log.toString());
    }

    private static List<String> failWhileThinking(boolean named) throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        PlannerWorker worker = new PlannerWorker();
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        var first = untilApplied(port, worker, pb, live, 30).chain().steps().get(0);
        port.forgetAnswers("test");
        long seen = worker.landed();
        port.legs("b1", pb, Set.of(), live.world());
        port.failedNow(named ? first : new io.github.mojolowjo.entropybot.aa.moves.Step.Walk(500, 64, 500, 1));
        awaitLanding(worker, seen);
        seen = worker.landed();
        assertEquals(named, NeedChain.thinking(port.legs("b1", pb, Set.of(), live.world()).chain()), log.toString());
        if (named) {
            awaitLanding(worker, seen);
            NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
            assertFalse(NeedChain.thinking(l.chain()), "asked after the failure: taken: " + log);
            assertTrue(Deep.equal(first, l.chain().steps().get(0)), "and it names the step again");
        }
        return log;
    }

    @Test
    void theFirstAnswer_aFetchRound_stillGoesAround_neverTakenAsWorking() throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        PlannerWorker worker = new PlannerWorker();
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        long seen = worker.landed();
        assertTrue(NeedChain.thinking(port.legs("b1", pb, Set.of(), live.world()).chain()), "the first ask thinks");
        awaitLanding(worker, seen);
        NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
        assertTrue(NeedChain.thinking(l.chain()), "the first result read facts its copy lacked: it goes around: " + l.chain().why());
        assertTrue(log.stream().noneMatch(x -> x.contains("taken: it works")), log.toString());
        NeedChain.Legs b = untilApplied(port, worker, pb, live, 30);
        assertTrue(Deep.equal(b, PlanNodes.old(() -> NeedChain.resolvePlaybookLegs(pb, live.world()))), "applied on the facts now");
    }

    @Test
    void gameDataChangedWhileThinking_stillDropped_withTheSettingOn() throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        boolean[] tune = {false};
        PlannerWorker worker = new PlannerWorker(j -> {
            PlannerWorker.Done d = PlannerWorker.resolve(j);
            if (tune[0]) { tune[0] = false; Tuning.set("walk.stuckS", 129); }
            return d;
        });
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        untilApplied(port, worker, pb, live, 30);
        tune[0] = true;
        port.forgetAnswers("test");
        long seen = worker.landed();
        port.legs("b1", pb, Set.of(), live.world());
        awaitLanding(worker, seen);
        NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
        assertTrue(NeedChain.thinking(l.chain()), "dropped: " + l.chain().why());
        assertTrue(log.stream().anyMatch(x -> x.contains("re-planned while thinking: game data")), "said: " + log);
    }

    @Test
    void oneDoor_aMovedFactAsksNoJobUntilTheStepEnds_thenOneAsk_saidAsStepEnd() throws InterruptedException {
        data();
        Live live = new Live();
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        PlannerWorker worker = new PlannerWorker();
        PlannerPort port = new PlannerPort(worker, () -> 0, log::add);
        Playbook pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
        FactKinds.Progress[] at = {FactKinds.Progress.NONE};
        port.progress(() -> at[0]);
        Tuning.set("planner.offers", 1);                                                  // the working answer stands in while the planner looks again
        var steps = untilApplied(port, worker, pb, live, 30).chain().steps();
        at[0] = new FactKinds.Progress(true, 1, 0, steps.get(0), java.util.Map.of(), null, null);   // the run of that answer starts
        port.forgetAnswers("test: asked again in the run");
        untilApplied(port, worker, pb, live, 30);
        port.legs("b1", pb, Set.of(), live.world());                                     // the run's first step: served
        int before = asks(port);
        for (int i = 0; i < 20; i++) {
            live.walks.put("12,64,0", PathPrice.Answer.priced(new PathPrice.Walk(13 + i)));
            NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
            assertFalse(NeedChain.thinking(l.chain()), "round " + i + ": the answer works, served: " + l.chain().why() + " " + log + port.counts());
        }
        assertEquals(before, asks(port), "no job between two step ends: " + port.counts());
        at[0] = new FactKinds.Progress(true, 1, 1, steps.get(1), java.util.Map.of(), null, null);
        live.walks.put("12,64,0", PathPrice.Answer.priced(new PathPrice.Walk(40)));
        NeedChain.Legs l = port.legs("b1", pb, Set.of(), live.world());
        assertFalse(NeedChain.thinking(l.chain()), "the working answer stands in while the planner looks again: " + l.chain().why());
        assertEquals(before + 1, asks(port), port.counts());
        assertTrue(port.counts().contains("step end=1"), port.counts());
    }

    // ---- 13 addendum 1 (games 2026-12-21, coal 2 23:34:40): a landed price ends the stand ----

    private static final String T1 = "12,64,0", T2 = "25,64,0";

    /** A port whose applied answer is a stand for the walks to the two trees, its run standing. */
    private static final class Stand {
        final Live live = new Live();
        final List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        final PlannerWorker worker;
        final PlannerPort port;
        final Playbook pb;
        Stand(PlannerWorker worker) throws InterruptedException {
            this.worker = worker;
            port = new PlannerPort(worker, () -> 0, log::add);
            data();
            Tuning.set("planner.offers", 1);
            live.walks.put(T1, PathPrice.Answer.computing("test"));
            live.walks.put(T2, PathPrice.Answer.computing("test"));
            pb = Playbook.derive(KIT, Playbook.facts(live.world(), null));
            NeedChain.Legs l = untilApplied(port, worker, pb, live, 30);
            assertInstanceOf(io.github.mojolowjo.entropybot.aa.moves.Step.AwaitPaths.class, l.chain().steps().get(0), "the answer is a stand: " + l.chain().why());
            port.progress(() -> new FactKinds.Progress(true, 1, 0, l.chain().steps().get(0), java.util.Map.of(), null, null));
            legs();                                                                       // the run's first step: whatever it asks is asked
            for (int i = 0; i < 200 && port.asking("b1"); i++) { Thread.sleep(5); legs(); }
        }
        NeedChain.Legs legs() { return port.legs("b1", pb, Set.of(), live.world()); }
        boolean stands(NeedChain.Legs l) { return l.chain().steps().get(0) instanceof io.github.mojolowjo.entropybot.aa.moves.Step.AwaitPaths; }
        /** Looks again until the answer is no stand; false after 10 s. */
        boolean ends() throws InterruptedException {
            for (int i = 0; i < 2000; i++) { if (!stands(legs())) return true; Thread.sleep(5); }
            return false;
        }
    }

    @Test
    void aStandWhosePriceLanded_asksAtTheNextLook_andEnds() throws InterruptedException {
        Stand s = new Stand(new PlannerWorker());
        int before = asks(s.port);
        for (int i = 0; i < 5; i++) assertTrue(s.stands(s.legs()));
        assertEquals(before, asks(s.port), "nothing landed: no job");
        s.live.walks.put(T1, PathPrice.Answer.priced(new PathPrice.Walk(6)));
        s.live.walks.put(T2, PathPrice.Answer.priced(new PathPrice.Walk(12)));
        s.legs();
        assertEquals(before + 1, asks(s.port), "one job at the first look after the landing: " + s.port.counts());
        assertTrue(s.port.counts().contains("stand's price=1"), s.port.counts());
        assertTrue(s.ends(), "the stand is over: " + s.log);
    }

    @Test
    void aStandOnTwoWalks_theSecondLandingAsksToo_evenWhileTheFirstAskIsThinking() throws InterruptedException {
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> gate = new java.util.concurrent.atomic.AtomicReference<>();
        Stand s = new Stand(new PlannerWorker(j -> {
            var g = gate.get();
            try { if (g != null) g.await(10, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return PlannerWorker.resolve(j);
        }));
        gate.set(new java.util.concurrent.CountDownLatch(1));
        s.live.walks.put(T1, PathPrice.Answer.priced(new PathPrice.Walk(6)));
        s.legs();                                                                         // the first landing asks; its job is held at the gate
        s.live.walks.put(T2, PathPrice.Answer.priced(new PathPrice.Walk(12)));             // the second lands meanwhile
        s.legs();
        gate.get().countDown();
        assertTrue(s.ends(), "no landing is lost: " + s.log);
    }

    @Test
    void aStandWhoseWalkTurnsOutToHaveNoWay_asksToo() throws InterruptedException {
        Stand s = new Stand(new PlannerWorker());
        int before = asks(s.port);
        s.live.walks.put(T1, PathPrice.Answer.unreachable("no way (test)"));
        s.legs();
        assertEquals(before + 1, asks(s.port), s.port.counts());
    }

    private static int asks(PlannerPort port) {
        String c = port.counts();
        int i = c.indexOf("asks by cause {"), j = c.indexOf('}', i);
        int n = 0;
        for (String e : c.substring(i + 15, j).split(", ")) if (e.contains("=")) n += Integer.parseInt(e.substring(e.indexOf('=') + 1));
        return n;
    }
}
