package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.aa.moves.FactChange;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.StandWait;
import io.github.mojolowjo.entropybot.aa.moves.Steps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 13 (design 13 D2, planner.oneDoor; six 06b games: the running order priced again 620 times on a walk price
 * landing): a walk price that lands while a walk runs is no door - the order is not priced again for it; one that lands
 * while the order stands for its walks' prices is (the stand waits for exactly that).
 */
class OneDoorTest {
    @AfterEach
    void clear() {
        TestData.clear();
        FactChange.clear();
        Tuning.reset();
        Steps.DOOR.clear();
    }

    static final int TPS = 20;      // game fact: 20 game ticks a second

    /** Hands whose walk takes 10 s; a stand on the hands' own StandWait. */
    static final class Hands implements Steps.Hands {
        long clock, walkStart;
        final StandWait stand = new StandWait();
        final List<String> started = new ArrayList<>();

        @Override public String start(Step s) {
            started.add(s.text());
            walkStart = clock;
            if (s instanceof Step.AwaitPaths a) return stand.start(a, clock, 3, () -> {}, x -> {});
            return null;
        }

        @Override public Car.Status status(Step s) {
            if (s instanceof Step.AwaitPaths a) return stand.status(a, clock, 3, x -> {});
            if (s instanceof Step.Walk && clock - walkStart >= 10 * TPS) return Car.Status.done("ok: arrived");
            return Car.Status.running(s.text());
        }

        @Override public void cancel(String why) { stand.end(); }
        @Override public int[] feet() { return new int[]{0, 64, 0}; }
    }

    static void tick(Steps run, Hands h, int n) {
        for (int i = 0; i < n && run.running(); i++) {
            h.clock++;
            run.tick(h.clock);
        }
    }

    private static List<FactChange.Fact> fiftyLandingsDuringAWalk(int oneDoor) {
        Tuning.set("planner.oneDoor", oneDoor);
        Hands h = new Hands();
        Steps run = new Steps(h);
        List<FactChange.Fact> asked = new ArrayList<>();
        List<Step> plan = List.of(new Step.Walk(30, 64, 0, 0), new Step.Walk(40, 64, 0, 0));
        run.start("goal.iron", plan, 0, (failed, fact, why) -> {
            asked.add(fact);
            return new Steps.Routine(plan.subList(1, 2), null);
        });
        for (int i = 0; i < 50; i++) {
            tick(run, h, 3);
            run.walkPriceLanded(FactChange.priced("walk to 9 64 " + i + ": priced 4.2 s"));
        }
        tick(run, h, 10 * TPS);                                           // the first walk ends: the next step starts
        return asked;
    }

    @Test
    void fiftyWalkPricesLandDuringAWalk_noRePrice() {
        List<FactChange.Fact> asked = fiftyLandingsDuringAWalk(1);
        assertTrue(asked.isEmpty(), "no landing opened the door: " + asked);
        assertEquals(50, Steps.DOOR.getOrDefault("walk price landed: held", 0), Steps.DOOR.toString());
    }

    @Test
    void oneDoorOff_theLandingsRePriceAtTheNextStep_asBefore() {
        List<FactChange.Fact> asked = fiftyLandingsDuringAWalk(0);
        assertEquals(1, asked.size(), "the landings priced the order once, at the next step's start: " + asked);
    }

    @Test
    void oneWalkPriceLandsDuringAStand_theOrderIsPricedAgain() {
        Hands h = new Hands();
        Steps run = new Steps(h);
        List<FactChange.Fact> asked = new ArrayList<>();
        Step walk = new Step.Walk(30, 64, 0, 0);
        run.start("goal.iron", List.of(new Step.AwaitPaths(30)), 0, (failed, fact, why) -> {
            asked.add(fact);
            return new Steps.Routine(List.of(walk), null);
        });
        tick(run, h, 3 * TPS);
        assertTrue(asked.isEmpty());
        run.walkPriceLanded(FactChange.priced("walk to 30 64 0: priced 6.1 s"));
        tick(run, h, 1);
        assertFalse(asked.isEmpty(), "the stand's walk landed: the order is priced again");
        assertEquals("walk to 30 64 0: priced 6.1 s", asked.get(0).text());
        assertTrue(h.started.contains(walk.text()), h.started.toString());
    }
}
