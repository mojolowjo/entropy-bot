package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** todo 3: the rule alone, on made-up data: a route that uses up an input worth as much by itself is never cheaper. */
class RoutePruneTest {
    static ItemWorth.Recipe r(int out, String... in) { return new ItemWorth.Recipe(out, List.of(in)); }

    static RoutePrune.Cut cut(Map<String, Integer> v, String item, ItemWorth.Recipe r) { return RoutePrune.neverCheaper(v, x -> true, item, r); }

    @Test
    void equalValueIsCut() {
        RoutePrune.Cut k = cut(Map.of("m:a", 100, "m:b", 100), "m:b", r(1, "m:a", "m:other"));
        assertNotNull(k);
        assertEquals(java.util.Set.of("m:a"), k.inputs());
    }

    @Test
    void aMadeItemWorthMoreKeepsItsRoute() {
        assertNull(cut(Map.of("m:a", 100, "m:b", 101), "m:b", r(1, "m:a", "m:other")));
        assertNull(cut(Map.of("m:a", 300, "m:b", 300), "m:b", r(4, "m:a")), "one makes four of the same value");
    }

    @Test
    void twoForOneIsCutAndCountsPiecesOverOutput() {
        assertNotNull(cut(Map.of("m:a", 100, "m:b", 100), "m:b", r(1, "m:a", "m:a")));
        assertNotNull(cut(Map.of("m:a", 300, "m:b", 150), "m:b", r(6, "m:a", "m:a", "m:a")), "900 in, 900 out");
        assertNull(cut(Map.of("m:a", 100, "m:b", 67), "m:b", r(3, "m:a", "m:a")), "200 in, 201 out");
    }

    @Test
    void noInputOfTheNeedKeepsTheRoute() { assertNull(cut(Map.of("m:b", 100), "m:b", r(1, "m:x", "m:y"))); }

    @Test
    void everyChoiceOfTheSlotMustServe() {
        var two = new ItemWorth.Recipe(1, List.of("m:a"), List.of(List.of("m:a", "m:x")), ItemWorth.CRAFT);
        assertNull(cut(Map.of("m:a", 100, "m:b", 100), "m:b", two), "the slot takes an item that is no fuel");
        assertNotNull(cut(Map.of("m:a", 100, "m:b", 100, "m:x", 200), "m:b", two));
    }

    @Test
    void anInputNotUsedUpCutsNothing() {
        assertNull(RoutePrune.neverCheaper(Map.of("m:tool", 200, "m:b", 100), x -> !x.equals("m:tool"), "m:b", r(1, "m:tool", "m:y")));
    }

    @Test
    void slackIsWhatTheRouteUsesPastTheInputAlone() {
        Map<String, Integer> v = Map.of("m:wool", 100, "m:banner", 300);
        var rec = r(1, Collections.nCopies(6, "m:wool").toArray(new String[0]));
        RoutePrune p = RoutePrune.of(v, x -> true, i -> i.equals("m:banner") ? List.of(rec) : List.of());
        assertEquals(1, p.size());
        assertEquals(6 * 11 - 33, p.slack("m:banner", rec, p.cut("m:banner", rec), 11));
        assertTrue(p.neverMade("m:banner", List.of(rec)));
        assertFalse(p.neverMade("m:wool", List.of()), "no recipe at all: not a made item");
    }
}
