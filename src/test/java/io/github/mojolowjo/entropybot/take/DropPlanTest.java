package io.github.mojolowjo.entropybot.take;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.mojolowjo.entropybot.take.DropPlan.Act.*;
import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 4: the drops of a job. */
class DropPlanTest {
    static DropPlan.Drop drop(int id, double dist, boolean still, boolean fits) { return new DropPlan.Drop(id, new int[]{id, 64, 0}, dist, still, fits); }
    final DropPlan p = new DropPlan(0, 300, 20);

    @Test void nothingDroppedIsWaitedForASecondAfterTheBreak() {
        assertEquals(WAIT, p.next(List.of(), 19, 0).act());
        assertEquals(END, p.next(List.of(), 20, 0).act());
        assertNull(p.next(List.of(), 20, 0).why());
    }

    @Test void theNearestThatLiesThenTheOneThatFell() {
        var n = p.next(List.of(drop(1, 6, true, true), drop(2, 3, true, true), drop(3, 1, false, true)), 5, 0);
        assertEquals(2, n.drop().id());
        assertEquals(WAIT, p.next(List.of(drop(3, 1, false, true)), 50, 0).act());
    }

    @Test void oneWithoutAWayIsLeftAndSaid() {
        p.leave(2, "no way");
        assertEquals(1, p.next(List.of(drop(1, 6, true, true), drop(2, 3, true, true)), 5, 0).drop().id());
        assertEquals("1 left: no way", p.next(List.of(drop(2, 3, true, true)), 50, 0).why());
    }

    @Test void aFullBagAndTheTimeLimitEndIt() {
        assertEquals(FULL, p.next(List.of(drop(1, 1, true, false)), 5, 0).act());
        assertEquals(GO, p.next(List.of(drop(1, 1, true, false), drop(2, 2, true, true)), 5, 0).act(), "one of them still fits");
        assertEquals("1 left, time is up", p.next(List.of(drop(1, 6, true, true)), 301, 0).why());
    }
}
