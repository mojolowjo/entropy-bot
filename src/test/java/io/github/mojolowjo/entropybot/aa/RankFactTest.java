package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.brain.Unit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 6b B3 (design 06b part 1): the rank of a need's sources is one fact. Three spots on a line; the bot walks 10 blocks
 * toward the first: every estimate changes, the rank fact does not. Then the bot stands nearest the second: the rank
 * differs (the order of the options really changed).
 */
class RankFactTest {
    @AfterEach void reset() { Tuning.reset(); }

    /** Estimates from feet at x = {@code feetX} on the line y 64 z 0: straight blocks walked. */
    static PathPrice from(int feetX) {
        return new PathPrice() {
            @Override public Answer price(int x, int y, int z, double dist) { return Answer.computing("test"); }
            @Override public double estimate(int x, int y, int z) { return Unit.seconds(Math.abs(x - feetX)); }
        };
    }

    static final List<List<Integer>> CELLS = List.of(List.of(20, 64, 0), List.of(40, 64, 0), List.of(60, 64, 0));

    @Test void walkingTowardTheFirstKeepsTheRank() {
        List<String> at0 = NeedChain.rankView(from(0), CELLS), at10 = NeedChain.rankView(from(10), CELLS);
        assertNotEquals(from(0).estimate(20, 64, 0), from(10).estimate(20, 64, 0), "the estimates moved");
        assertEquals(at0, at10, "the order held: the same fact");
        assertEquals("20 64 0", at0.get(0));
    }

    @Test void theOrderChangingChangesTheFact() {
        List<String> near2 = NeedChain.rankView(from(41), CELLS);
        assertEquals("40 64 0", near2.get(0));
        assertNotEquals(NeedChain.rankView(from(0), CELLS), near2);
    }

    @Test void theSlotTestIsNotInTheFact() {
        Tuning.set("pathCost.askFactor", 2);
        assertEquals(NeedChain.rankView(from(0), CELLS), NeedChain.rankView(from(15), CELLS), "walking toward the first never changes the fact");
    }

    @Test void oneEstimateNotKnownKeepsTheGivenOrder() {
        PathPrice p = new PathPrice() {
            @Override public Answer price(int x, int y, int z, double dist) { return Answer.computing("test"); }
            @Override public double estimate(int x, int y, int z) { return x == 40 ? Double.NaN : 100 - x; }
        };
        assertEquals(List.of("20 64 0", "40 64 0", "60 64 0"), NeedChain.rankView(p, CELLS));
    }
}
