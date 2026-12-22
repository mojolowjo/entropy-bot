package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.aa.moves.JobHands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 5: the hands on a fake game: use, place, dig and click, each with its ends. */
class OwnHandTest {
    static final BlockPos TABLE = new BlockPos(5, 64, 0);

    /** A flat world of stone under y 64; what is clicked answers after {@link #answer} ticks. */
    static final class Fake implements HandWorld {
        long tick;
        BlockPos feet = new BlockPos(0, 64, 0);
        final Map<BlockPos, String> blocks = new HashMap<>();
        final Map<String, Integer> bag = new HashMap<>();
        final Set<BlockPos> hidden = new HashSet<>(), unloaded = new HashSet<>();
        final List<String> lines = new ArrayList<>();
        /** Ticks from a click to the menu (or the block); under 0: never. */
        int answer = 1;
        String hand = "nothing", held, mob, noPlace, noBreak, noStand;
        int menu, clicks, walks, digs;
        long due = -1;
        Runnable then;
        boolean undo, noStands, walkFails, noWay, clickedWhileOpen;
        BlockPos stand;                                                          // where the next walk ends (null: beside)
        Touched touched;
        Aim aim; boolean click;
        Walk walk;
        BlockPos breaking;

        String get(BlockPos p) { return blocks.getOrDefault(p, p.getY() < 64 ? "stone" : "air"); }

        /** The driver's half of a tick, then the server's. */
        void drive() {
            tick++;
            if (aim != null) {
                boolean go = click;
                touched = new Touched(go, go && answer >= 0, get(aim.on()));
                if (go) {
                    clicks++;
                    if (menu > 0) clickedWhileOpen = true;
                    if (aim.sneak()) {
                        BlockPos c = aim.face() == null ? aim.on() : aim.on().relative(aim.face());
                        if (answer >= 0) {
                            String was = get(c), it = hand;
                            blocks.put(c, it.replace("minecraft:", ""));
                            bag.merge(it, -1, Integer::sum);
                            if (undo) { due = tick + 2; then = () -> { blocks.put(c, was); bag.merge(it, 1, Integer::sum); }; }
                        }
                    } else if (answer >= 0 && due < 0) {
                        BlockPos on = aim.on();
                        due = tick + answer;
                        then = () -> { if (hand.contains("hoe")) blocks.put(on, "farmland"); else if (hand.contains("bone")) bag.merge(hand, -1, Integer::sum); else menu++; };
                    }
                }
            }
            aim = null;
            if (due >= 0 && tick >= due) { due = -1; then.run(); }
        }

