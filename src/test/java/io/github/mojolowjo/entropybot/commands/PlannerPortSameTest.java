package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.NeedChain.Spot;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.GenWhere;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 5 (games 2026-12-16: "re-planned while thinking" drops iron 219, coal 552; coal's by field feet 377, cave 102,
 * where 87, seen 32; rerun 05-coal-d 2026-12-17: feet 474, where 63, seen 58, cave 30, rooms 12 - "rooms: Spot[x=-3,
 * y=72, z=-2, dist=2.83] -> [... dist=3.61]", "feet: [-1, 76, 0] -> [-1, 76, -1]"): a kept planner answer's facts compared
 * with the bot's position left out. Hand numbers: feet 5 blocks apart (3-4-0 triangle) agree, 7 apart do not
 * (planner.feetSlack 6).
 */
class PlannerPortSameTest {
    @AfterEach
    void reset() {
        Tuning.reset();
        PlannerPort.IGNORED.clear();
    }

    static PlanNodes.Fact f(String field) { return new PlanNodes.Fact(field, "minecraft:coal"); }

    static Spot spot(int x, double dist, String block, int count) { return new Spot(x, 40, 20, dist, block, count); }

    static NeedChain.CaveWay cave(double dist, double explored, List<NeedChain.CaveWay> more) {
        return new NeedChain.CaveWay(25, 68, -55, dist, "minecraft:coal_ore", "coal", Double.NaN, explored, null, 57.9, List.of(), List.of(new int[]{25, 68, -55}),
                more, null, false, null, null, null, null, "space 1");
    }

    @Test
    void feet_withinTheSlackAgree_beyondDoNot() {
        PlanNodes.Fact feet = new PlanNodes.Fact("feet", null);
        assertTrue(PlannerPort.same(feet, new int[]{-1, 76, 0}, new int[]{-1, 76, -1}), "rerun D's one step");
        assertTrue(PlannerPort.same(feet, new int[]{0, 76, 0}, new int[]{3, 76, 4}), "5 blocks");
        assertFalse(PlannerPort.same(feet, new int[]{0, 76, 0}, new int[]{7, 76, 0}), "7 blocks");
        assertEquals(2, PlannerPort.IGNORED.get("feet"), "counted");
    }

    @Test
    void seenSpots_differingOnlyInDistanceOrOrder_agree_aRealChangeDoesNot() {
        PlanNodes.Fact seen = f("seen");
        List<Spot> kept = List.of(spot(1, 6.8, "minecraft:coal_ore", 17), spot(9, 12.0, "minecraft:coal_ore", 4));
        assertTrue(PlannerPort.same(seen, kept, List.of(spot(1, 7.5, "minecraft:coal_ore", 17), spot(9, 11.0, "minecraft:coal_ore", 4))), "the distances moved");
        List<Spot> three = List.of(spot(1, 6.8, "minecraft:coal_ore", 17), spot(9, 12.0, "minecraft:coal_ore", 4), spot(5, 14.0, "minecraft:coal_ore", 2));
        assertTrue(PlannerPort.same(seen, three, List.of(spot(1, 7.0, "minecraft:coal_ore", 17), spot(5, 12.5, "minecraft:coal_ore", 2), spot(9, 13.0, "minecraft:coal_ore", 4))), "the order behind the head moved");
        assertFalse(PlannerPort.same(seen, kept, List.of(spot(9, 3.0, "minecraft:coal_ore", 4), spot(1, 7.5, "minecraft:coal_ore", 17))), "another spot is now the nearest (the chain's first pick)");
        assertFalse(PlannerPort.same(seen, List.of(spot(1, 9.0, "minecraft:coal_ore", 17)), List.of(spot(1, 11.0, "minecraft:coal_ore", 17))), "crossed the mine's sight (10): dig from here vs walk first");
        assertFalse(PlannerPort.same(seen, kept, List.of(spot(1, 6.8, "minecraft:coal_ore", 16), spot(9, 12.0, "minecraft:coal_ore", 4))), "a count changed");
        assertFalse(PlannerPort.same(seen, kept, List.of(spot(1, 6.8, "minecraft:coal_ore", 17))), "a spot gone");
        assertFalse(PlannerPort.same(seen, kept, List.of(spot(1, 6.8, "minecraft:coal_ore", 17), spot(9, 12.0, "minecraft:stone", 4))), "another block");
        assertFalse(PlannerPort.same(seen, List.of(spot(1, 6.8, "minecraft:oak_leaves", 0)), List.of(spot(-6, 5.5, "minecraft:oak_leaves", 0))), "another spot picked (rerun D's stick)");
        assertFalse(PlannerPort.same(seen, kept.get(0), spot(1, 6.8, "minecraft:coal_ore", 17).covered(2, "minecraft:stone")), "a cover found");
    }

