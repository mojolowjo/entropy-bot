package io.github.mojolowjo.entropybot.nav.steer;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

import static io.github.mojolowjo.entropybot.nav.steer.FakeWaterSim.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

/** Scenario library (m0j 2026-11-29): a spot, the blocks a try's hitbox touched, the book, and the steerer asking it first. */
class ScenarioBookTest {
    /** The fake ghost with a spot, the cells its box touched, and the tries' names counted. */
    static class Scened extends FakeWaterSim {
        final List<String> labels = new ArrayList<>();
        final FakeWaterSim body;
        final LinkedHashSet<List<Integer>> cells = new LinkedHashSet<>();

        Scened(FakeWaterSim body) {
            super(body);
            this.body = body;
        }

        static int kind(FakeWaterSim.World w, int x, int y, int z) {
            return switch (w.at(x, y, z)) {
                case SOLID -> Scene.SOLID;
                case WATER -> Scene.WATER;
                case LAVA -> Scene.DANGER;
                default -> Scene.AIR;
            };
        }

        @Override public void label(String name) { labels.add(name); }

        @Override public Scene.Spot spot(Target t) {
            return Scene.spot((x, y, z) -> kind(body.w, x, y, z), body.x, body.y, body.z, body.vx, body.vy, body.vz, 0f, body.onGround, false, t);
        }

        private void keep() {
            double e = 1e-3;
            for (int x = (int) Math.floor(this.x - HALF - e); x <= (int) Math.floor(this.x + HALF + e); x++)
                for (int y = (int) Math.floor(this.y - e); y <= (int) Math.floor(this.y + HEIGHT + e); y++)
                    for (int z = (int) Math.floor(this.z - HALF - e); z <= (int) Math.floor(this.z + HALF + e); z++) cells.add(List.of(x, y, z));
        }

        @Override public void reset() {
            super.reset();
            if (cells != null) {
                cells.clear();
                keep();
            }
        }

        @Override public void step(Choice c, float yaw) {
            super.step(c, yaw);
            keep();
        }

        @Override public int[] touched() {
            int[] out = new int[3 * cells.size()];
            int i = 0;
            for (List<Integer> p : cells) for (int v : p) out[i++] = v;
            return out;
        }
    }

    static FakeWaterSim.World floor() {
        return new FakeWaterSim.World().fill(-20, 0, -20, 20, 0, 20, SOLID);
    }

    @Test
    void theSameSpotTurnedHasTheSameKeyAndTheSameCells() {
        Scene.Cells wallEast = (x, y, z) -> y <= 0 || (x == 2 && y == 1) ? Scene.SOLID : Scene.AIR;
        Scene.Cells wallNorth = (x, y, z) -> y <= 0 || (z == -2 && y == 1) ? Scene.SOLID : Scene.AIR;
        Scene.Spot east = Scene.spot(wallEast, 0.5, 1, 0.5, 0.1, 0, 0, -90f, true, false, Target.cell(5, 1, 0));
        Scene.Spot north = Scene.spot(wallNorth, 0.5, 1, 0.5, 0, 0, -0.1, 180f, true, false, Target.cell(0, 1, -5));
        assertEquals(east.key, north.key, "walking at the target: the same spot facing east or north");
        int twoAhead = east.pack(2, 1, 0);
        assertEquals(twoAhead, north.pack(0, 1, -2), "two ahead is two ahead either way");
        assertEquals(Scene.SOLID, east.kindAt(twoAhead));
        assertEquals(Scene.SOLID, north.kindAt(twoAhead));
        assertEquals(east.pack(0, 1, 1), north.pack(1, 1, 0), "the right hand side turns too");
        assertNotEquals(east.key, Scene.spot(wallEast, 0.5, 1, 0.5, 0.3, 0, 0, -90f, true, false, Target.cell(5, 1, 0)).key, "faster: another spot");
    }

    @Test
    void aKeptTryMatchesOnlyTheBlocksItTouched() {
        ScenarioBook b = new ScenarioBook(2, 10, 3);
        Scene.Cells gapOverAir = (x, y, z) -> y == 0 && x != 1 ? Scene.SOLID : Scene.AIR;
        Scene.Cells gapOverLava = (x, y, z) -> y == 0 && x != 1 ? Scene.SOLID : y < -2 ? Scene.DANGER : Scene.AIR;
        Scene.Cells ceiling = (x, y, z) -> (y == 0 && x != 1) || y == 3 ? Scene.SOLID : Scene.AIR;
        Target t = Target.cell(2, 1, 0);
        Option jump = Option.of(Choice.OPTIONS.get(2));
        int[] touched = {0, 0, 0, 0, 1, 0, 0, 2, 0, 1, 1, 0, 1, 2, 0, 2, 0, 0, 2, 1, 0, 2, 2, 0};   // the floors, the air on the way
        b.put(Scene.spot(gapOverAir, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, t), jump, touched);
        assertEquals(1, b.find(Scene.spot(gapOverLava, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, t)).size(), "lava far under the gap: never touched, the same jump");
        assertEquals(1, b.find(Scene.spot(ceiling, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, t)).size(), "a ceiling it did not reach: the same jump");
        Scene.Cells headHitter = (x, y, z) -> (y == 0 && x != 1) || (y == 2 && x == 1) ? Scene.SOLID : Scene.AIR;
        assertEquals(0, b.find(Scene.spot(headHitter, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, t)).size(), "a block where the head went: another jump");
        Scene.Cells noLanding = (x, y, z) -> y == 0 && x < 1 ? Scene.SOLID : Scene.AIR;
        assertEquals(0, b.find(Scene.spot(noLanding, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, t)).size(), "no landing block: another jump");
    }

