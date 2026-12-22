package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 6b (design 06b B2, B4): the kinds sort a kept answer's changed WINNER facts (no loser gap known) - a small move of a
 * walk price is ignored, a price that landed is a note, one searched again is ignored, a walk that became unreachable
 * drops it; each setting off restores item 06 (stale).
 */
class FactKindsVerdictTest {
    @BeforeEach void clear() { PlannerPort.IGNORED.clear(); }

    @AfterEach void reset() { Tuning.reset(); PlannerPort.IGNORED.clear(); }

    static final PlanNodes.Fact PRICE = new PlanNodes.Fact("price", new NeedChain.PathKey(1, 64, 1, 3, io.github.mojolowjo.entropybot.aa.PathPrice.End.BESIDE));

    static PathPrice.Walk walk(double s) { return new PathPrice.Walk(s, 0, 0, Map.of()); }

    /** The winner read PRICE as {@code kept}; the smallest gap 20 s. The verdict when it reads {@code now}. */
    static PlannerPort.Verdict verdict(PathPrice.Answer kept, PathPrice.Answer now) {
        NeedChain.World w = OwnAskKeyOrderTest.world(Map.of());
        Map<PlanNodes.Fact, Object> facts = new LinkedHashMap<>();
        facts.put(PRICE, kept);
        var d = PlannerPortGapTest.done(facts, new PlanNodes.FactNodes(List.of(), List.of(), Map.of(), 20), w);
        Map<PlanNodes.Fact, Object> live = new HashMap<>();
        live.put(PRICE, now);
        return PlannerPort.verdict(d, w, live, null, null);
    }

    @Test void aSmallMoveOfTheWinnersWalkIsIgnored() {
        var v = verdict(PathPrice.Answer.priced(walk(30)), PathPrice.Answer.priced(walk(34)));
        assertTrue(v.kept() && v.ignored().size() == 1 && v.ignored().get(0).contains("[SMALL]"), v.toString());
        assertTrue(v.ignored().get(0).contains("small: moved 4.0 s"), v.toString());
        Tuning.set("planner.smallChanges", 0);
        assertFalse(verdict(PathPrice.Answer.priced(walk(30)), PathPrice.Answer.priced(walk(34))).kept(), "off: stale as in item 06");
    }

    @Test void aLandedPriceIsANoteAndOneSearchedAgainIsIgnored() {
        var landed = verdict(PathPrice.Answer.computing("queued"), PathPrice.Answer.priced(walk(30)));
        assertTrue(landed.kept() && landed.notes().size() == 1 && landed.noteKinds().equals(List.of(FactKinds.Kind.AWAITED)), landed.toString());
        var again = verdict(PathPrice.Answer.priced(walk(30)), PathPrice.Answer.computing("queued"));
        assertTrue(again.kept() && again.ignored().size() == 1 && again.ignored().get(0).contains("searched again"), again.toString());
        Tuning.set("planner.awaitedPrices", 0);
        assertFalse(verdict(PathPrice.Answer.computing("queued"), PathPrice.Answer.priced(walk(30))).kept(), "off: stale as in item 06");
    }

    @Test void aWalkThatBecameUnreachableDropsIt() {
        var v = verdict(PathPrice.Answer.priced(walk(30)), PathPrice.Answer.unreachable("no path"));
        assertFalse(v.kept(), v.toString());
        assertEquals(FactKinds.Kind.OTHER, v.staleKind(0));
        assertTrue(v.stale().get(0).startsWith("price ") && v.stale().get(0).contains("[OTHER]: "), v.stale().get(0));
    }

    // ---- B5: the bag, word by word ----

    /** An answer that read the bag {@code read} (no facts), checked on the live bag {@code now} while {@code p} runs. */
    static PlannerPort.Verdict bagVerdict(Map<String, Integer> read, Map<String, Integer> now, FactKinds.Progress p, Map<String, Integer> base) {
        NeedChain.World w = OwnAskKeyOrderTest.world(now);
        NeedChain.Read r = new NeedChain.Read(new LinkedHashMap<>(), new LinkedHashMap<>(read), Map.of(), null, List.of(), PlanNodes.Stats.NONE, PlanNodes.FactNodes.NONE);
        PlannerSnapshot snap = PlannerSnapshot.take(w, List.of(), Map.of(), 1, 0);
        var d = new PlannerWorker.Done(new PlannerWorker.Job("trip", 1, null, java.util.Set.of(), snap), null, r, 0, null);
        return PlannerPort.verdict(d, w, new HashMap<>(), null, base, p);
    }