        @Override public long tick() { return tick; }
        @Override public boolean present() { return true; }
        @Override public String held() { return held; }
        @Override public int ticks(int n) { return n; }
        @Override public BlockPos feet() { return feet; }
        @Override public boolean steady() { return true; }
        @Override public boolean loaded(BlockPos p) { return !unloaded.contains(p); }
        @Override public String name(BlockPos p) { return get(p); }
        @Override public Object state(BlockPos p) { return get(p); }
        @Override public boolean air(BlockPos p) { return get(p).equals("air"); }
        @Override public boolean soft(BlockPos p) { return air(p) || get(p).equals("short_grass"); }
        @Override public boolean holds(BlockPos p, String item) { return get(p).equals(item.replace("minecraft:", "")); }
        @Override public boolean supported(BlockPos p) { for (Direction d : Direction.values()) if (!soft(p.relative(d))) return true; return !air(p); }
        @Override public String inWay(BlockPos p, String item) { return p.equals(feet) || p.equals(feet.above()) ? "I" : mob; }
        @Override public PlaceCells.World cells(String item) {
            return new PlaceCells.World() {
                @Override public boolean empty(BlockPos p) { return soft(p); }
                @Override public boolean solidTop(BlockPos p) { return !soft(p); }
                @Override public boolean wet(BlockPos p) { return false; }
                @Override public boolean falls(BlockPos p) { return false; }
                @Override public double breakTicks(BlockPos p) { return 10; }
                @Override public boolean obstructed(BlockPos p) { return false; }
                @Override public int surfaceY(int x, int z) { return 64; }
            };
        }
        @Override public int count(String item) { return bag.getOrDefault(item, 0); }
        @Override public String notABlock(String item) { return item.contains("bucket") ? item + " is not a block item" : null; }
        @Override public String take(String item) { if (count(item) < 1) return "no " + item + " in the bag"; hand = item; return null; }
        @Override public String inHand() { return hand; }
        @Override public int menu() { return menu; }
        @Override public boolean screen() { return menu > 0; }
        @Override public void shutMenu() { menu = 0; }
        @Override public String placeNo(BlockPos p) { return noPlace; }
        @Override public String breakNo(BlockPos p) { return noBreak; }
        @Override public String standNo(BlockPos p) { return noStand; }
        private boolean near(BlockPos p) { return feet.distManhattan(p) <= 3 && !hidden.contains(feet); }
        @Override public Aim see(BlockPos on, boolean topFirst) { return near(on) ? new Aim(on, topFirst ? Direction.UP : null, Vec3.atCenterOf(on), false, topFirst) : null; }
        @Override public Aim seePlace(BlockPos cell) {
            if (!near(cell)) return null;
            if (!air(cell)) return new Aim(cell, null, Vec3.atCenterOf(cell), true, false);
            for (Direction d : List.of(Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.DOWN)) {
                if (!soft(cell.relative(d.getOpposite()))) return new Aim(cell.relative(d.getOpposite()), d, Vec3.atCenterOf(cell), true, false);
            }
            return null;
        }
        @Override public void touch(Aim a, boolean c) { aim = a; click = c; }
        @Override public Touched touched() { Touched t = touched; if (t != null) touched = new Touched(false, false, t.under()); return t; }
        @Override public Walk walk(For what, BlockPos p, Set<BlockPos> refused, boolean dig) {
            if (noStands && !dig) return null;
            walks++;
            long from = tick;
            return new Walk() {
                boolean over;
                @Override public Way way() {
                    if (over) return Way.STOPPED;
                    if (noWay) return Way.NO_WAY;
                    if (walkFails) return Way.FAILED;
                    if (tick < from + 10) return Way.RUNNING;
                    if (what == For.NEAR) unloaded.clear();
                    feet = stand != null && refused.isEmpty() ? stand : p.offset(refused.isEmpty() ? -1 : 1, 0, 0);
                    return Way.ARRIVED;
                }
                @Override public String text() { return "the walk"; }
                @Override public void cancel(String why) { over = true; }
            };
        }
        @Override public String startBreak(BlockPos p) { breaking = p; digs++; return null; }
        @Override public Broke broke() { if (breaking == null) return new Broke(false, "stopped"); blocks.put(breaking, "air"); breaking = null; return new Broke(true, "gone"); }
        @Override public void stopBreak(String why) { breaking = null; }
        @Override public void say(String line) { lines.add(line); }
    }

    static OwnHand hand(Fake f) { return new OwnHand(f, (item, feet, r) -> new PlaceCells.Ask(feet, feet, r, false, true), at -> {}); }

    /** Runs it to its end, 2000 ticks at most. */
    static Car.Status run(Fake f, OwnHand h) {
        for (int i = 0; i < 2000; i++) {
            Car.Status s = h.status();
            if (s.state() != Car.State.RUNNING) return s;
            f.drive();
        }
        return fail("no end in 2000 ticks: " + h.status().why());
    }

    static Fake table() {
        Fake f = new Fake();
        f.blocks.put(TABLE, "crafting_table");
        return f;
    }

    static int[] c(BlockPos p) { return new int[]{p.getX(), p.getY(), p.getZ()}; }

    // ---- use ----

    @Test
    void aTableIsWalkedToAndOpenedAndNeverClickedAgainWhileItOpens() {
        for (int answer : new int[]{1, 5, 10}) {
            Fake f = table();
            f.answer = answer;
            OwnHand h = hand(f);
            h.startUse(c(TABLE), false);
            Car.Status s = run(f, h);
            assertEquals(Car.State.DONE, s.state(), s.why());
            assertEquals(1, f.clicks, "answer after " + answer + " ticks");
            assertEquals(1, f.walks);
            assertFalse(f.clickedWhileOpen);
        }
    }

    @Test
    void aSlowServerGetsMoreClicksButNoneAfterTheMenuOpened() {
        Fake f = table();
        f.answer = 30;                                                           // longer than one settle time (12)
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        Car.Status s = run(f, h);
        assertEquals(Car.State.DONE, s.state(), s.why());
        assertFalse(f.clickedWhileOpen);
    }

    @Test
    void inReachAndInSightItDoesNotWalk() {
        Fake f = table();
        f.feet = TABLE.west(2);
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(0, f.walks);
    }

