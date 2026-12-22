package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 6 (design 06 A.2-A.3; coal 2026-12-16: 552 drops, the rest after step 05 mostly facts of ways that lost - walk
 * estimates, prices, caves, rooms): a kept planner answer against a changed fact. Hand numbers: planner.gapS 10 - a way
 * that lost by 40 s cannot win by the margin (ignored), one that lost by 5 s can (stale); a way whose loss is not known
 * keeps the answer and asks again (note); a seen list that was empty and is not: note; the feet: the smallest loss 40 s
 * halved = 20 s of walk.
 */
class PlannerPortGapTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    static PlanNodes.Fact f(String field, String key) { return new PlanNodes.Fact(field, key); }

    static final PlanNodes.Fact FEET = f("feet", null), OAK = f("seen", "oak"), BIRCH = f("seen", "birch"), PRICE = f("price", "1 2 3"),
            SPRUCE = f("seen", "spruce"), EMPTY = f("seen", "acacia");

    static PlanNodes.FactNodes nodes(double minGap) {
        Map<PlanNodes.Fact, PlanNodes.Gap> l = new LinkedHashMap<>();
        l.put(BIRCH, new PlanNodes.Gap(40, false));
        l.put(PRICE, new PlanNodes.Gap(Double.POSITIVE_INFINITY, true));
        l.put(SPRUCE, new PlanNodes.Gap(5, false));
        l.put(EMPTY, new PlanNodes.Gap(40, false));
        return new PlanNodes.FactNodes(List.of(), List.of(), l, minGap);
    }

    static NeedChain.Spot spot(int x) { return spot(x, 1); }

    static NeedChain.Spot spot(int x, int count) { return new NeedChain.Spot(x, 64, 0, 3, "minecraft:oak_log", count); }

    @Test
    void loserFacts_sortByTheirGap() {
        var n = nodes(5);
        assertEquals(PlannerPort.Sort.IGNORED, PlannerPort.gapSort(BIRCH, List.of(spot(1)), List.of(spot(1, 3)), n), "lost by 40 s: cannot win by the 10 s margin");
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(SPRUCE, List.of(spot(1)), List.of(spot(2)), n), "lost by 5 s: could win now");
        assertEquals(PlannerPort.Sort.NOTE, PlannerPort.gapSort(PRICE, "COMPUTING", "PRICED", n), "a loss not known: kept, asked again");
        assertEquals(PlannerPort.Sort.NOTE, PlannerPort.gapSort(EMPTY, List.of(), List.of(spot(3)), n), "seen for the first time: a fresh think");
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(OAK, List.of(spot(1)), List.of(spot(2)), n), "the winner's fact: stale");
    }

    @Test
    void review1_aChangeThatCouldCloseTheGap_isANote() {
        var n = nodes(5);
        assertEquals(PlannerPort.Sort.NOTE, PlannerPort.gapSort(BIRCH, List.of(spot(1)), List.of(spot(1), spot(9)), n), "a spot that was not there: asked again");
        assertEquals(PlannerPort.Sort.IGNORED, PlannerPort.gapSort(BIRCH, List.of(spot(1), spot(9)), List.of(spot(1)), n), "a spot gone from a loser: ignored");
        var est = f("estimate", "[1, 2, 3]");
        var l = new LinkedHashMap<>(n.losers());
        l.put(est, new PlanNodes.Gap(40, false));
        var n2 = new PlanNodes.FactNodes(List.of(), List.of(), l, 5);
        assertEquals(PlannerPort.Sort.IGNORED, PlannerPort.gapSort(est, 20.0, 15.0, n2), "5 s cheaper, 30 s of room: ignored");
        assertEquals(PlannerPort.Sort.NOTE, PlannerPort.gapSort(est, 50.0, 15.0, n2), "35 s cheaper: it could win, asked again");
    }

    @Test
    void gapS_isTheSetting() {
        Tuning.set("planner.gapS", 50);
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(BIRCH, List.of(spot(1)), List.of(spot(1, 3)), nodes(5)), "40 s under a 50 s margin");
    }

    @Test
    void feet_toleratedUnderHalfTheSmallestLossesWalk_neverUnderTheSlack() {
        double perBlock = io.github.mojolowjo.entropybot.aa.brain.Unit.seconds(1);
        assertEquals(6, PlannerPort.feetBound(Double.NaN), 1e-9, "no loss known: planner.feetSlack");
        assertEquals(6, PlannerPort.feetBound(1), 1e-9, "a 1 s loss: the slack floor");
        assertEquals(40 / (2 * perBlock), PlannerPort.feetBound(40), 1e-9);
        int far = (int) Math.floor(40 / (2 * perBlock));
        assertEquals(PlannerPort.Sort.IGNORED, PlannerPort.gapSort(FEET, new int[]{0, 64, 0}, new int[]{far, 64, 0}, nodes(40)));
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(FEET, new int[]{0, 64, 0}, new int[]{far + 2, 64, 0}, nodes(40)));
    }

    @Test
    void winnerEstimate_toleratedUnderTheFeetBoundsWalk() {
        var est = f("estimate", "[1, 75, -1]");
        double perBlock = io.github.mojolowjo.entropybot.aa.brain.Unit.seconds(1);
        assertEquals(6 * perBlock, PlannerPort.estimateBound(Double.NaN), 1e-9);
        assertEquals(PlannerPort.Sort.IGNORED, PlannerPort.gapSort(est, 0.62, 0.55, nodes(Double.NaN)), "the game's 0.07 s drift");
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(est, 0.6, 0.6 + 6 * perBlock + 0.1, nodes(Double.NaN)), "past the bound");
        assertEquals(PlannerPort.Sort.STALE, PlannerPort.gapSort(est, Double.NaN, 0.5, nodes(Double.NaN)), "from not known");
    }

    /** A worker result that read {@code facts} with the tree {@code n} (no bag read), its snapshot holding each fact. */
    static PlannerWorker.Done done(Map<PlanNodes.Fact, Object> facts, PlanNodes.FactNodes n, NeedChain.World w) {
        NeedChain.Read read = new NeedChain.Read(new LinkedHashMap<>(facts), Map.of(), Map.of(), null, List.of(), PlanNodes.Stats.NONE, n);
        PlannerSnapshot snap = PlannerSnapshot.take(w, facts.keySet(), facts, 1, 0);
        return new PlannerWorker.Done(new PlannerWorker.Job("trip", 1, null, Set.of(), snap), null, read, 0, null);
    }

    @Test
    void verdict_splitsStaleNotesIgnored_andTheSwitchOffDropsAll() {
        NeedChain.World w = OwnAskKeyOrderTest.world(Map.of());
        Map<PlanNodes.Fact, Object> kept = new LinkedHashMap<>();
        kept.put(BIRCH, List.of(spot(1)));
        kept.put(PRICE, "COMPUTING");
        Map<PlanNodes.Fact, Object> now = new HashMap<>();
        now.put(BIRCH, List.of(spot(1, 4)));
        now.put(PRICE, "PRICED");
        PlannerWorker.Done d = done(kept, nodes(5), w);
        PlannerPort.Verdict v = PlannerPort.verdict(d, w, new HashMap<>(now), null, null);
        assertTrue(v.kept(), v.toString());
        assertEquals(1, v.ignored().size(), v.toString());
        assertEquals(1, v.notes().size(), v.toString());
        assertTrue(v.ignored().get(0).contains("lost by 40 s"), v.ignored().get(0));
        Tuning.set("planner.gapCheck", 0);
        PlannerPort.Verdict off = PlannerPort.verdict(d, w, new HashMap<>(now), null, null);
        assertEquals(2, off.stale().size(), "off: every changed fact drops it, as after step 05");
        assertTrue(off.notes().isEmpty() && off.ignored().isEmpty());
    }
}
