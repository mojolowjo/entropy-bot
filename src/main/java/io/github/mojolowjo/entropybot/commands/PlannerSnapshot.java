package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.GenWhere;
import io.github.mojolowjo.entropybot.aa.brain.MiningTiers;
import io.github.mojolowjo.entropybot.aa.brain.StripAreas;
import io.github.mojolowjo.entropybot.aa.brain.ToolUses;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 0.39.z78 D6 (design "the snapshot is today's NeedChain.World, frozen"): the facts the planner worker resolves from,
 * copied on the client tick. {@link #take}: every fact the request's last resolve read (its record, NeedChain.Read) is
 * asked of the live World now - the seen sources, the walks (the path asks are posted here, on the client tick), the
 * strips, the caves, the stations, the uses, the "where" facts, the strip areas and the main stations - and the World's
 * plain facts (the bag in its live order, the stations near, the holds, the rooms, the horizon) are copied - 0.39.z78 D6
 * review: the World's own values are immutable by its constructor (the bag Map.copyOf, the holds List.copyOf, Rooms'
 * cells List.copyOf, booleans and a double), the loot book is filled in its constructor and never written after (a
 * reading book is another object, not ready: the epoch), so sharing them is a copy. The frozen
 * World answers from these copies only: a fact not in the snapshot does not exist for the planner - it answers "not
 * known" (a walk computing, no source seen, no strip, ...), the read is recorded like any other, and the result's check
 * on the client tick finds it differs from the live answer, so that result is never applied; the next snapshot carries it.
 * {@code version}: the port's request counter; {@code takenAt}: the tick. No Minecraft types (JUnit: D6WorkerTest).
 * Loader notes: none.
 */
public final class PlannerSnapshot {
    private final NeedChain.World world;
    private final LinkedHashMap<String, Integer> bag;
    private final NeedChain.Extras extras;
    private final Map<PlanNodes.Fact, Object> answers;
    private final long version, takenAt;
    private final Object epoch;
    /** todo 6b (design B0): the feet when the snapshot was taken (null: not known) - how far the bot moved since the answer read. */
    private final int[] feet;

    private PlannerSnapshot(NeedChain.World world, LinkedHashMap<String, Integer> bag, NeedChain.Extras extras, Map<PlanNodes.Fact, Object> answers,
                            long version, long takenAt, Object epoch, int[] feet) {
        this.epoch = epoch;
        this.feet = feet;
        this.world = world;
        this.bag = bag;
        this.extras = extras;
        this.answers = answers;
        this.version = version;
        this.takenAt = takenAt;
    }

    public NeedChain.World world() { return world; }

    /** The live World's bag in its live order (NeedChain.initialBag on the worker reads this). */
    public LinkedHashMap<String, Integer> bag() { return new LinkedHashMap<>(bag); }

    public NeedChain.Extras extras() { return extras; }

    public long version() { return version; }

    public long takenAt() { return takenAt; }

    /** 0.39.z78 D6 review: the game data's epoch when the snapshot was taken (NeedChain.dataEpoch on the live World). */
    public Object epoch() { return epoch; }

    /** todo 6b: the feet the answer's snapshot was taken at (a copy; null: not known). */
    public int[] feet() { return feet == null ? null : feet.clone(); }

    /** The fact was copied into this snapshot (a fact read that was not is a "not known" answer, a miss). */
    public boolean copied(PlanNodes.Fact f) { return answers.containsKey(f); }

    /** The facts copied. */
    public Set<PlanNodes.Fact> facts() { return answers.keySet(); }

