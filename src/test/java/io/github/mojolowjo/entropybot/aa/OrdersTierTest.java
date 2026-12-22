package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Thing;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * orders-tier (0.39.z9, owner 2026-10-22 "AA only takes requests for tasks"): an order that cannot progress is parked
 * with its reason, said once, never retried. m0j 2026-12-16: the orders-only switch went with the old brain (the task
 * stack runs only orders and their helpers).
 */
class OrdersTierTest {
    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    @AfterEach
    void clear() {
        TestData.clear();
        Tuning.reset();
    }

    @Test
    void anOrderThatFailsIsParkedOnceWithItsReasonAndNeverRetried() {
        ScenariosTest.toolWorld();
        var r = Thing.resolve("stone tools", ToolsChainsTest.CATALOG);
        bb.fact(NeedChain.WORLD_FACT, (Supplier<NeedChain.World>) () -> ScenariosTest.w(Map.of("minecraft:cobblestone", 12, "minecraft:stick", 8), true, false, Map.of()));
        bb.in.bag = Map.of("minecraft:cobblestone", 12, "minecraft:stick", 8);
        Goals.Goal g = Goals.add(bb, r, 0, 0, clock.now());
        Brain br = new Brain("brain", "t", AaDesires.ownerGoal(g));
        br.tick(bb);
        assertEquals(1, port.started.size(), "the order runs: " + br.whyLines(5));
        port.fail(1, "craft stone_axe: no crafting table in reach");
        br.tick(bb);
        assertEquals("craft stone_axe: no crafting table in reach", g.parked);
        for (int i = 0; i < 100; i++) {            // 500 s: no hold loop, no retry every 5 s
            clock.advance(5000);
            br.tick(bb);
        }
        assertEquals(1, port.started.size(), "never started again: " + port.started);
        assertEquals(1, port.told.size(), "said once in the whisper: " + port.told);
        assertTrue(port.told.get(0).contains("stopped: craft stone_axe: no crafting table in reach"), port.told.get(0));
        assertEquals(1, port.log.stream().filter(l -> l.startsWith("order ")).count(), "said once in the log: " + port.log);
        assertTrue(Goals.line(bb, g, "score 0").contains("parked: craft stone_axe"), "aa goals shows it");
        // aa want again: a fresh goal (the old holds forgotten) runs
        Goals.Goal again = Goals.add(bb, r, 0, 0, clock.now());
        assertNull(again.parked);
        br.failures.forget(again.id());
        br.add(AaDesires.ownerGoal(again));
        br.tick(bb);
        assertEquals(2, port.started.size(), "aa want again runs it: " + br.whyLines(5));
        // aa cancel clears it
        Goals.of(bb).remove(again);
        assertTrue(br.remove(again.id(), "aa cancel"));
        assertTrue(Goals.of(bb).isEmpty());
    }

    @Test
    void aBusySlotIsNoReasonToPark() {
        ScenariosTest.toolWorld();
        var r = Thing.resolve("stone tools", ToolsChainsTest.CATALOG);
        bb.fact(NeedChain.WORLD_FACT, (Supplier<NeedChain.World>) () -> ScenariosTest.w(Map.of("minecraft:cobblestone", 12, "minecraft:stick", 8), true, false, Map.of()));
        bb.in.bag = Map.of("minecraft:cobblestone", 12, "minecraft:stick", 8);
        Goals.Goal g = Goals.add(bb, r, 0, 0, clock.now());
        Brain br = new Brain("brain", "t", AaDesires.ownerGoal(g));
        port.refuse = "busy: the owner's job";
        br.tick(bb);
        assertNull(g.parked);
        assertTrue(port.told.isEmpty());
    }
}