    /** todo 8: a walk's price read twice from one kept path, 40 s left and then 31 s: the bot walked on, nothing else. */
    @Test
    void priceOfOneKeptPath_countingDown_agrees_anotherPathDoesNot() {
        PlanNodes.Fact price = f("price");
        var far = io.github.mojolowjo.entropybot.aa.PathPrice.Answer.priced(new io.github.mojolowjo.entropybot.aa.PathPrice.Walk(40, 0, 0, java.util.Map.of()));
        var near = io.github.mojolowjo.entropybot.aa.PathPrice.Answer.priced(new io.github.mojolowjo.entropybot.aa.PathPrice.Walk(31, 0, 0, java.util.Map.of()));
        assertTrue(PlannerPort.same(price, far.on(7), near.on(7)));
        assertFalse(PlannerPort.same(price, far.on(7), near.on(8)), "another path: another price");
        assertFalse(PlannerPort.same(price, far, near), "no path known: compared by value");
        assertTrue(PlannerPort.same(price, far.on(7), far.on(8)), "the same seconds, as before");
        assertFalse(PlannerPort.same(price, far.on(7), io.github.mojolowjo.entropybot.aa.PathPrice.Answer.unreachable("no way").on(7)), "a walk lost is a change");
        io.github.mojolowjo.entropybot.aa.brain.Tuning.set("nav.priceCountdown", 0);
        try { assertFalse(PlannerPort.same(price, far.on(7), near.on(7)), "nav.priceCountdown 0: as before"); }
        finally { io.github.mojolowjo.entropybot.aa.brain.Tuning.reset(); }
    }

    @Test
    void station_oneSpot_distanceOnly() {
        assertTrue(PlannerPort.same(new PlanNodes.Fact("station", "furnace"), spot(3, 4.0, "minecraft:furnace", 1), spot(3, 9.0, "minecraft:furnace", 1)));
        assertFalse(PlannerPort.same(new PlanNodes.Fact("station", "furnace"), spot(3, 4.0, "minecraft:furnace", 1), spot(4, 4.0, "minecraft:furnace", 1)));
    }

    @Test
    void rooms_cellsAsABag_distancesLeftOut_theFailedWordsCount() {
        PlanNodes.Fact rooms = new PlanNodes.Fact("rooms", null);
        var a = new NeedChain.Rooms(List.of(new Spot(-3, 72, -2, 2.83, null), new Spot(-17, 70, 25, 1.0, null)), null);
        var b = new NeedChain.Rooms(List.of(new Spot(-17, 70, 25, 2.0, null), new Spot(-3, 72, -2, 3.61, null)), null);
        assertTrue(PlannerPort.same(rooms, a, b));
        assertFalse(PlannerPort.same(rooms, a, new NeedChain.Rooms(a.cells(), "here failed")), "a room failed here");
        assertTrue(PlannerPort.same(rooms, a, new NeedChain.Rooms(List.of(a.cells().get(0)), null)), "todo 6: no failure here - the cells are read by no answer");
        var fa = new NeedChain.Rooms(a.cells(), "here failed");
        assertFalse(PlannerPort.same(rooms, fa, new NeedChain.Rooms(List.of(a.cells().get(0)), "here failed")), "a room gone while placing here failed");
    }

    @Test
    void cave_distanceLeftOut_explorationIsAChange() {
        PlanNodes.Fact cv = f("cave");
        assertTrue(PlannerPort.same(cv, cave(22.0, 0.0, List.of(cave(40, 0.1, List.of()))), cave(18.5, 0.0, List.of(cave(37, 0.1, List.of())))));
        assertFalse(PlannerPort.same(cv, cave(22.0, 0.0, List.of()), cave(22.0, 0.2, List.of())), "explored more");
        assertFalse(PlannerPort.same(cv, null, cave(22.0, 0.0, List.of())), "a cave found (rerun D: null -> CaveWay)");
    }

    @Test
    void where_feetYWithinTheSlack_theBandsCount() {
        PlanNodes.Fact wh = f("where");
        var a = new GenWhere.Fact(GenWhere.Kind.BAND, 0, 319, "minecraft:coal_ore", "minecraft:ore_coal_lower", null, List.of(new GenWhere.Band(0, 192, 20.0, "x")), 72);
        var b = new GenWhere.Fact(GenWhere.Kind.BAND, 0, 319, "minecraft:coal_ore", "minecraft:ore_coal_lower", null, List.of(new GenWhere.Band(0, 192, 20.0, "x")), 76);
        var far = new GenWhere.Fact(GenWhere.Kind.BAND, 0, 319, "minecraft:coal_ore", "minecraft:ore_coal_lower", null, List.of(new GenWhere.Band(0, 192, 20.0, "x")), 40);
        var other = new GenWhere.Fact(GenWhere.Kind.BAND, 0, 191, "minecraft:coal_ore", "minecraft:ore_coal_lower", null, List.of(new GenWhere.Band(0, 192, 20.0, "x")), 72);
        assertTrue(PlannerPort.same(wh, a, b), "4 levels");
        assertFalse(PlannerPort.same(wh, a, far), "32 levels down");
        assertFalse(PlannerPort.same(wh, a, other), "another band");
    }

    @Test
    void offSwitch_comparesByValueAsBefore() {
        Tuning.set("planner.factsNoPosition", 0);
        assertFalse(PlannerPort.same(new PlanNodes.Fact("feet", null), new int[]{-1, 76, 0}, new int[]{-1, 76, -1}));
        assertFalse(PlannerPort.same(f("seen"), List.of(spot(1, 6.8, "minecraft:coal_ore", 17)), List.of(spot(1, 7.5, "minecraft:coal_ore", 17))));
        assertTrue(PlannerPort.IGNORED.isEmpty());
    }

    @Test
    void otherFacts_unchanged() {
        assertFalse(PlannerPort.same(f("uses"), 12, 11));
        assertTrue(PlannerPort.same(f("uses"), 12, 12));
    }
}