    /**
     * The snapshot of {@code live} for {@code keys} (the facts of the request's last result; none: the first resolve),
     * {@code known}: answers already asked of {@code live} this tick (the result's check), reused. Client tick.
     */
    public static PlannerSnapshot take(NeedChain.World live, Collection<PlanNodes.Fact> keys, Map<PlanNodes.Fact, Object> known, long version, long takenAt) {
        Map<PlanNodes.Fact, Object> a = new HashMap<>();
        for (PlanNodes.Fact f : keys) a.put(f, known != null && known.containsKey(f) ? known.get(f) : PlannerPort.timedAsk(live, f));
        // merge review 2026-11-25 (12; the reviewer: a 'uses' fact not copied answers UNLIMITED below, and the pickaxe readers
        // stop at the first one - NeedChain.pickUsesBefore, bagPickUses - so each round fetched one more pickaxe's uses and
        // every pickaxe kind in the bag cost one more worker resolve, dropped, while the bot stood): the uses of every pickaxe
        // in the bag are copied from the first round on (the same tier test as the planner's, MiningTiers; no name read)
        for (String id : live.bag().keySet()) {
            PlanNodes.Fact f = new PlanNodes.Fact("uses", id);
            if (!a.containsKey(f) && MiningTiers.toolTier(id, "pickaxe") > 0) a.put(f, known != null && known.containsKey(f) ? known.get(f) : PlannerPort.timedAsk(live, f));
        }
        // todo 6b B3: a "rank" fact's cells are ranked by estimates the worker reads quietly (not recorded): their live
        // estimates are copied with it, so the frozen rank is the live one
        if (live.path() != null) for (PlanNodes.Fact f : keys) {
            if (!"rank".equals(f.field()) || !(f.key() instanceof List<?> cells)) continue;
            for (Object o : cells) {
                if (!(o instanceof List<?> q) || q.size() < 3) continue;
                PlanNodes.Fact e = new PlanNodes.Fact("estimate", List.of(q.get(0), q.get(1), q.get(2)));
                if (!a.containsKey(e)) a.put(e, known != null && known.containsKey(e) ? known.get(e) : PlannerPort.timedAsk(live, e));
            }
        }
        NeedChain.World w = new NeedChain.World(live.bag(), live.tableNear(), live.furnaceNear(),
                // second review of w058-2 (rule 23 (2)): the frozen lookup is a Lookup as the live one is, so the "source
                // refused" fact (Lookup#refused, the owner's logs kind) reaches the worker from its copy - a plain function
                // answered "none said" off the render thread whatever was copied, so the worker planned an explore the
                // live check dropped every round. Not copied: none said (not known, a fetch: the next snapshot carries it).
                // The frozen list is the whole copy: a skip asked of it changes nothing (World#without filters the holds).
                ((NeedChain.Lookup) (word, skip) -> list(a, new PlanNodes.Fact("seen", word)))
                        .refusing(word -> (String) get(a, new PlanNodes.Fact("source refused", word), null)),
                type -> list(a, new PlanNodes.Fact("mobs", type)),
                live.loot(),
                word -> (int[]) get(a, new PlanNodes.Fact("band", word), null),
                live.horizonBlocks(),
                live.path() == null ? null : new FrozenPath(a, byCell(a)),
                kind -> (NeedChain.Spot) get(a, new PlanNodes.Fact("station", kind), null),
                id -> (Integer) get(a, new PlanNodes.Fact("uses", id), ToolUses.UNLIMITED),
                live.held(),
                word -> (NeedChain.StripBand) get(a, new PlanNodes.Fact("strip", word), null),
                word -> (NeedChain.CaveWay) get(a, new PlanNodes.Fact("cave", word), null),
                live.rooms(),
                new NeedChain.WhereFacts(word -> (GenWhere.Fact) get(a, new PlanNodes.Fact("where", word), null),
                        () -> (NeedChain.Surface) get(a, new PlanNodes.Fact("surface", null), null),
                        () -> { int[] f = (int[]) get(a, new PlanNodes.Fact("feet", null), null); return f == null ? null : f.clone(); },
                        () -> (GenWhere.Base) get(a, new PlanNodes.Fact("base", null), null),
                        () -> (Integer) get(a, new PlanNodes.Fact("lowest", null), null)),
                // merge review 2026-11-23 (forecast): the reserve table is a plain fact of the World like the bag, the holds and
                // the rooms (an immutable copy by its constructor): the worker reads the list the live check compares with
                live.reserves(),
                // job-kept-crafts review 3: the other orders' holds that fill from what comes in, a plain fact like the reserves
                live.fills());
        return new PlannerSnapshot(w, NeedChain.liveBag(live), new FrozenExtras(a), Map.copyOf(withNulls(a)), version, takenAt, NeedChain.dataEpoch(live), feetOf(live));
    }

    /** todo 6b (design B0): the live feet, null-safe (no where facts, no feet supplier, no answer). */
    static int[] feetOf(NeedChain.World live) {
        if (live == null || live.where() == null || live.where().feet() == null) return null;
        int[] f = live.where().feet().get();
        return f == null || f.length < 3 ? null : f.clone();
    }

    /** Map.copyOf refuses nulls: the copied answers with each null kept as a marker. */
    private static Map<PlanNodes.Fact, Object> withNulls(Map<PlanNodes.Fact, Object> a) {
        Map<PlanNodes.Fact, Object> out = new HashMap<>();
        for (var e : a.entrySet()) out.put(e.getKey(), e.getValue() == null ? NULL : e.getValue());
        return out;
    }

