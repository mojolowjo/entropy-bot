package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.BatchWay;
import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 13 (armor game 2026-12-21 09:57: "collect 4 birch_planks" failed 5,300 times in 2 min, each "on the same planner
 * answer as its last failure", a fresh answer asked each time): asking for a fresh answer forgets the order's kept trip
 * and own chain too - the next re-plan prices the order again through the planner instead of the batch's cache.
 */
class WantFreshTest {
    @AfterEach
    void clear() {
        TestData.clear();
        Tuning.reset();
        BatchWay.clear();
    }

    @Test
    void aFreshAnswerAsked_theNextChainIsPricedAgain_notTheKeptOne() {
        ScenariosTest.toolWorld();
        OrderLineSim s = new OrderLineSim();
        s.seen.put("oak_log", List.of(ScenariosTest.tree(6, 6), ScenariosTest.tree(8, 6)));
        s.bb.fact(BatchWay.PLANNER_FACT, s.sync);
        Goals.Goal stick = s.order("stick", 4, null, false);
        Goals.chain(s.bb, stick);
        String tk = BatchWay.tripKey(stick);
        int before = BatchWay.priced(tk) + BatchWay.priced("own " + stick.id());
        Goals.chain(s.bb, stick);
        assertEquals(before, BatchWay.priced(tk) + BatchWay.priced("own " + stick.id()), "kept: the cache answers");
        Goals.replanner(s.bb, stick).wantFresh("test: the same answer failed twice");
        Goals.chain(s.bb, stick);
        assertTrue(BatchWay.priced(tk) + BatchWay.priced("own " + stick.id()) > before, "priced again after the fresh ask");
    }
}
