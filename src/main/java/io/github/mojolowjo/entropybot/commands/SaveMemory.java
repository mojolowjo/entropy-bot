package io.github.mojolowjo.entropybot.commands;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import io.github.mojolowjo.entropybot.aa.AaDesires;
import io.github.mojolowjo.entropybot.aa.brain.BatchWay;
import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.GameClock;
import io.github.mojolowjo.entropybot.aa.brain.Goals;
import io.github.mojolowjo.entropybot.aa.brain.LineDeposits;
import io.github.mojolowjo.entropybot.aa.brain.StationHolds;
import io.github.mojolowjo.entropybot.aa.brain.WorldFacts;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.judge.HazardCells;
import io.github.mojolowjo.entropybot.aa.moves.BandHold;
import io.github.mojolowjo.entropybot.aa.moves.TakeHolds;
import io.github.mojolowjo.entropybot.guard.RefusedBreaks;
import io.github.mojolowjo.entropybot.save.SaveParts;
import io.github.mojolowjo.entropybot.save.StateCodec;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;

/**
 * Save points (plans/save-points.md section 4): the brain's memory of the running game as one JSON object, and back into a
 * brain that has just started. The roots are here; what each class saves is SaveParts' table. The running plan is not
 * saved: after a load the brain picks its order and asks the planner again (mode "decide"). Client thread only.
 *
 * <p>Pure but for AaRuntime itself (JUnit: SaveMemoryTest, on a blackboard and a brain). Loader notes: none.
 */
final class SaveMemory {
    private SaveMemory() {}

    /** The state.json layout; a save with a higher one is refused. */
    static final int FORMAT = 1;    // structural: a file version

    /** What a load brought back, for its log line. */
    record Loaded(int orders, List<String> defaults, List<String> dropped, List<String> problems, List<String> notes) {}

    /** The classes whose saved fields are static, and the one-of-a-kind stores. */
    private static final List<Class<?>> STATICS = List.of(Goals.class, HazardCells.class, BandHold.class, Mining.class);

    private static Type listOf(Class<?> of) {
        return new ParameterizedType() {
            @Override public Type[] getActualTypeArguments() { return new Type[] {of}; }
            @Override public Type getRawType() { return List.class; }
            @Override public Type getOwnerType() { return null; }
        };
    }

    // ---- to JSON ----

    static JsonObject write(AaRuntime aa, PlannerPort planner) {
        StateCodec c = new StateCodec(new JsonObject());
        JsonObject out = write(c, aa.bb, aa.tree.brain);
        out.add("runtime", c.write(aa));
        out.add("planner", c.write(planner));
        out.add("objects", c.objects());
        return out;
    }

    /** The part that needs no game: the board's stores, the brain and the one-of-a-kind stores ("objects" is the caller's to add, last). */
    static JsonObject write(StateCodec c, Blackboard bb, Brain brain) {
        JsonObject out = new JsonObject();
        out.addProperty("format", FORMAT);
        out.addProperty("clock", GameClock.ms());
        out.add("goals", c.value(Goals.of(bb), listOf(Goals.Goal.class), "goals"));
        out.add("finished", c.value(Goals.finished(bb), listOf(Goals.Finished.class), "finished"));
        out.add("worldFacts", c.write(WorldFacts.of(bb)));
        JsonObject board = new JsonObject();
        for (String k : SaveParts.BOARD) board.add(k, c.value(bb.fact(k), Object.class, k));
        out.add("board", board);
        out.add("brain", c.write(brain));
        out.add("stationHolds", c.write(StationHolds.INSTANCE));
        out.add("takeHolds", c.write(TakeHolds.INSTANCE));
        out.add("refusedBreaks", c.write(RefusedBreaks.INSTANCE));
        JsonObject statics = new JsonObject();
        for (Class<?> s : STATICS) statics.add(s.getSimpleName(), c.writeStatics(s));
        out.add("statics", statics);
        return out;
    }

    // ---- back ----