    static FactKinds.Progress crafting(String item) {
        return new FactKinds.Progress(true, 7, 1, new io.github.mojolowjo.entropybot.aa.moves.Step.Craft(item, 4, false), Map.of("minecraft:oak_log", 1), null, new int[]{0, 64, 0});
    }

    @Test void theRunningStepsOwnItemsAreProgressAGainIsANoteALossDrops() {
        var p = crafting("minecraft:oak_planks");
        var own = bagVerdict(Map.of("minecraft:oak_planks", 0, "minecraft:oak_log", 2), Map.of("minecraft:oak_planks", 4, "minecraft:oak_log", 1), p, null);
        assertTrue(own.kept() && own.notes().isEmpty() && own.ignored().size() == 2, own.toString());
        var gain = bagVerdict(Map.of("minecraft:coal", 0), Map.of("minecraft:coal", 5), p, null);
        assertTrue(gain.kept() && gain.notes().size() == 1 && gain.noteKinds().equals(List.of(FactKinds.Kind.NEWS)), gain.toString());
        var loss = bagVerdict(Map.of("minecraft:stick", 4), Map.of("minecraft:stick", 2), p, null);
        assertFalse(loss.kept(), loss.toString());
        assertTrue(loss.stale().get(0).startsWith("bag minecraft:stick [OTHER]: 4 -> 2"), loss.stale().get(0));
    }

    @Test void noStepRunning_theRunsItemsAreNotProgress() {
        var paused = new FactKinds.Progress(false, 7, 1, crafting("minecraft:oak_planks").running(), Map.of("minecraft:oak_log", 1), null, null);
        assertFalse(bagVerdict(Map.of("minecraft:oak_log", 2), Map.of("minecraft:oak_log", 1), paused, null).kept(), "a log lost while nothing runs: dropped");
    }

    @Test void afterTheRebase_onlyChangesSinceTheStepEndCount() {
        var p = crafting("minecraft:stick");
        Map<String, Integer> base = Map.of("minecraft:oak_planks", 4);
        var v = bagVerdict(Map.of("minecraft:oak_planks", 0), Map.of("minecraft:oak_planks", 4), p, base);
        assertTrue(v.kept() && v.ignored().isEmpty() && v.notes().isEmpty(), "the planks the last step made, as at the base: " + v);
        var gone = bagVerdict(Map.of("minecraft:oak_planks", 0), Map.of("minecraft:oak_planks", 2), p, base);
        assertFalse(gone.kept(), "2 planks gone behind the plan's back since the step began: " + gone);
    }

    @Test void ownProgressOff_theBagDropsAsBefore() {
        Tuning.set("planner.ownProgress", 0);
        var p = crafting("minecraft:oak_planks");
        assertFalse(bagVerdict(Map.of("minecraft:oak_planks", 0), Map.of("minecraft:oak_planks", 4), p, null).kept());
        assertFalse(bagVerdict(Map.of("minecraft:coal", 0), Map.of("minecraft:coal", 5), p, null).kept(), "off: a gain drops it too, as in item 06");
    }

    // ---- B6: pacing ----

    @Test void twentyNotesInFiveSecondsMidStep_askOnceAtTheStepEndOrAt15s() {
        var mid = new FactKinds.Progress(true, 3, 2, null, Map.of(), null, null);
        long last = 100;                                              // the last background ask, in this run's step 2
        int asks = 0;
        for (int t = 1; t <= 20; t++) if (PlannerPort.paceAllows(last + t * 5, last, 3, 2, mid, false)) asks++;    // every 0.25 s for 5 s
        assertEquals(0, asks, "held: the same step, no news, under 15 s");
        assertTrue(PlannerPort.paceAllows(last + 15 * 20, last, 3, 2, mid, false), "15 s after the last ask");
        assertTrue(PlannerPort.paceAllows(last + 10, last, 3, 2, new FactKinds.Progress(true, 3, 3, null, Map.of(), null, null), false), "the next step began");
        assertTrue(PlannerPort.paceAllows(last + 10, last, 3, 2, new FactKinds.Progress(true, 4, 0, null, Map.of(), null, null), false), "a new run");
        assertTrue(PlannerPort.paceAllows(last + 10, last, 3, 2, mid, true), "news asks at once");
        Tuning.set("planner.offerEveryS", 5);
        assertTrue(PlannerPort.paceAllows(last + 5 * 20, last, 3, 2, mid, false));
    }
}