    private static final Object NULL = new Object();

    /** The copied answer of {@code f}, or {@code missing} ("not known": not in the snapshot). */
    private static Object get(Map<PlanNodes.Fact, Object> a, PlanNodes.Fact f, Object missing) {
        return a.containsKey(f) ? a.get(f) : missing;
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> list(Map<PlanNodes.Fact, Object> a, PlanNodes.Fact f) {
        Object v = get(a, f, List.of());
        return v == null ? List.of() : (List<T>) v;
    }

    /** The copied walks by their cell (x y z, into), whatever straight metres they were asked with. */
    private static Map<List<Object>, Object> byCell(Map<PlanNodes.Fact, Object> a) {
        Map<List<Object>, Object> out = new HashMap<>();
        for (var e : a.entrySet())
            if (e.getKey().field().equals("price") && e.getKey().key() instanceof NeedChain.PathKey k) out.put(List.of(k.x(), k.y(), k.z(), k.end()), e.getValue());
        return out;
    }

    /**
     * The walks as copied: a walk not asked here is "computing" (its ask is posted by the result's check on the client tick).
     * A walk asked with other straight metres than copied (the feet moved: the chain's hint changed) answers the copy of its
     * cell - the live provider prices from the feet and never reads the metres; where a provider does, the result's check
     * finds the answer differs and drops it, so nothing is applied on it.
     */
    private record FrozenPath(Map<PlanNodes.Fact, Object> a, Map<List<Object>, Object> cells) implements PathPrice {
        private Answer walk(int x, int y, int z, double dist, End end) {
            PlanNodes.Fact f = new PlanNodes.Fact("price", new NeedChain.PathKey(x, y, z, dist, end));
            if (a.containsKey(f)) return (Answer) a.get(f);
            List<Object> cell = List.of(x, y, z, end);
            return cells.containsKey(cell) ? (Answer) cells.get(cell) : Answer.computing(null);
        }

        @Override public Answer price(int x, int y, int z, double dist) { return walk(x, y, z, dist, End.BESIDE); }

        @Override public Answer priceInto(int x, int y, int z, double dist) { return walk(x, y, z, dist, End.INTO); }

        @Override public Answer priceLevel(int y, double dist) { return walk(0, y, 0, dist, End.LEVEL); }

        @Override public double estimate(int x, int y, int z) {
            Object v = get(a, new PlanNodes.Fact("estimate", List.of(x, y, z)), Double.NaN);
            return v == null ? Double.NaN : (Double) v;
        }

        @Override public double estimateFrom(int[] from, int x, int y, int z) {
            Object v = get(a, new PlanNodes.Fact("estimateFrom", List.of(from[0], from[1], from[2], x, y, z)), Double.NaN);
            return v == null ? Double.NaN : (Double) v;
        }

        @Override public Walk toBlock(int x, int y, int z) { return (Walk) get(a, new PlanNodes.Fact("toBlock", List.of(x, y, z)), null); }

        /** The worker posts nothing: a ranked-out walk is an effect, run on the client tick when the result is applied. */
        @Override public void rankedOut(int x, int y, int z) {}

        @Override public boolean pending() { return Boolean.TRUE.equals(get(a, new PlanNodes.Fact("pending", null), false)); }

        @Override public long landed() { Object v = get(a, new PlanNodes.Fact("landed", null), 0L); return v == null ? 0 : (Long) v; }

        @Override public int firstAnswersPending() { Object v = get(a, new PlanNodes.Fact("first answers pending", null), -1); return v == null ? -1 : (Integer) v; }
    }

    /** The strip areas and the main stations as copied (not copied: no faces seen, no fresh start, not a main). */
    private record FrozenExtras(Map<PlanNodes.Fact, Object> a) implements NeedChain.Extras {
        @Override public StripAreas.Yield along(int x, int y, int z, String heading, Collection<String> ores) {
            Object v = get(a, new PlanNodes.Fact("areas along", List.of(x, y, z, heading, List.copyOf(ores))), StripAreas.Yield.NONE);
            return v == null ? StripAreas.Yield.NONE : (StripAreas.Yield) v;
        }

        @Override public int[] freshStart(int x, int y, int z, String heading) {
            int[] v = (int[]) get(a, new PlanNodes.Fact("fresh start", List.of(x, y, z, heading)), null);
            return v == null ? null : v.clone();
        }

        @Override public boolean isMain(NeedChain.Spot sp) { return Boolean.TRUE.equals(get(a, new PlanNodes.Fact("main", sp), false)); }
    }
}