    /**
     * The saved memory put into {@code aa}. Throws {@link StateCodec.Unreadable} when an order cannot be read: a replay
     * without its order means nothing. The clock is set first, so nothing put back is older or newer than it was.
     */
    static Loaded read(JsonObject in, AaRuntime aa, PlannerPort planner, LineDeposits ld) {
        StateCodec c = codec(in);
        BatchWay.clear();
        planner.forget();
        Loaded l = read(in, c, aa.bb, aa.tree.brain);
        JsonObject rt = part(in, "runtime");
        c.read(rt, aa);
        c.read(part(in, "planner"), planner);
        if (rt == null) return l;
        aa.bb.fact(LineDeposits.FACT, ld);
        JsonObject was = part(rt, "lineDeposits");
        if (was != null && was.has("onWay") && was.get("onWay").getAsBoolean()) {                       // the bot was on its way to the chest: that walk is gone, the items are owed again
            ld.failed();
            l.notes.add("a deposit was under way: its items are owed again");
        }
        return l;
    }

    static StateCodec codec(JsonObject in) {
        int f = in.has("format") ? in.get("format").getAsInt() : 0;
        if (f < 1 || f > FORMAT) throw new StateCodec.Unreadable("the save's format is " + f + ", this build reads up to " + FORMAT);
        return new StateCodec(in.getAsJsonObject("objects"));
    }

    @SuppressWarnings("unchecked")
    static Loaded read(JsonObject in, StateCodec c, Blackboard bb, Brain brain) {
        GameClock.restore(in.get("clock").getAsLong());
        List<String> notes = new ArrayList<>();
        // ---- the orders first: the brain's stack names them ----
        int want = in.getAsJsonArray("goals").size();
        List<Goals.Goal> goals = (List<Goals.Goal>) c.make(in.get("goals"), listOf(Goals.Goal.class), "goals");
        if (goals.size() != want) throw new StateCodec.Unreadable("an order of the save cannot be read: " + c.problems);
        List<Goals.Goal> live = Goals.of(bb);
        for (Goals.Goal g : live) brain.remove(g.id(), "a save point is loaded");
        live.clear();
        live.addAll(goals);
        for (Goals.Goal g : goals) {
            if (g.depositGoal) Goals.owedNone(bb, g);
            brain.add(AaDesires.ownerGoal(g));
        }
        List<Goals.Finished> fin = Goals.finished(bb);
        fin.clear();
        if (in.has("finished")) fin.addAll((List<Goals.Finished>) c.make(in.get("finished"), listOf(Goals.Finished.class), "finished"));
        c.read(part(in, "worldFacts"), WorldFacts.of(bb));
        JsonObject board = part(in, "board");
        if (board != null) for (String k : SaveParts.BOARD) {
            JsonElement v = board.get(k);
            bb.fact(k, v == null || v instanceof JsonNull ? null : c.make(v, Object.class, k));
        }
        // ---- the brain: its stack, counts and rests; then what this build's brain cannot run leaves the line ----
        c.read(part(in, "brain"), brain);
        for (String id : brain.stack().orders())
            if (brain.desires().stream().noneMatch(d -> d.id.equals(id))) {
                brain.stack().remove(id);
                notes.add("order " + id + " is not among the orders this build can run: out of the line");
            }
        String helper = brain.stack().helper();
        if (helper != null && brain.desires().stream().noneMatch(d -> d.id.equals(helper))) {
            brain.stack().pop();
            notes.add("helper " + helper + " is not in this build: gone");
        }
        c.read(part(in, "stationHolds"), StationHolds.INSTANCE);
        c.read(part(in, "takeHolds"), TakeHolds.INSTANCE);
        c.read(part(in, "refusedBreaks"), RefusedBreaks.INSTANCE);
        JsonObject statics = part(in, "statics");
        for (Class<?> s : STATICS) c.readStatics(part(statics, s.getSimpleName()), s);
        return new Loaded(goals.size(), c.defaults, c.dropped, c.problems, notes);
    }

    private static JsonObject part(JsonObject in, String k) { return in != null && in.get(k) instanceof JsonObject o ? o : null; }
}
