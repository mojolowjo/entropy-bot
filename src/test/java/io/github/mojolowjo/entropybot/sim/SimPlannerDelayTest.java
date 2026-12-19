package io.github.mojolowjo.entropybot.sim;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 5 (design 05: the sim answered at once on a world that stands still, so it could not show the game's "re-planned
 * while thinking" drops - feet 474 in rerun 05-coal-d): with a planner delay of 20 ticks (1000 ms) each answer is checked
 * again after the bot walked (SyncPlanner.delay, SimGame: sim.plannerDelayTicks).
 */
class SimPlannerDelayTest {
    @AfterEach
    void reset() { Tuning.reset(); }

    private static SimGame run(int factsNoPosition) {
        Tuning.set("planner.factsNoPosition", factsNoPosition);
        SimGame g = SimGameTest.treeMap(6);
        g.planner.delay(() -> g.clock.now(), 1000);
        g.order("spruce_log", 4, "b1", false);
        g.order("crafting_table", 1, "b1", false);
        g.play(3600);
        return g;
    }

    /**
     * The sim applies a step whole (the feet jump to the walk's end), so a delayed answer is checked after whole steps: a walk
     * of more than planner.feetSlack is a real move and drops with the setting on too. Shown here: the late check runs and
     * finds what the game would drop, and leaving the position out never drops more.
     */
    @Test
    void aDelayedAnswer_isCheckedAfterTheBotMoved_andThePositionOutNeverDropsMore() {
        SimGame off = run(0), on = run(1);
        System.out.println("off: " + off.planner.lateChecks + " checks, drops by field " + off.planner.lateFields + "\non: " + on.planner.lateChecks + " checks, drops by field " + on.planner.lateFields);
        assertTrue(off.planner.lateChecks >= 1 && !off.planner.lateDrops.isEmpty(), "the late check found the bot moved: " + off.planner.lateDrops);
        assertTrue(on.planner.lateDrops.size() <= off.planner.lateDrops.size(), on.planner.lateDrops + " vs " + off.planner.lateDrops);
    }
}