    @Test
    void aTableThatNeverOpensIsANamedFailureAfterThreeClicks() {
        Fake f = table();
        f.answer = -1;
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        Car.Status s = run(f, h);
        assertEquals(HandPart.Kind.NOTHING, h.kind());
        assertEquals(3, f.clicks);
        assertTrue(s.why().startsWith("clicked 3 times, nothing opened"), s.why());
        assertTrue(s.why().contains("crafting_table at 5 64 0") && s.why().contains("from 4 64 0"), s.why());
    }

    @Test
    void theBlockGoneWhileWalkingEndsIt() {
        Fake f = table();
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        h.status();
        f.drive();
        f.blocks.remove(TABLE);
        Car.Status s = run(f, h);
        assertEquals(HandPart.Kind.GONE, h.kind(), s.why());
        assertTrue(s.why().contains("the crafting_table at 5 64 0 is gone"), s.why());
    }

    @Test
    void aSideHiddenFromTheFirstStandIsSeenFromASecond() {
        Fake f = table();
        f.hidden.add(TABLE.west());
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(2, f.walks);
        f = table();
        f.hidden.add(TABLE.west());
        f.hidden.add(TABLE.east());
        h = hand(f);
        h.startUse(c(TABLE), false);
        Car.Status s = run(f, h);
        assertEquals(HandPart.Kind.NO_SIGHT, h.kind());
        assertTrue(s.why().contains("4 64 0") && s.why().contains("6 64 0"), "both places named: " + s.why());
    }

    @Test
    void noPlaceToStandAndNoWayAreTwoEnds() {
        Fake f = table();
        f.noStands = true;
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        assertTrue(run(f, h).why().startsWith("no stand within reach"));
        h.startUse(c(TABLE), true);                                              // the bot's own: dug to
        assertEquals(Car.State.DONE, run(f, h).state());
        f = table();
        f.noWay = true;
        h = hand(f);
        h.startUse(c(TABLE), false);
        run(f, h);
        assertEquals(HandPart.Kind.NO_WAY, h.kind());
        assertEquals(1, f.walks, "the search saw every way: asked once");
    }

    @Test
    void aWalkThatFailsIsTriedOnceMore() {
        Fake f = table();
        f.walkFails = true;
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        run(f, h);
        assertEquals(HandPart.Kind.NOT_KNOWN, h.kind());
        assertEquals(2, f.walks);
    }

    @Test
    void theGuardsNoToTheStandStopsTheClick() {
        Fake f = table();
        f.feet = TABLE.west();
        f.noStand = "keep out";
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        run(f, h);
        assertEquals(HandPart.Kind.NOT_ALLOWED, h.kind());
        assertEquals(0, f.clicks);
    }

    @Test
    void aDangerMovePausesItAndItGoesOn() {
        Fake f = table();
        OwnHand h = hand(f);
        h.startUse(c(TABLE), false);
        h.status();
        f.held = "a danger move has the bot";
        for (int i = 0; i < 100; i++) { f.drive(); assertEquals(Car.State.RUNNING, h.status().state()); }
        assertTrue(h.reflexActive());
        assertEquals(0, f.clicks);
        f.held = null;
        assertEquals(Car.State.DONE, run(f, h).state());
        h.startUse(c(TABLE), false);
        f.held = "a danger move has the bot";
        Car.Status s = Car.Status.running("");
        for (int i = 0; i <= JobHands.waitTicks() + 2 && s.state() == Car.State.RUNNING; i++) { f.drive(); s = h.status(); }
        assertTrue(s.lostControl(), s.why());
    }

    /** Review: a danger move right after the click: what the click did still counts, nothing is clicked again. */
    @Test
    void aClickThatWorkedJustBeforeAPauseCounts() {
        Fake f = new Fake();
        BlockPos dirt = new BlockPos(1, 63, 0);
        f.bag.put("minecraft:iron_hoe", 1);
        OwnHand h = hand(f);
        h.start(List.of(), List.of(new JobHands.Click(c(dirt), "minecraft:iron_hoe")), 100);
        while (f.clicks == 0) { h.status(); f.drive(); }
        f.held = "a danger move has the bot";
        for (int i = 0; i < 20; i++) { h.status(); f.drive(); }
        f.held = null;
        assertEquals(Car.State.DONE, run(f, h).state(), h.status().why());
        assertEquals(1, f.clicks);
    }

