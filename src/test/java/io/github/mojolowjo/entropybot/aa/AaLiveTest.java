package io.github.mojolowjo.entropybot.aa;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The dashboard's live AA tree: the JSON follows the built tree, lights the running path, lists the desires. */
class AaLiveTest {
    final Clock.Fake clock = new Clock.Fake(10_000_000);
    final FakePort port = new FakePort();
    final Blackboard bb = new Blackboard(clock, port, new Tracer());

    @org.junit.jupiter.api.BeforeEach
    void chainWorld() { TS.richWorld(bb); }

    @org.junit.jupiter.api.AfterEach
    void chainWorldGone() { io.github.mojolowjo.entropybot.aa.brain.TestData.clear(); }
    final AaTree tree = AaTree.build();

    static void ids(JsonObject n, List<String> out) {
        out.add(n.get("id").getAsString());
        if (n.has("kids")) for (JsonElement k : n.getAsJsonArray("kids")) ids(k.getAsJsonObject(), out);
    }

    @Test
    void theTreeIsTheBuiltTreeNodeForNode() {
        JsonObject o = AaLive.json(tree, bb, false, AaLive.switchesV());
        List<String> got = new ArrayList<>(), want = new ArrayList<>();
        ids(o.getAsJsonObject("tree"), got);
        for (Node n : tree.nodes()) want.add(n.id);
        assertEquals(want, got);
        assertEquals("root", o.getAsJsonArray("path").get(0).getAsString());
        assertEquals(0, o.getAsJsonArray("desires").size());          // nothing scored before the first tick
        // a valid JSON document end to end
        assertEquals(o, JsonParser.parseString(o.toString()));
    }

    /** m0j 2026-12-16: only orders run on the stack (no table upkeep any more), so the tests give one. */
    void order() {
        tree.brain.add(new io.github.mojolowjo.entropybot.aa.brain.Desire("goal.x", io.github.mojolowjo.entropybot.aa.brain.Desire.Kind.OWNER,
                io.github.mojolowjo.entropybot.aa.core.RunJob.of("goal.x.job", io.github.mojolowjo.entropybot.aa.core.TaskKind.WAIT,
                        List.of(new io.github.mojolowjo.entropybot.aa.moves.Step.Obtain("do x", 1)), "brain"), b -> 1));
    }

    @Test
    void aRunningTickLightsThePathAndListsTheDesires() {
        order();
        assertEquals(Status.RUNNING, tree.tick(bb));
        JsonObject o = AaLive.json(tree, bb, true, 5);
        JsonArray path = o.getAsJsonArray("path");
        List<String> p = new ArrayList<>();
        for (JsonElement e : path) p.add(e.getAsString());
        assertEquals(List.of("root", "slot", "brain"), p.subList(0, 3));
        assertEquals("goal.x", o.get("running").getAsString());
        JsonArray ds = o.getAsJsonArray("desires");
        assertEquals(tree.brain.desires().size(), ds.size());
        boolean sawRunning = false;
        for (JsonElement e : ds) {
            JsonObject d = e.getAsJsonObject();
            assertTrue(d.has("score") && d.has("skip") && d.has("kind"));
            sawRunning |= d.get("running").getAsBoolean();
        }
        assertTrue(sawRunning);
        // the task started: one decision line in the switches
        assertEquals(1, o.getAsJsonArray("switches").size());
        assertTrue(o.getAsJsonArray("switches").get(0).getAsJsonObject().has("chain"));
    }

    @Test
    void picksListsTheRunningPickWithTimeDesireScoreAndOption() {
        assertEquals(0, AaLive.json(tree, bb, true, 5).getAsJsonArray("picks").size());     // nothing picked before the first tick
        order();
        assertEquals(Status.RUNNING, tree.tick(bb));
        JsonArray pk = AaLive.json(tree, bb, true, 5).getAsJsonArray("picks");
        assertEquals(1, pk.size());
        JsonObject p = pk.get(0).getAsJsonObject();
        assertEquals("goal.x", p.get("desire").getAsString());
        assertEquals(clock.now(), p.get("t").getAsLong());
        assertTrue(p.get("score").getAsDouble() > 0);
        assertTrue(p.has("option"));
    }

    @Test
    void picksKeepTheLastTenNewestFirst() {
        // the Brain's own list is capped at PICKS_KEPT, oldest dropped; the JSON lists newest first
        order();
        for (int i = 0; i < 15; i++) {
            tree.tick(bb);
            clock.advance(1000);
        }
        var kept = tree.brain.lastPicks();
        assertTrue(kept.size() <= io.github.mojolowjo.entropybot.aa.brain.Brain.picksKept());
        JsonArray pk = AaLive.json(tree, bb, true, 5).getAsJsonArray("picks");
        assertEquals(kept.size(), pk.size());
        for (int i = 1; i < pk.size(); i++)
            assertTrue(pk.get(i - 1).getAsJsonObject().get("t").getAsLong() >= pk.get(i).getAsJsonObject().get("t").getAsLong());
    }

    @Test
    void switchesKeepOnlyTheLastN() {
        for (int i = 0; i < 8; i++) bb.tracer.decision(clock.now() + i, "t", null, "c" + i, "r");
        JsonArray sw = AaLive.json(tree, bb, true, 3).getAsJsonArray("switches");
        assertEquals(3, sw.size());
        assertEquals("c7", sw.get(2).getAsJsonObject().get("chain").getAsString());
    }

    static JsonObject find(JsonObject n, String id) {
        if (n.get("id").getAsString().equals(id)) return n;
        if (n.has("kids")) for (JsonElement k : n.getAsJsonArray("kids")) {
            JsonObject f = find(k.getAsJsonObject(), id);
            if (f != null) return f;
        }
        return null;
    }
}
