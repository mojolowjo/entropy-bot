package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.hands.Reserves.Kind;
import io.github.mojolowjo.entropybot.hands.Reserves.Reserve;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The eight rules of set 7, and the same answers as the fork's Reserves. */
class ReservesTest {
    private static Reserve<String> need(int units, String... members) {
        return Reserve.of("need", List.of(members), units, Kind.CONSUME, 0, "job");
    }

    @Test
    void rule1ASetAnAmountAndAHolderOrAllOfIt() {
        Reserve<String> six = Reserve.of("planks", List.of("oak", "birch", "oak"), 6, Kind.CONSUME, 2, "torch");
        assertEquals(List.of("oak", "birch"), six.members, "a set: oak once");
        assertEquals(6, six.units);
        assertEquals("torch", six.owner);
        assertEquals("planks 6 (torch)", six.toString());
        Reserve<String> all = Reserve.whole("axe", "axe", "");
        assertTrue(all.whole());
        assertEquals(Reserves.WHOLE, all.units);
        assertEquals("axe all", all.toString());
        assertEquals(six, Reserve.of("planks", List.of("oak", "birch"), 6, Kind.CONSUME, 2, "torch"));
        assertThrows(IllegalArgumentException.class, () -> need(-2, "oak"));
    }

    @Test
    void rule2ThreeKindsAllHoldTheirItems() {
        assertEquals(3, Kind.values().length);
        for (Kind kind : Kind.values()) {
            List<Reserve<String>> r = List.of(Reserve.of("w", List.of("oak"), 4, kind, 0, ""));
            assertEquals(6, Reserves.spare(r, Map.of("oak", 10), "oak"), kind + ": 10 - 4 = 6");
        }
        assertEquals(Kind.CONSUME, Reserve.of("w", List.of("oak"), 1, null, 0, "").kind);
    }

    @Test
    void rule3UnreservedIsFree() {
        List<Reserve<String>> r = List.of(need(2, "stick"));
        Map<String, Integer> bag = Map.of("cobble", 12, "stick", 5);
        assertFalse(Reserves.reserved(r, "cobble"));
        assertEquals(12, Reserves.spare(r, bag, "cobble"), "all 12");
        assertEquals(0, Reserves.spare(r, bag, "dirt"), "none held");
        assertEquals(Set.of("stick", "cobble"), Reserves.withSpare(r, bag, List.of("stick", "dirt", "cobble")));
    }

    @Test
    void rule4AllOfItIsNeverFree() {
        List<Reserve<String>> r = List.of(Reserve.whole("keep", "a", ""), need(2, "a", "b"));
        Map<String, Integer> bag = Map.of("a", 3, "b", 2);
        assertEquals(0, Reserves.spare(r, bag, "a"), "all 3 held");
        assertEquals(0, Reserves.spare(r, bag, "b"), "the 2 must come from b, not from the held a");
        assertEquals(0, Reserves.spareThrowaway(r, bag, List.of("a")));
        assertTrue(Reserves.feasible(r, bag));
    }

    @Test
    void rule5SharedItems() {
        // 4 of oak or birch, 3 of oak; oak 5, birch 6. Oak may drop to 3 (2 free); birch to 2 (4 free).
        List<Reserve<String>> r = List.of(need(4, "oak", "birch"), need(3, "oak"));
        Map<String, Integer> bag = Map.of("oak", 5, "birch", 6);
        assertEquals(2, Reserves.spare(r, bag, "oak"));
        assertEquals(4, Reserves.spare(r, bag, "birch"));
    }