    /** Review: a job's look in the same tick must not take the click away. */
    @Test
    void aJobsLookDoesNotTakeTheHead() {
        Fake f = table();
        List<double[]> looks = new ArrayList<>();
        OwnHand h = new OwnHand(f, (item, feet, r) -> new PlaceCells.Ask(feet, feet, r, false, true), looks::add);
        h.startUse(c(TABLE), false);
        h.look(1, 2, 3);
        assertEquals(0, looks.size());
        run(f, h);
        h.look(1, 2, 3);
        assertEquals(1, looks.size());
    }

    // ---- a click with an item ----

    @Test
    void aHoeAndBoneMealAreDoneWhenTheBlockOrTheCountChanged() {
        Fake f = new Fake();
        BlockPos dirt = new BlockPos(1, 63, 0);
        f.bag.put("minecraft:iron_hoe", 1);
        f.bag.put("minecraft:bone_meal", 3);
        OwnHand h = hand(f);
        h.start(List.of(), List.of(new JobHands.Click(c(dirt), "minecraft:iron_hoe")), 100);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals("farmland", f.get(dirt));
        h.start(List.of(), List.of(new JobHands.Click(c(dirt), "minecraft:bone_meal")), 100);
        assertTrue(run(f, h).why().contains("3 -> 2 in the bag"));
        h.start(List.of(), List.of(new JobHands.Click(c(dirt), "minecraft:wheat_seeds")), 100);
        run(f, h);
        assertEquals(HandPart.Kind.NO_ITEM, h.kind());
    }

    // ---- place ----

