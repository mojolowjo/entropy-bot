package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.brain.Unit;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.mojolowjo.entropybot.commands.FactKinds.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** todo 6b (design 06b, tests to write first): the kind of one changed planner fact, and the words of what differs. */
class FactKindsTest {
    @AfterEach void reset() { Tuning.reset(); }

    private static PlanNodes.Fact fact(String field, Object key) { return new PlanNodes.Fact(field, key); }

    private static NeedChain.Spot spot(int x, int y, int z, int count) {
        return new NeedChain.Spot(x, y, z, 5, "minecraft:coal_ore", count, null, 0, false, 0, null, 0);
    }

    private static FactKinds.Progress chopping(int[] cell, int[] feet) {
        return new FactKinds.Progress(true, 1, 2, new Step.ChopTree(cell, 4, "oak_log"), Map.of("oak_log", 4), cell, feet);
    }

    private static PathPrice.Walk walk(double s) { return new PathPrice.Walk(s, 0, 0, Map.of()); }

    @Test void anEstimateThatMovedNoMoreThanTheFeetIsPosition() {
        var p = new FactKinds.Progress(true, 1, 0, null, Map.of(), null, new int[]{10, 64, 0});
        double moved = 10 * Unit.seconds(1);
        assertEquals(POSITION, FactKinds.kindOf(fact("estimate", List.of(1, 2, 3)), 20.0, 20.0 - moved, new int[]{0, 64, 0}, p, Double.NaN));
        assertEquals(OTHER, FactKinds.kindOf(fact("estimate", List.of(1, 2, 3)), 20.0, 20.0 - 3 * moved, new int[]{0, 64, 0}, p, Double.NaN),
                "moved three times the feet's walk: not the bot's own position");
        assertEquals(OTHER, FactKinds.kindOf(fact("estimate", List.of(1, 2, 3)), 20.0, 19.0, null, p, Double.NaN), "feet then not known: rule off");
        Tuning.set("planner.estimateSlack", 0);
        assertEquals(OTHER, FactKinds.kindOf(fact("estimate", List.of(1, 2, 3)), 20.0, 20.0 - moved, new int[]{0, 64, 0}, p, Double.NaN), "slack 0: off");
    }

    @Test void aNumberUnderHalfTheSmallestGapIsSmall() {
        assertEquals(SMALL, FactKinds.kindOf(fact("estimateFrom", List.of(0, 0, 0, 1, 2, 3)), 10.0, 12.0, null, null, 6.0));
        assertEquals(OTHER, FactKinds.kindOf(fact("estimateFrom", List.of(0, 0, 0, 1, 2, 3)), 10.0, 14.0, null, null, 6.0));
        assertEquals(OTHER, FactKinds.kindOf(fact("estimateFrom", List.of(0, 0, 0, 1, 2, 3)), 10.0, 10.1, null, null, Double.NaN), "no gap known: nothing is small");
        assertEquals(OTHER, FactKinds.kindOf(fact("estimateFrom", List.of(0, 0, 0, 1, 2, 3)), 10.0, 10.1, null, null, 0.5), "a tie: nothing is small");
        assertEquals(OTHER, FactKinds.kindOf(fact("uses", "minecraft:stone_pickaxe"), 1, 0, null, null, 6.0), "a count is not seconds: never small");
        Tuning.set("planner.smallChanges", 0);
        assertEquals(OTHER, FactKinds.kindOf(fact("estimateFrom", List.of(0, 0, 0, 1, 2, 3)), 10.0, 12.0, null, null, 6.0));
    }

