package io.github.mojolowjo.entropybot.nav.world;

import io.github.mojolowjo.entropybot.nav.drive.PlugPlan;
import io.github.mojolowjo.entropybot.nav.moves.MoveCatalog;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Water plugging (m0j 2026-11-29): the holes a flowing cell comes from, and where a route plugs them. */
class PlugsTest {
    /** Water levels by cell, and solid cells. */
    static final class W implements Plugs.Water {
        final Map<BetterBlockPos, Integer> lv = new HashMap<>();
        final Set<BetterBlockPos> solid = new HashSet<>();

        W water(int x, int y, int z, int l) { lv.put(new BetterBlockPos(x, y, z), l); return this; }
        W solid(int x, int y, int z) { solid.add(new BetterBlockPos(x, y, z)); return this; }

        @Override public int level(int x, int y, int z) { return lv.getOrDefault(new BetterBlockPos(x, y, z), Plugs.NONE); }
        @Override public boolean support(int x, int y, int z) { return solid.contains(new BetterBlockPos(x, y, z)); }
    }

    /** A wall hole at x 0 (z -1), water falling to the floor and running east along it, levels 7 down to 1. */
    static W wallHole() {
        W w = new W().water(0, 2, -1, Plugs.SOURCE).solid(-1, 2, -1).solid(1, 2, -1).solid(0, 3, -1);
        w.water(0, 2, 0, 7).water(0, 1, 0, Plugs.FALLING);
        for (int x = 1; x <= 6; x++) w.water(x, 1, 0, 7 - x);
        return w;
    }

    @Test
    void flowingWaterLeadsBackToItsHole() {
        Plugs.Result r = Plugs.find(wallHole(), 5, 1, 0, 2, 64);
        assertTrue(r.ok(), r.why());
        assertEquals(List.of(new BetterBlockPos(0, 2, -1)), r.sources());
        assertTrue(Plugs.find(wallHole(), 0, 1, 0, 2, 64).ok(), "the falling cell under it too");
    }

    @Test
    void aRiverOrAHoleWithNothingToPlaceAgainstIsNotPlugged() {
        W river = new W();
        for (int z = 0; z < 5; z++) river.water(0, 1, z, Plugs.SOURCE).solid(-1, 1, z);
        river.water(1, 1, 2, 7);
        river.water(1, 1, 1, 7).water(1, 1, 3, 7);
        river.water(2, 1, 2, 6);
        Plugs.Result r = Plugs.find(river, 2, 1, 2, 2, 64);
        assertFalse(r.ok());
        assertTrue(r.why().contains("more than 2 sources"), r.why());
        W bare = new W().water(0, 5, 0, Plugs.SOURCE).water(1, 5, 0, 7);
        assertTrue(Plugs.find(bare, 1, 5, 0, 2, 64).why().contains("no block next to it"), Plugs.find(bare, 1, 5, 0, 2, 64).why());
        assertEquals("a source itself", Plugs.find(wallHole(), 0, 2, -1, 2, 64).why());
        assertEquals("not water", Plugs.find(wallHole(), 9, 9, 9, 2, 64).why());
    }

    static Step step(int x0, int x1) {
        return new Step(new BetterBlockPos(x0, 1, 0), new BetterBlockPos(x1, 1, 0), MoveCatalog.values()[0], 1);
    }

    @Test
    void theRoutePlugsFromTheLastDryStartWithinReachBeforeTheWater() {
        List<Step> steps = new ArrayList<>();
        for (int x = -8; x < 8; x++) steps.add(step(x, x + 1));
        Map<BetterBlockPos, List<BetterBlockPos>> dried = new HashMap<>();
        List<BetterBlockPos> hole = List.of(new BetterBlockPos(0, 2, -1));
        dried.put(new BetterBlockPos(0, 1, 0), hole);
        for (int x = 1; x <= 6; x++) dried.put(new BetterBlockPos(x, 1, 0), hole);
        PlugPlan p = PlugPlan.of(steps, dried, 4.5);
        assertTrue(p.ok(), p.why);
        assertEquals(1, p.sources);
        PlugPlan.Task t = p.tasks.get(0);
        assertEquals(7, t.step(), "the move from -1 to 0 starts dry at -1, next to the hole; the move into the water is 8 (from 0)");
        assertEquals(hole, t.sources());
        assertTrue(t.wet().contains(new BetterBlockPos(6, 1, 0)));
        assertTrue(PlugPlan.of(steps, Map.of(), 4.5).tasks.isEmpty(), "no dried cell: nothing to plug");
        assertFalse(PlugPlan.of(steps.subList(0, 9), Map.of(new BetterBlockPos(0, 1, 0), List.of(new BetterBlockPos(0, 30, 0))), 4.5).ok(), "out of reach of every start");
        PlugPlan on = PlugPlan.of(steps, Map.of(new BetterBlockPos(0, 1, 0), List.of(new BetterBlockPos(2, 1, 0))), 4.5);
        assertFalse(on.ok(), "the hole is a cell of the route: plugging it walls the route");
        assertTrue(on.why.contains("on the route"), on.why);
    }
}
