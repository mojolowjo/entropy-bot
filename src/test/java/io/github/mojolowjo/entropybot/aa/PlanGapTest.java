package io.github.mojolowjo.entropybot.aa;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 6 (design 06-check-used-facts-and-offers A.1; coal 2026-12-16: 32 re-plans, 633 "kept the running pick" lines): the
 * planner tree tells the facts the winning plan read from the ones only losing ways read, each with the seconds that way
 * lost by. Hand tree: a need with four ways - the winner (reads seen oak), a way that lost by 40 s (seen birch), one whose
 * loss is not known (a failed walk: price 1 2 3), one that lost by 5 s (seen spruce); the root reads the feet; seen dirt is
 * read by the winner and by the 40 s loser.
 */
class PlanGapTest {
    static PlanNodes.Fact f(String field, String key) { return new PlanNodes.Fact(field, key); }

    static PlanNodes.Node node(String kind, PlanNodes.Fact... reads) {
        PlanNodes.Node n = new PlanNodes.Node(kind, kind, null, 0);
        Map<PlanNodes.Fact, Object> r = new LinkedHashMap<>();
        for (PlanNodes.Fact x : reads) r.put(x, "v");
        n.reads = r;
        return n;
    }

    static void child(PlanNodes.Node up, Object ck, PlanNodes.Node k, Double lost) {
        Map<Object, List<PlanNodes.Node>> c = new LinkedHashMap<>(up.children);
        c.computeIfAbsent(ck, x -> new ArrayList<>()).add(k);
        up.children = c;
        if (lost != null) {
            Map<Object, Double> l = new LinkedHashMap<>(up.losers);
            l.put(ck, lost);
            up.losers = l;
        }
    }

    static final PlanNodes.Fact FEET = f("feet", null), OAK = f("seen", "oak"), BIRCH = f("seen", "birch"), PRICE = f("price", "1 2 3"),
            SPRUCE = f("seen", "spruce"), DIRT = f("seen", "dirt");

    static PlanNodes.Node tree() {
        PlanNodes.Node root = node("root", FEET);
        PlanNodes.Node need = node("need");
        child(root, "need", need, null);
        child(need, List.of(0, 0, "oak"), node("way", OAK, DIRT), null);
        child(need, List.of(0, 1, "birch"), node("way", BIRCH, DIRT), 40.0);
        child(need, List.of(0, 2, "walk"), node("way", PRICE), Double.NaN);
        child(need, List.of(0, 3, "spruce"), node("way", SPRUCE), 5.0);
        return root;
    }

    @Test
    void winnerFacts_areLeftOut_losersCarryTheirGap() {
        PlanNodes.Gaps g = PlanNodes.gaps(tree());
        assertNull(g.losers().get(FEET), "the root's read is the winner's");
        assertNull(g.losers().get(OAK), "the winning way's read");
        assertNull(g.losers().get(DIRT), "read by the winner too: the winner's");
        assertEquals(new PlanNodes.Gap(40, false), g.losers().get(BIRCH));
        assertEquals(new PlanNodes.Gap(Double.POSITIVE_INFINITY, true), g.losers().get(PRICE), "a loss not known stays unknown");
        assertEquals(new PlanNodes.Gap(5, false), g.losers().get(SPRUCE));
        assertEquals(5.0, g.minGap(), 1e-9, "the smallest known loss on the winning path");
    }

    @Test
    void nestedLoser_takesTheSmallerGap_andUnknownSpreads() {
        PlanNodes.Node root = node("root");
        PlanNodes.Node lost40 = node("way");
        child(root, List.of(0, 1, "far"), lost40, 40.0);
        child(root, List.of(0, 0, "near"), node("way", OAK), null);
        PlanNodes.Fact inner = f("seen", "inner"), unknown = f("price", "4 5 6"), plain = f("seen", "plain");
        child(lost40, List.of(0, 1, "sub"), node("way", inner), 3.0);
        child(lost40, List.of(0, 2, "subWalk"), node("way", unknown), Double.NaN);
        child(lost40, List.of(0, 0, "subWin"), node("way", plain), null);
        PlanNodes.Gaps g = PlanNodes.gaps(root);
        assertEquals(new PlanNodes.Gap(3, false), g.losers().get(inner), "inside a loser of 40 s, a sub-loser of 3 s: 3 s");
        assertTrue(g.losers().get(unknown).unknown(), "an unknown loss under a known one: unknown");
        assertEquals(new PlanNodes.Gap(40, false), g.losers().get(plain), "the loser's own winning sub-way: the loser's gap");
        assertEquals(40.0, g.minGap(), 1e-9, "only the losers on the winning path count for the feet bound");
    }

    @Test
    void factNodes_carryTheGaps() {
        PlanNodes.FactNodes fn = PlanNodes.factNodes(tree());
        assertEquals(new PlanNodes.Gap(40, false), fn.loser(BIRCH));
        assertNull(fn.loser(OAK));
        assertEquals(5.0, fn.minGap(), 1e-9);
        assertNull(PlanNodes.FactNodes.NONE.loser(BIRCH), "no tree: every fact is the winner's");
    }
}