    @Test void pricesLandingOrSearchedAgainAreAwaitedAndALostWalkIsOther() {
        var f = fact("price", List.of(1, 2, 3));
        assertEquals(AWAITED, FactKinds.kindOf(f, PathPrice.Answer.computing("queued"), PathPrice.Answer.priced(walk(8)), null, null, 6));
        assertEquals(AWAITED, FactKinds.kindOf(f, PathPrice.Answer.priced(walk(8)), PathPrice.Answer.computing("queued"), null, null, 6));
        assertEquals(OTHER, FactKinds.kindOf(f, PathPrice.Answer.priced(walk(8)), PathPrice.Answer.unreachable("no path"), null, null, 6));
        assertEquals(SMALL, FactKinds.kindOf(f, PathPrice.Answer.priced(walk(8)), PathPrice.Answer.priced(walk(9)), null, null, 6));
        assertEquals(OTHER, FactKinds.kindOf(f, PathPrice.Answer.priced(walk(8)), PathPrice.Answer.priced(walk(20)), null, null, 6));
        Tuning.set("planner.awaitedPrices", 0);
        assertEquals(OTHER, FactKinds.kindOf(f, PathPrice.Answer.computing("queued"), PathPrice.Answer.priced(walk(8)), null, null, 6));
    }

    @Test void theRunningStepsOwnEffectsAreProgress() {
        int[] tree = {5, 64, 5};
        var p = chopping(tree, new int[]{4, 64, 5});
        assertEquals(PROGRESS, FactKinds.kindOf(fact("uses", "minecraft:oak_log"), 0, 4, null, p, Double.NaN), "an item the step makes");
        var logs = fact("seen", "oak_log");
        assertEquals(PROGRESS, FactKinds.kindOf(logs, List.of(spot(5, 65, 5, 4)), List.of(spot(5, 65, 5, 3)), null, p, Double.NaN), "the tree it cuts");
        assertEquals(NEWS, FactKinds.kindOf(logs, List.of(spot(5, 65, 5, 4)), List.of(spot(5, 65, 5, 4), spot(40, 70, 40, 6)), null, p, Double.NaN),
                "a tree far from the step: real news");
        assertEquals(NEWS, FactKinds.kindOf(logs, List.of(spot(5, 65, 5, 4)), List.of(spot(5, 65, 5, 4), spot(40, 70, 40, 6)), null, null, Double.NaN));
        assertEquals(NEWS, FactKinds.kindOf(logs, List.of(spot(5, 65, 5, 4)), List.of(spot(5, 65, 5, 4), spot(6, 64, 5, 2)), null, p, Double.NaN),
                "review 1: a source seen for the first time next to the step is still news");
        var paused = new FactKinds.Progress(false, 1, 2, p.running(), p.uses(), tree, p.feetNow());
        assertEquals(OTHER, FactKinds.kindOf(fact("uses", "minecraft:oak_log"), 0, 4, null, paused, Double.NaN), "no healthy step: off");
        Tuning.set("planner.ownProgress", 0);
        assertEquals(OTHER, FactKinds.kindOf(fact("uses", "minecraft:oak_log"), 0, 4, null, p, Double.NaN));
    }

    @Test void fieldDiffNamesTheFieldsThatDiffer() {
        var a = spot(1, 2, 3, 4);
        var b = new NeedChain.Spot(1, 2, 3, 9, "minecraft:coal_ore", 6, null, 0, false, 0, null, 0);
        assertEquals(List.of("dist 5.0 -> 9.0", "count 4 -> 6"), FactKinds.fieldDiff(a, b));
        assertEquals(List.of("added 7 8 9", "removed 1 2 3"), FactKinds.fieldDiff(List.of(a), List.of(spot(7, 8, 9, 1))));
        assertEquals(List.of("1 2 3 count 4 -> 6"), FactKinds.fieldDiff(List.of(a), List.of(new NeedChain.Spot(1, 2, 3, 5, "minecraft:coal_ore", 6, null, 0, false, 0, null, 0))));
        assertEquals(List.of("1.0 -> 2.0"), FactKinds.fieldDiff(1.0, 2.0));
        List<NeedChain.Spot> many = new java.util.ArrayList<>();
        for (int i = 0; i < 9; i++) many.add(spot(i, 0, 0, 1));
        List<String> d = FactKinds.fieldDiff(List.of(), many);
        assertEquals(FactKinds.FIELDS_MAX + 1, d.size());
        assertEquals("+3 more", d.get(d.size() - 1));
        assertTrue(FactKinds.fieldDiff("x".repeat(100), "y").get(0).length() < 100, "values are cut");
    }
}
