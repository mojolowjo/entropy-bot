package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 13 (design part W): an answer works when the things its steps name exist (W2), the bag covers them (W3) and no
 * walk they take became unreachable (W4); nothing else that moved matters.
 */
class AnswerWorksTest {
    static final PlanNodes.Fact IRON = new PlanNodes.Fact("seen", "minecraft:raw_iron");
    static final NeedChain.PathKey KEY = new NeedChain.PathKey(59, 13, 35, 20, io.github.mojolowjo.entropybot.aa.PathPrice.End.BESIDE);
    static final PlanNodes.Fact WALK = new PlanNodes.Fact("price", KEY);

    static NeedChain.Spot spot(int x, int y, int z) { return new NeedChain.Spot(x, y, z, 20, "minecraft:iron_ore", 4, "minecraft:raw_iron", 0, false, 0, null, 0); }

    static final List<Step> PLAN = List.of(new Step.Walk(59, 13, 35, 3), new Step.Collect("raw_iron", 4, new int[]{59, 13, 35}),
            new Step.Craft("minecraft:stick", 4, false));
    static final List<Map<String, Integer>> USES = java.util.Arrays.asList(null, null, Map.of("minecraft:oak_planks", 2));

    static Map<PlanNodes.Fact, Object> kept() {
        Map<PlanNodes.Fact, Object> m = new HashMap<>();
        m.put(IRON, List.of(spot(59, 13, 35), spot(80, 12, 30)));
        m.put(WALK, PathPrice.Answer.priced(new PathPrice.Walk(12, 0, 0, Map.of())));
        m.put(new PlanNodes.Fact("estimate", List.of(59, 13, 35)), 10.0);
        m.put(new PlanNodes.Fact("feet", null), new int[]{0, 64, 0});
        return m;
    }

    static final Map<String, Integer> BAG = Map.of("minecraft:oak_planks", 2);

    @Test void movedFactsOtherThanTheNamedOnesStillWork() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(IRON, List.of(spot(59, 13, 35)));                               // another spot went: not this plan's
        now.put(WALK, PathPrice.Answer.priced(new PathPrice.Walk(40, 0, 0, Map.of())));   // dearer, still a walk
        now.put(new PlanNodes.Fact("estimate", List.of(59, 13, 35)), 3.0);
        now.put(new PlanNodes.Fact("feet", null), new int[]{30, 20, 30});
        now.put(new PlanNodes.Fact("cave", "minecraft:raw_iron"), "moved");
        assertNull(AnswerWorks.check(PLAN, USES, BAG, kept(), now, 0));
    }

    @Test void w2_theNamedSpotIsGone() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(IRON, List.of(spot(80, 12, 30)));
        String why = AnswerWorks.check(PLAN, USES, BAG, kept(), now, 0);
        assertNotNull(why);
        assertTrue(why.startsWith("step 2 (") && why.contains("nothing there now"), why);
    }

    @Test void w2_theRunningStepsOwnTargetGoingIsItsProgress_doneStepsAreNotJudged() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(IRON, List.of(spot(80, 12, 30)));
        assertNull(AnswerWorks.check(PLAN, USES, BAG, kept(), now, 1, true), "the collect is running: its first block mined");
        assertNull(AnswerWorks.check(PLAN, USES, BAG, kept(), now, 2, true), "past the collect");
    }

    @Test void w3_theBagRunsShort() {
        String why = AnswerWorks.check(PLAN, USES, Map.of(), kept(), kept(), 0);
        assertNotNull(why);
        assertTrue(why.startsWith("the bag runs short"), why);
        assertNull(AnswerWorks.check(PLAN, USES, null, kept(), kept(), 0), "no bag read: not judged");
    }

    @Test void w4_aWalkTheStepsTakeBecameUnreachable_aLosersDoesNotCount() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(WALK, PathPrice.Answer.unreachable("no path"));
        String why = AnswerWorks.check(PLAN, USES, BAG, kept(), now, 0);
        assertNotNull(why);
        assertTrue(why.contains("59 13 35 is unreachable"), why);
        PlanNodes.Fact loser = new PlanNodes.Fact("price", new NeedChain.PathKey(80, 12, 30, 40, io.github.mojolowjo.entropybot.aa.PathPrice.End.BESIDE));
        Map<PlanNodes.Fact, Object> k = kept();
        k.put(loser, PathPrice.Answer.priced(new PathPrice.Walk(30, 0, 0, Map.of())));
        Map<PlanNodes.Fact, Object> n = kept();
        n.put(loser, PathPrice.Answer.unreachable("no path"));
        assertNull(AnswerWorks.check(PLAN, USES, BAG, k, n, 0), "a losing way's walk");
    }

    @Test void anExploreOnlyPlanAlwaysWorks() {
        List<Step> explore = List.of(new Step.Explore(5, "minecraft:iron_ore", false, false));
        assertNull(AnswerWorks.check(explore, null, Map.of(), kept(), Map.of(), 0));
    }

    @Test void theRunningStepIsFoundByValue() {
        assertEquals(1, AnswerWorks.indexOf(PLAN, new Step.Collect("raw_iron", 4, new int[]{59, 13, 35})));
        assertEquals(-1, AnswerWorks.indexOf(PLAN, new Step.Collect("raw_iron", 4, new int[]{1, 2, 3})));
    }

    /** Review (Sonnet 1, finding 4): a seen list is the nearest spots - a spot past its edge now may still be there. */
    @Test void w2_aSpotPastTheNearestWindowIsNotGone() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(IRON, List.of(new NeedChain.Spot(5, 12, 5, 8, "minecraft:iron_ore", 4, "minecraft:raw_iron", 0, false, 0, null, 0)));
        assertNull(AnswerWorks.check(PLAN, USES, BAG, kept(), now, 0), "the list now ends at 8 m, the spot was 20 m: past the window");
        now.put(IRON, List.of(new NeedChain.Spot(5, 12, 5, 30, "minecraft:iron_ore", 4, "minecraft:raw_iron", 0, false, 0, null, 0)));
        assertNotNull(AnswerWorks.check(PLAN, USES, BAG, kept(), now, 0), "the list reaches 30 m and lacks it: gone");
    }

    /** Review (Sonnet 1, finding 5): the running step's own walk going unreachable is its own failure, not W4's. */
    @Test void w4_theRunningWalksOwnPriceIsNotJudged() {
        Map<PlanNodes.Fact, Object> now = kept();
        now.put(WALK, PathPrice.Answer.unreachable("no path"));
        List<Step> plan = List.of(new Step.Walk(59, 13, 35, 3), new Step.Craft("minecraft:stick", 4, false));
        List<Map<String, Integer>> uses = java.util.Arrays.asList(null, Map.of("minecraft:oak_planks", 2));
        assertNull(AnswerWorks.check(plan, uses, BAG, kept(), now, 0, true), "the walk runs");
        assertNotNull(AnswerWorks.check(plan, uses, BAG, kept(), now, 0, false), "not yet running: judged");
    }

    /** Review (Sonnet 1, finding 2): two equal steps, the second running - the runner's index picks it. */
    @Test void twoEqualSteps_theRunnersIndexPicksTheRunningOne() {
        Step c = new Step.Craft("minecraft:stick", 4, false);
        List<Step> plan = List.of(c, new Step.Walk(1, 2, 3, 0), new Step.Craft("minecraft:stick", 4, false));
        assertEquals(2, AnswerWorks.indexOf(plan, c, 2));
        assertEquals(0, AnswerWorks.indexOf(plan, c, 1), "the hint is not that step: the first equal one");
    }
}
