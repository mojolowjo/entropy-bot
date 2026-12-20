package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.aa.moves.FactChange;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.Steps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 6 (design 06 B: the running plan is committed; m0j's dinner picture - a newer answer is an offer, taken between
 * steps). A walk runs; iron is seen beside it: with planner.offers 1 the walk is not cut, the offer is priced at the walk's
 * end and taken there (said "offer taken at a step end"); with 0 the walk is cut where it runs (z77 seen, as before). A
 * failed step still re-plans at once.
 */
class OffersTest {
    @AfterEach
    void reset() {
        Tuning.reset();
        FactChange.clear();
    }

    static final class Hands implements Steps.Hands {
        final List<String> started = new ArrayList<>(), lines = new ArrayList<>();
        int cancels;
        String done, failed;

        @Override public String start(Step s) { started.add(s.text()); return null; }

        @Override public Car.Status status(Step s) {
            return s.text().equals(failed) ? Car.Status.failed("no path") : s.text().equals(done) ? Car.Status.done("ok") : Car.Status.running("running");
        }

        @Override public void cancel(String why) { cancels++; }

        @Override public FactChange.Fact lastFact() { return null; }

        @Override public void log(String line) { lines.add(line); }
    }

    static final Step WALK = new Step.Walk(0, 16, 40, 1), STRIP = new Step.Craft("minecraft:torch", 4), COLLECT = new Step.Craft("minecraft:stick", 4);

    static Steps run(Hands h, int[] asks) {
        Steps run = new Steps(h);
        run.start("goal.raw_iron", List.of(WALK, STRIP), 0, (failed, fact, why) -> { asks[0]++; return new Steps.Routine(List.of(COLLECT), null); });
        run.tick(1);
        return run;
    }

    @Test
    void seenBesideAWalk_offersOn_theWalkRunsOn_theOfferIsTakenAtItsEnd() {
        Hands h = new Hands();
        int[] asks = {0};
        Steps run = run(h, asks);
        run.repriceAtNextStep(FactChange.seen("iron", 3, 40, 0, "seen iron at 3 40 0 (3 away)"));
        run.tick(2);
        assertEquals(0, h.cancels, "the running walk is never cut for an offer");
        assertEquals(0, asks[0], "not priced mid-step");
        h.done = WALK.text();
        run.tick(3);
        assertEquals(1, asks[0], "priced at the walk's end");
        assertEquals(List.of(WALK.text(), COLLECT.text()), h.started, "the offer taken at the boundary");
        assertTrue(h.lines.stream().anyMatch(l -> l.startsWith(Steps.OFFER_TAKEN + "at a step end")), h.lines.toString());
        assertTrue(h.lines.stream().noneMatch(l -> l.startsWith(Steps.OFFER_TAKEN + "where")), "no offer taken mid-step: " + h.lines);
    }

    @Test
    void seenBesideAWalk_offersOff_theWalkIsCutWhereItRuns() {
        Tuning.set("planner.offers", 0);
        Hands h = new Hands();
        int[] asks = {0};
        Steps run = run(h, asks);
        run.repriceAtNextStep(FactChange.seen("iron", 3, 40, 0, "seen iron at 3 40 0 (3 away)"));
        run.tick(2);
        assertEquals(1, h.cancels, "as before step 06: cut where it runs");
        assertEquals(List.of(WALK.text(), COLLECT.text()), h.started);
    }

    @Test
    void aFailedStep_stillReplansAtOnce() {
        Hands h = new Hands();
        int[] asks = {0};
        Steps run = run(h, asks);
        h.failed = WALK.text();
        run.tick(2);
        assertEquals(1, asks[0], "a failed step re-plans on its tick");
    }

    @Test
    void offerWords_carryTheNumbers() {
        assertEquals(" - offer kept back: saves 4 s (margin 10)", Goals.offerWords(30, 26, true, false));
        assertEquals(" - offer kept back: the running pick's price is not known", Goals.offerWords(Double.NaN, 26, true, true));
        assertEquals(" - offer kept back: its price is not known (it waits on paths)", Goals.offerWords(30, 0, false, false));
        Tuning.set("planner.offers", 0);
        assertEquals("", Goals.offerWords(30, 26, true, false), "off: the old words");
    }
}
