package io.github.mojolowjo.entropybot.nav.steer;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.mojolowjo.entropybot.nav.steer.FakeWaterSim.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Scenario library (m0j 2026-11-29): a spot's fingerprint, the book, and the steerer asking it first. */
class ScenarioBookTest {
    /** The fake ghost with a fingerprint and the tries' names counted. */
    static class Scened extends FakeWaterSim {
        final List<String> labels = new ArrayList<>();
        final FakeWaterSim body;

        Scened(FakeWaterSim body) {
            super(body);
            this.body = body;
        }

        @Override public void label(String name) { labels.add(name); }

        @Override public String scene(Target t) {
            return Scene.key((x, y, z) -> switch (body.w.at(x, y, z)) {
                case SOLID -> Scene.SOLID;
                case WATER -> Scene.WATER;
                case LAVA -> Scene.DANGER;
                default -> Scene.AIR;
            }, body.x, body.y, body.z, body.vx, body.vy, body.vz, 0f, body.onGround, false, t);
        }
    }

    static FakeWaterSim.World floor() {
        return new FakeWaterSim.World().fill(-20, 0, -20, 20, 0, 20, SOLID);
    }

    @Test
    void theSameSpotTurnedHasTheSameFingerprint() {
        Scene.Cells flat = (x, y, z) -> y <= 0 ? Scene.SOLID : Scene.AIR;
        Scene.Cells wallEast = (x, y, z) -> y <= 0 || (x == 2 && y == 1) ? Scene.SOLID : Scene.AIR;
        Scene.Cells wallNorth = (x, y, z) -> y <= 0 || (z == -2 && y == 1) ? Scene.SOLID : Scene.AIR;
        String east = Scene.key(wallEast, 0.5, 1, 0.5, 0.1, 0, 0, -90f, true, false, Target.cell(5, 1, 0));
        String north = Scene.key(wallNorth, 0.5, 1, 0.5, 0, 0, -0.1, 180f, true, false, Target.cell(0, 1, -5));
        assertEquals(east, north, "a wall two ahead, walking at it: the same spot facing east or north");
        assertNotEquals(east, Scene.key(flat, 0.5, 1, 0.5, 0.1, 0, 0, -90f, true, false, Target.cell(5, 1, 0)), "no wall: another spot");
        assertNotEquals(east, Scene.key(wallEast, 0.5, 1, 0.5, 0.3, 0, 0, -90f, true, false, Target.cell(5, 1, 0)), "faster: another spot");
    }

    @Test
    void theBookKeepsHitsDropsMissesAndReadsItsLines() {
        ScenarioBook b = new ScenarioBook(2, 10);
        Option o = new Option(Choice.OPTIONS.get(2), 4, Choice.STILL);
        b.put("k", o);
        b.put(null, o);
        assertEquals(o, b.get("k"));
        b.hit("k");
        ScenarioBook again = new ScenarioBook(2, 10);
        again.read(b.lines());
        again.read(List.of("broken line", "k2\tno such\t-1\tstill\t0"));
        assertEquals(o, again.get("k"), "read back");
        assertTrue(again.status().contains("2 unreadable lines skipped"), again.status());
        b.miss("k");
        assertNotNull(b.get("k"), "one miss keeps it");
        b.miss("k");
        assertNull(b.get("k"), "two misses in a row drop it");
        ScenarioBook full = new ScenarioBook(2, 1);
        full.put("a", o);
        full.put("b", o);
        assertEquals(1, full.size(), "full: no more kept");
    }

    @Test
    void theSecondTimeAtTheSameSpotTheBooksTryIsTheOnlyOne() {
        ScenarioBook book = new ScenarioBook(2, 100);
        FakeWaterSim body = new FakeWaterSim(floor(), 0.5, 1, 0.5);
        Target t = Target.cell(2, 1, 0);
        Scened first = new Scened(body);
        Steerer s1 = new Steerer(SteererTest.CFG);
        s1.book(book);
        Steerer.Decision d1 = s1.tick(body.x, body.y, body.z, t, first, Steerer.Budget.NONE);
        assertEquals(8, first.labels.size(), "a new spot: the full search");
        assertEquals(1, book.size(), "the try that got there is kept");
        Scened second = new Scened(body);
        Steerer s2 = new Steerer(SteererTest.CFG);
        s2.book(book);
        Steerer.Decision d2 = s2.tick(body.x, body.y, body.z, t, second, Steerer.Budget.NONE);
        assertEquals(1, second.labels.size(), "the book's try, checked by the ghost, and nothing else");
        assertEquals(d1.choice(), d2.choice());
        assertEquals(1, book.hits());
        assertTrue(s2.status().contains("(1 from the scenario book)"), s2.status());
    }

    @Test
    void aBookTryThatNoLongerGetsThereFallsBackToTheSearch() {
        ScenarioBook book = new ScenarioBook(2, 100);
        FakeWaterSim body = new FakeWaterSim(floor(), 0.5, 1, 0.5);
        Target t = Target.cell(2, 1, 0);
        Scened probe = new Scened(body);
        book.put(probe.scene(t), Option.of(Choice.OPTIONS.get(7)));            // "back": never gets there
        Steerer s = new Steerer(SteererTest.CFG);
        s.book(book);
        s.tick(body.x, body.y, body.z, t, probe, Steerer.Budget.NONE);
        assertEquals(9, probe.labels.size(), "the book's try, then the full search");
        assertEquals(1, book.misses());
        assertNotEquals("back", book.get(probe.scene(t)).name(), "replaced by the try that got there");
    }
}