    @Test
    void rule6ByWorthBestFirstBlocksLast() {
        // 16 worth of fuel; coal is worth 8, a plank 1.
        List<Reserve<String>> fuel = List.of(new Reserve<>("fuel", List.of("plank", "coal"), Map.of("coal", 8), 16,
                Kind.CONSUME, 0, ""));
        assertEquals(10, Reserves.spareThrowaway(fuel, Map.of("coal", 3, "plank", 10), List.of("plank")),
                "2 coal = 16, no plank used");
        assertEquals(2, Reserves.spareThrowaway(fuel, Map.of("coal", 1, "plank", 10), List.of("plank")),
                "1 coal = 8, then 8 planks, 2 left");
        assertEquals(2, Reserves.spare(fuel, Map.of("coal", 3, "plank", 10), "coal"), "1 coal + 10 planks = 18");
        // A building block goes last even when it is worth more: 8 sticks meet 8, both logs stay.
        List<Reserve<String>> logs = List.of(new Reserve<>("fuel", List.of("log", "stick"), Map.of("log", 4), 8,
                Kind.CONSUME, 0, ""));
        assertEquals(2, Reserves.spareThrowaway(logs, Map.of("log", 2, "stick", 8), List.of("log")));
    }

    @Test
    void rule7EveryReservationAtOnce() {
        // 3 of a and 3 of a or b: 6 in all. a 4 + b 1 = 5 is short, though each alone would be met.
        List<Reserve<String>> r = List.of(need(3, "a"), need(3, "a", "b"));
        assertFalse(Reserves.feasible(r, Map.of("a", 4, "b", 1)));
        assertTrue(Reserves.feasible(r, Map.of("a", 4, "b", 2)), "a 3 + (a 1 + b 2)");
    }

    @Test
    void rule8BlocksAddedUpOverAllKinds() {
        List<Reserve<String>> r = List.of(need(5, "dirt", "cobble"));
        Map<String, Integer> bag = Map.of("dirt", 8, "cobble", 15, "stone", 4);
        assertEquals(18, Reserves.spareThrowaway(r, bag, List.of("dirt", "cobble")), "8 + 15 - 5: short of 20");
        assertEquals(22, Reserves.spareThrowaway(r, bag, List.of("dirt", "cobble", "stone")), "8 + 15 + 4 - 5");
    }

    @Test
    void sameAnswersAsTheForks() {
        List<String> items = List.of("a", "b", "c", "d", "e");
        Random random = new Random(20261222L);
        for (int run = 0; run < 500; run++) {
            List<Reserve<String>> ours = new ArrayList<>();
            List<baritone.api.process.Reserves.Reserve<String>> forks = new ArrayList<>();
            int reserves = random.nextInt(5);
            for (int i = 0; i < reserves; i++) {
                List<String> members = some(items, random);
                int shape = random.nextInt(3); // 0 plain, 1 whole, 2 weighted
                int units = shape == 1 ? Reserves.WHOLE : random.nextInt(13);
                Map<String, Integer> weight = new HashMap<>();
                if (shape == 2) {
                    for (String member : members) {
                        weight.put(member, 1 + random.nextInt(8));
                    }
                }
                Kind kind = Kind.values()[random.nextInt(Kind.values().length)];
                ours.add(new Reserve<>("r" + i, members, weight, units, kind, i, ""));
                forks.add(new baritone.api.process.Reserves.Reserve<>("r" + i, members, weight, units,
                        baritone.api.process.Reserves.Kind.valueOf(kind.name()), i, ""));
            }
            Map<String, Integer> bag = new HashMap<>();
            for (String item : items) {
                if (random.nextInt(4) > 0) {
                    bag.put(item, random.nextInt(13));
                }
            }
            List<String> blocks = some(items, random);
            String at = "run " + run + " " + ours + " bag " + bag + " blocks " + blocks;
            assertEquals(baritone.api.process.Reserves.feasible(forks, bag), Reserves.feasible(ours, bag), at);
            for (String item : items) {
                assertEquals(baritone.api.process.Reserves.spare(forks, bag, item), Reserves.spare(ours, bag, item),
                        at + " item " + item);
            }
            assertEquals(baritone.api.process.Reserves.spareThrowaway(forks, bag, blocks),
                    Reserves.spareThrowaway(ours, bag, blocks), at);
        }
    }

    /** At least one of the items, in list order. */
    private static List<String> some(List<String> items, Random random) {
        List<String> out = new ArrayList<>();
        for (String item : items) {
            if (random.nextBoolean()) {
                out.add(item);
            }
        }
        if (out.isEmpty()) {
            out.add(items.get(random.nextInt(items.size())));
        }
        return out;
    }
}
