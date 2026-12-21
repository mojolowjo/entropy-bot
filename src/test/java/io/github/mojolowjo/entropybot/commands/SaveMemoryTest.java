package io.github.mojolowjo.entropybot.commands;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
import io.github.mojolowjo.entropybot.aa.brain.Failures;
import io.github.mojolowjo.entropybot.aa.brain.GameClock;
import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.LineDeposits;
import io.github.mojolowjo.entropybot.aa.brain.StationHolds;
import io.github.mojolowjo.entropybot.aa.brain.Thing;
import io.github.mojolowjo.entropybot.aa.AaDesires;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Clock;
import io.github.mojolowjo.entropybot.aa.core.FakePort;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.TakeHolds;
import io.github.mojolowjo.entropybot.save.StateCodec;
import io.github.mojolowjo.entropybot.save.StateDiff;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Save points: the brain's memory written, read into a brain that has just started, written again: the same. */
class SaveMemoryTest {
    private static final long NOW = 10_000_000;

    private static Blackboard board() { return new Blackboard(new Clock.Fake(NOW), new FakePort(), new Tracer()); }

    private static Goals.Goal order(Blackboard bb, Brain b, String key, int n) {
        Goals.Goal g = Goals.add(bb, new Thing.Result(key, key, false, List.of("minecraft:" + key), List.of(), 1, null, "", null), n, 0, NOW);
        b.add(AaDesires.ownerGoal(g));
        return g;
    }

    @AfterEach
    void clear() {
        StationHolds.INSTANCE.reset();
        TakeHolds.INSTANCE.reset();
        GameClock.restore(System.currentTimeMillis());
    }

    private static JsonObject text(Blackboard bb, Brain b) {
        StateCodec c = new StateCodec(new JsonObject());
        JsonObject o = SaveMemory.write(c, bb, b);
        o.add("objects", c.objects());
        return JsonParser.parseString(o.toString()).getAsJsonObject();       // through text, as on disk
    }

    /** Two orders, the first parked with its tries and a move-away step, a rest, holds: all of it back in a fresh brain. */
    private JsonObject played(Blackboard bb, Brain b) {
        Goals.Goal iron = order(bb, b, "iron_ingot", 16), coal = order(bb, b, "coal", 64);
        iron.parked = "no way";
        iron.tries.add("source ore 1 2 3");
        iron.triedOn.put("source ore 1 2 3", 7L);
        coal.awayLeg = new Step.MoveAway(1, 2, 3, 16);
        b.failures.failed("goal.iron_ingot", null, "no path", NOW, bb.in);
        b.stack().push("judge.safe", "lava: near");
        StationHolds.INSTANCE.walkFailed("goal.coal", 4, 5, 6, "no path", new int[] {1, 2, 3});
        TakeHolds.INSTANCE.shortAt(7, 8, 9, "minecraft:furnace", new int[] {1, 2, 3}, "short");
        return text(bb, b);
    }

    @Test
    void whatIsWritten_isBack_inAFreshBrain() {
        Brain b1 = new Brain("b", "b", safe());
        JsonObject saved = played(board(), b1);
        StationHolds.INSTANCE.reset();
        TakeHolds.INSTANCE.reset();

        Blackboard bb = board();
        Brain b = new Brain("b", "b", safe());
        var l = SaveMemory.read(saved, SaveMemory.codec(saved), bb, b);
        assertEquals(2, l.orders());
        assertEquals(List.of(), l.defaults());
        assertEquals(List.of(), l.dropped());
        assertEquals(List.of(), l.problems());
        assertEquals(List.of(), l.notes());
        assertEquals(List.of("goal.iron_ingot", "goal.coal"), b.stack().orders());
        assertEquals("judge.safe", b.stack().helper());
        Goals.Goal iron = Goals.of(bb).get(0), coal = Goals.of(bb).get(1);
        assertEquals("no way", iron.parked);
        assertEquals(7L, iron.triedOn.get("source ore 1 2 3"));
        assertEquals(new Step.MoveAway(1, 2, 3, 16), coal.awayLeg, "a typed step, by its name");
        assertEquals(b1.failures.fails("goal.iron_ingot", null), b.failures.fails("goal.iron_ingot", null));
        assertEquals(List.of(), StateDiff.of(saved, text(bb, b), Set.of("clock")));
    }

    private static Desire safe() { return AaDesires.safe(); }