    @Test
    void theBookKeepsBackupsDropsMissesAndReadsItsLines() {
        Scene.Cells flat = (x, y, z) -> y <= 0 ? Scene.SOLID : Scene.AIR;
        Scene.Spot s = Scene.spot(flat, 0.5, 1, 0.5, 0, 0, 0, -90f, true, false, Target.cell(2, 1, 0));
        ScenarioBook b = new ScenarioBook(2, 10, 2);
        Option o = new Option(Choice.OPTIONS.get(2), 4, Choice.STILL);
        b.put(s, o, new int[]{0, 0, 0, 1, 0, 0});
        b.put(s, Option.of(Choice.OPTIONS.get(0)), new int[]{0, 0, 0});
        b.put(s, o, new int[]{1, 0, 0, 0, 0, 0});                              // the same blocks the other way round: kept once
        b.put(null, o, new int[]{0, 0, 0});
        assertEquals(2, b.size(), "two tries for the spot");
        assertEquals(2, b.find(s).size());
        b.hit(b.find(s).get(1));
        assertEquals(o.equals(b.find(s).get(0).option()) ? o : b.find(s).get(0).option(), b.find(s).get(0).option(), "most used first");
        ScenarioBook again = new ScenarioBook(2, 10, 2);
        again.read(b.lines());
        again.read(List.of("broken line", "k\tsprint\t-1\tstill\t0", "k2\tno such\t-1\tstill\t0\t1:1"));
        assertEquals(2, again.find(s).size(), "read back");
        assertTrue(again.status().contains("3 unreadable lines skipped"), again.status());
        ScenarioBook.Entry e = b.find(s).get(0);
        b.miss(e);
        assertEquals(2, b.find(s).size(), "one miss keeps it");
        b.miss(e);
        assertEquals(1, b.find(s).size(), "two misses in a row drop it");
        b.put(s, Option.of(Choice.OPTIONS.get(1)), new int[]{0, 0, 0, 0, 1, 0});
        b.put(s, Option.of(Choice.OPTIONS.get(3)), new int[]{0, 0, 0, 0, 2, 0});
        assertEquals(2, b.find(s).size(), "two a spot at most: the least used makes room");
    }

    @Test
    void theSecondTimeAtTheSameSpotTheBooksTryIsTheOnlyOne() {
        ScenarioBook book = new ScenarioBook(2, 100, 3);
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
    void lavaFarUnderTheWayDoesNotMatterButAWallOnTheWayDoes() {
        ScenarioBook book = new ScenarioBook(2, 100, 3);
        Target t = Target.cell(2, 1, 0);
        FakeWaterSim plain = new FakeWaterSim(floor(), 0.5, 1, 0.5);
        Steerer s = new Steerer(SteererTest.CFG);
        s.book(book);
        s.tick(plain.x, plain.y, plain.z, t, new Scened(plain), Steerer.Budget.NONE);
        assertEquals(1, book.size());
        FakeWaterSim lava = new FakeWaterSim(floor().fill(-20, -6, -20, 20, -4, 20, LAVA), 0.5, 1, 0.5);
        Scened overLava = new Scened(lava);
        Steerer s2 = new Steerer(SteererTest.CFG);
        s2.book(book);
        s2.tick(lava.x, lava.y, lava.z, t, overLava, Steerer.Budget.NONE);
        assertEquals(1, overLava.labels.size(), "lava under the floor, never touched: the kept try");
        FakeWaterSim wall = new FakeWaterSim(floor().fill(1, 1, -1, 1, 1, 1, SOLID), 0.5, 1, 0.5);
        Scened walled = new Scened(wall);
        Steerer s3 = new Steerer(SteererTest.CFG);
        s3.book(book);
        s3.tick(wall.x, wall.y, wall.z, t, walled, Steerer.Budget.NONE);
        assertEquals(8, walled.labels.size(), "a block where the body went: not a match, the full search");
    }

    @Test
    void aBookTryThatNoLongerGetsThereFallsBackToTheSearch() {
        ScenarioBook book = new ScenarioBook(2, 100, 3);
        FakeWaterSim body = new FakeWaterSim(floor(), 0.5, 1, 0.5);
        Target t = Target.cell(2, 1, 0);
        Scened probe = new Scened(body);
        Scene.Spot spot = probe.spot(t);
        book.put(spot, Option.of(Choice.OPTIONS.get(7)), new int[]{0, 0, 0});  // "back": never gets there
        Steerer s = new Steerer(SteererTest.CFG);
        s.book(book);
        s.tick(body.x, body.y, body.z, t, probe, Steerer.Budget.NONE);
        assertEquals(9, probe.labels.size(), "the book's try, then the full search");
        assertEquals(1, book.misses());
        assertEquals(2, book.find(spot).size(), "the try that got there is kept beside it (one miss is not a drop)");
    }
}