    @Test
    void aBlockIsPlacedAndCountsWhenItStays() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 1);
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 200, false);
        Car.Status s = run(f, h);
        assertEquals(Car.State.DONE, s.state(), s.why());
        assertEquals("chest", f.get(new BlockPos(2, 64, 0)));
        assertEquals(1, f.clicks);
    }

    @Test
    void aBlockTheServerTakesBackIsTriedOnceMoreThenNamed() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 1);
        f.undo = true;
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 200, false);
        Car.Status s = run(f, h);
        assertEquals(HandPart.Kind.UNDONE, h.kind(), s.why());
        assertEquals(2, f.clicks);
    }

    @Test
    void itStepsAsideWhenItStandsInTheCell() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 1);
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{0, 64, 0}), List.of("minecraft:chest"), 400, false);
        Car.Status s = run(f, h);
        assertEquals(Car.State.DONE, s.state(), s.why());
        assertEquals(1, f.walks);
        assertNotEquals(new BlockPos(0, 64, 0), f.feet);
    }

    @Test
    void aMobInTheCellIsGivenTwoSeconds() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 1);
        f.mob = "a cow";
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 400, false);
        assertTrue(run(f, h).why().startsWith("a cow stands in 2 64 0"));
        assertTrue(f.tick >= 40 && f.tick < 60, "" + f.tick);
    }

    @Test
    void whatIsKnownAtTheStartIsSaidAtTheStart() {
        Fake f = new Fake();
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 200, false);
        assertEquals("stage items: need 1 chest, the bag has 0", h.status().why());
        f.bag.put("minecraft:chest", 1);
        h.startBuild(List.of(new int[]{2, 63, 0}), List.of("minecraft:chest"), 200, false);
        assertTrue(h.status().why().contains("holds stone"), h.status().why());
        f.noPlace = "the guard (place): spawn";
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 200, false);
        assertTrue(h.status().why().contains("refused: the guard (place): spawn"), h.status().why());
        assertArrayEquals(new int[]{2, 64, 0}, h.status().cell());
    }

    @Test
    void grassGivesWayAndStoneIsBrokenWhenAsked() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 2);
        f.blocks.put(new BlockPos(2, 64, 0), "short_grass");
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 200, false);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(0, f.digs);
        h.startBuild(List.of(new int[]{1, 63, 0}), List.of("minecraft:chest"), 200, true);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(1, f.digs);
        assertEquals("chest", f.get(new BlockPos(1, 63, 0)));
    }

    @Test
    void severalCellsGoBottomUpAndWaitForANeighbour() {
        Fake f = new Fake();
        f.bag.put("minecraft:cobblestone", 3);
        OwnHand h = hand(f);
        List<String> it = List.of("minecraft:cobblestone", "minecraft:cobblestone", "minecraft:cobblestone");
        h.startBuild(List.of(new int[]{2, 66, 0}, new int[]{2, 65, 0}, new int[]{2, 64, 0}), it, 400, false);
        Car.Status s = run(f, h);
        assertEquals(Car.State.DONE, s.state(), s.why());
        for (int y = 64; y <= 66; y++) assertEquals("cobblestone", f.get(new BlockPos(2, y, 0)));
        f.bag.put("minecraft:cobblestone", 1);
        h.startBuild(List.of(new int[]{-2, 67, 0}), List.of("minecraft:cobblestone"), 400, false);
        assertTrue(run(f, h).why().startsWith("nothing beside -2 67 0"));
    }

    @Test
    void nearMeClearsAWallInAShaftAndSaysTheCell() {
        Fake f = new Fake();
        f.feet = new BlockPos(0, 30, 0);
        for (int y = 30; y < 64; y++) f.blocks.put(new BlockPos(0, y, 0), "air");
        f.bag.put("minecraft:crafting_table", 1);
        OwnHand h = hand(f);
        h.startPlaceNear("crafting_table", 3, 400, List.of(new int[]{-1, 30, 0}));
        Car.Status s = run(f, h);
        assertEquals(Car.State.DONE, s.state(), s.why());
        assertEquals("crafting_table", f.get(new BlockPos(s.cell()[0], s.cell()[1], s.cell()[2])));
        assertFalse(s.cell()[0] == -1 && s.cell()[1] == 30, "kept clear");
        assertEquals(1, f.digs);
        assertEquals(0, f.walks);
    }

    @Test
    void nearMeTriesTheNextCellWhenOneFails() {
        Fake f = new Fake();
        f.bag.put("minecraft:crafting_table", 1);
        f.undo = true;
        OwnHand h = hand(f);
        h.startPlaceNear("minecraft:crafting_table", 1, 100000);
        Car.Status s = run(f, h);
        assertEquals(Car.State.FAILED, s.state());
        assertEquals(8, f.clicks, "four cells round the feet, two tries each");
    }

    @Test
    void outOfTimeSaysWhatItWasDoing() {
        Fake f = new Fake();
        f.bag.put("minecraft:chest", 1);
        f.answer = -1;
        OwnHand h = hand(f);
        h.startBuild(List.of(new int[]{2, 64, 0}), List.of("minecraft:chest"), 10, false);
        assertTrue(run(f, h).why().contains("timeout after") && run(f, h).why().contains("placing chest at 2 64 0"));
    }

    // ---- dig ----

    @Test
    void aBlockIsBrokenFromHereOrAfterAWalk() {
        Fake f = new Fake();
        OwnHand h = hand(f);
        h.start(List.of(new int[]{1, 63, 0}), List.of(), 100);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(0, f.walks);
        h.start(List.of(new int[]{9, 63, 0}), List.of(), 100);
        assertEquals(Car.State.DONE, run(f, h).state());
        assertEquals(1, f.walks);
        f.noBreak = "the guard (break): spawn";
        h.start(List.of(new int[]{1, 62, 0}), List.of(), 100);
        run(f, h);
        assertEquals(HandPart.Kind.NOT_ALLOWED, h.kind());
    }

    /** Through JobHands, as every caller goes: craft and chest use, farm dig and click, shelter build, deposit place. */
    @Test
    void theCallersOfJobHandsRunOnIt() {
        Fake f = table();
        f.bag.put("minecraft:chest", 1);
        f.bag.put("minecraft:cobblestone", 1);
        f.bag.put("minecraft:iron_hoe", 1);
        JobHands j = new JobHands(hand(f), () -> f.tick * 50);
        done(f, () -> j.use(c(TABLE), "the crafting table"));
        f.menu = 0;
        done(f, () -> j.placeNear("minecraft:chest", 3, 200, "deposit"));
        done(f, () -> j.dig(new int[]{2, 63, 2}, 100, "opening my shelter"));
        done(f, () -> j.click(new int[]{3, 63, 1}, "minecraft:iron_hoe", 100, "farm", null));
        done(f, () -> j.build(new int[]{2, 63, 2}, "minecraft:cobblestone", 200, "the shell", null));
    }

    private static void done(Fake f, java.util.function.Supplier<JobHands.Result> ask) {
        JobHands.Result r = null;
        for (int i = 0; i < 1000; i++) {
            r = ask.get();
            if (!r.running()) break;
            f.drive();
        }
        assertTrue(r.done(), r.why());
    }
}