    /** A save of a build with one field more and one less than this one: loads, and both are named. */
    @Test
    void aFieldMore_aFieldLess_areNamed() {
        JsonObject saved = played(board(), new Brain("b", "b", safe()));
        JsonObject first = saved.getAsJsonObject("objects").getAsJsonObject("1");
        first.addProperty("oldField", 3);
        first.remove("replans");
        var l = SaveMemory.read(saved, SaveMemory.codec(saved), board(), new Brain("b", "b", safe()));
        assertEquals(List.of("aa.brain.Goals$Goal.oldField"), l.dropped());
        assertEquals(List.of("aa.brain.Goals$Goal.replans"), l.defaults());
    }

    /** A step type the new build no longer has: that field alone is lost, and said. */
    @Test
    void aStepThisBuildLacks_isSaid_andTheOrderStillLoads() {
        JsonObject saved = played(board(), new Brain("b", "b", safe()));
        saved.getAsJsonObject("objects").getAsJsonObject("2").getAsJsonObject("awayLeg").addProperty("#t", "aa.moves.Step$Gone");
        Blackboard bb = board();
        var l = SaveMemory.read(saved, SaveMemory.codec(saved), bb, new Brain("b", "b", safe()));
        assertEquals(2, l.orders());
        assertNull(Goals.of(bb).get(1).awayLeg);
        assertEquals(1, l.problems().size(), l.problems().toString());
        assertTrue(l.problems().get(0).contains("awayLeg"));
    }

    /** Sets and maps with no order of their own come out sorted: the load check compares two games. */
    @Test
    void aHashSet_isWrittenInOneOrder() {
        StateCodec c = new StateCodec(new JsonObject());
        assertEquals("[\"a\",\"b\",\"c\",\"d\"]", c.value(Set.of("d", "b", "a", "c"), Set.class, "t").toString());
        assertEquals("[\"d\",\"a\"]", c.value(new java.util.LinkedHashSet<>(List.of("d", "a")), Set.class, "t").toString());
    }

    @Test
    void anOrderThatCannotBeRead_stopsTheLoad() {
        JsonObject saved = played(board(), new Brain("b", "b", safe()));
        saved.getAsJsonObject("objects").getAsJsonObject("2").remove("r");
        assertThrows(StateCodec.Unreadable.class, () -> SaveMemory.read(saved, SaveMemory.codec(saved), board(), new Brain("b", "b", safe())));
    }

    @Test
    void anOrderOrHelperThisBuildDoesNotHave_leavesTheLine_andIsSaid() {
        JsonObject saved = played(board(), new Brain("b", "b", safe()));
        Brain b = new Brain("b", "b");
        saved.getAsJsonObject("brain").getAsJsonObject("stack").getAsJsonArray("orders").add("build.house");
        var l = SaveMemory.read(saved, SaveMemory.codec(saved), board(), b);
        assertEquals(2, l.notes().size(), l.notes().toString());
        assertEquals(List.of("goal.iron_ingot", "goal.coal"), b.stack().orders());
        assertNull(b.stack().helper());
    }

    @Test
    void aNewerFormat_isRefused() {
        JsonObject o = new JsonObject();
        o.addProperty("format", SaveMemory.FORMAT + 1);
        assertThrows(StateCodec.Unreadable.class, () -> SaveMemory.codec(o));
    }

    /** One order held by two stores is one object again, not two that drift apart. */
    @Test
    void aLinesDeposit_holdsTheSameOrder() {
        Blackboard bb = board();
        Brain b = new Brain("b", "b");
        Goals.Goal g = order(bb, b, "coal", 8);
        LineDeposits ld = new LineDeposits();
        ld.add(g, "b1", true);
        StateCodec w = new StateCodec(new JsonObject());
        JsonObject saved = SaveMemory.write(w, bb, b);
        saved.add("ld", w.write(ld));
        saved.add("objects", w.objects());
        assertEquals(1, w.objects().size());
        StateCodec r = SaveMemory.codec(saved);
        Blackboard bb2 = board();
        SaveMemory.read(saved, r, bb2, new Brain("b", "b"));
        LineDeposits back = new LineDeposits();
        r.read(saved.getAsJsonObject("ld"), back);
        StateCodec w2 = new StateCodec(new JsonObject());
        JsonObject again = SaveMemory.write(w2, bb2, new Brain("b", "b"));
        again.add("ld", w2.write(back));
        assertEquals(1, w2.objects().size(), "still one order");
        assertEquals(saved.get("ld"), again.get("ld"));
    }
}
