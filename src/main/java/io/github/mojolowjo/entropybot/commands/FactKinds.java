package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.Deep;
import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PathPrice;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.brain.MiningTiers;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.brain.Unit;
import io.github.mojolowjo.entropybot.aa.moves.Step;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * todo 6b (design 06b-only-real-news; games 2026-12-20 at 9127470: of the changes that dropped planner answers almost none
 * were news - "estimate [-5, 71, 8]: 1.07 -> 0.89 -> 0.71" as the bot walked, "uses wooden_pickaxe: none -> 59" right after
 * the bot made it, "price: COMPUTING -> PRICED -> COMPUTING (queued)"): what KIND of change one changed planner fact is -
 * the bot's own position, the running plan's own progress, a price the answer was waiting for, a number too small to
 * flip the pick, real news, or other. The planner port sorts by it (PlannerPort.verdict); only news and other may drop
 * an answer. Pure (JUnit: FactKindsTest). Loader notes: none.
 */
public final class FactKinds {
    private FactKinds() {}

    /** The kinds of change (design 06b parts 0-5). */
    public enum Kind { POSITION, PROGRESS, AWAITED, SMALL, NEWS, OTHER, BROKEN }     // todo 13: BROKEN, an answer that does not work (AnswerWorks)

    /**
     * What the bot is doing now, handed in by AaRuntime (design B1): {@code healthy} - a step of the running plan runs (not
     * failed, not paused); its run, index and step; the plan's counts for it; the cell it works at (null: none named);
     * the feet now. {@link #NONE}: nothing known - every rule that needs it is off.
     */
    public record Progress(boolean healthy, long runId, int index, Step running, Map<String, Integer> uses, int[] cell, int[] feetNow) {
        public static final Progress NONE = new Progress(false, -1, -1, null, Map.of(), null, null);
    }

    /**
     * The kind of one changed fact (design 06b B2-B5, in this order): a price landing or being searched again (AWAITED);
     * the running step's own effects on tools, sources near its cell and the station it places or takes (PROGRESS); an
     * estimate that moved no more than the feet's walk (POSITION); a number that moved under half the smallest gap
     * {@code minGap} (SMALL); a source seen that was not seen (NEWS); else OTHER. {@code feetThen}: the feet the answer
     * read (null: not known). Each rule only when its setting is on.
     */
    public static Kind kindOf(PlanNodes.Fact f, Object kept, Object now, int[] feetThen, Progress p, double minGap) {
        Progress pr = p == null ? Progress.NONE : p;
        String field = f.field();
        if (kept instanceof PathPrice.Answer a && now instanceof PathPrice.Answer b) {
            if (on("planner.awaitedPrices") && (landed(a, b) || searchedAgain(a, b))) return Kind.AWAITED;
            if (lost(a, b)) return Kind.OTHER;
            if (a.walk() != null && b.walk() != null && small(Math.abs(a.walk().seconds() - b.walk().seconds()), minGap)) return Kind.SMALL;
            return Kind.OTHER;
        }
        if (pr.healthy() && on("planner.ownProgress")) {
            // review 1 (06b): a worn tool is progress only going down (a new or better tool is not the step's own); a source
            // seen for the first time is news even next to the step
            if ("uses".equals(field) && f.key() instanceof String tool && (progressItems(pr).contains(word(tool)) || isTool(tool) && worn(kept, now))) return Kind.PROGRESS;
            if ("seen".equals(field) && kept instanceof List<?> a && now instanceof List<?> b && added(a, b).isEmpty() && allNear(a, b, near(pr))) return Kind.PROGRESS;
            if (isStation(field) && stationStep(pr.running())) return Kind.PROGRESS;
        }
        if ("estimate".equals(field) && kept instanceof Number a && now instanceof Number b && Double.isFinite(a.doubleValue()) && Double.isFinite(b.doubleValue())) {
            double slack = Tuning.get("planner.estimateSlack");
            if (slack > 0 && feetThen != null && pr.feetNow() != null
                    && Math.abs(a.doubleValue() - b.doubleValue()) <= dist(feetThen, pr.feetNow()) * Unit.seconds(1) * slack) return Kind.POSITION;
        }
        // design B2 rule 3 ("any Number"), kept to the facts in seconds: the gap is seconds, a count (uses), a tick (landed)
        // or a number of pending answers is not - a pickaxe's uses 1 -> 0 is never "small"
        if (SECONDS.contains(field) && kept instanceof Number a && now instanceof Number b && Double.isFinite(a.doubleValue()) && Double.isFinite(b.doubleValue())
                && small(Math.abs(a.doubleValue() - b.doubleValue()), minGap)) return Kind.SMALL;
        if (kept instanceof PathPrice.Walk a && now instanceof PathPrice.Walk b && small(Math.abs(a.seconds() - b.seconds()), minGap)) return Kind.SMALL;
        if ("seen".equals(field) && kept instanceof List<?> a && now instanceof List<?> b && !added(a, b).isEmpty()) return Kind.NEWS;
        return Kind.OTHER;
    }

    /** The number facts that are walk seconds (the ones a gap in seconds can be held against). */
    static final Set<String> SECONDS = Set.of("estimate", "estimateFrom");

    /** Design 06b B2: the words an ignored POSITION or SMALL change is said with (null: another kind). */
    public static String ignoredWords(Kind k, PlanNodes.Fact f, Object kept, Object now, int[] feetThen, Progress p, double minGap) {
        Progress pr = p == null ? Progress.NONE : p;
        return switch (k) {
            case POSITION -> String.format(java.util.Locale.ROOT, "position: the feet moved %.0f blocks",
                    feetThen == null || pr.feetNow() == null ? Double.NaN : dist(feetThen, pr.feetNow()));
            case SMALL -> String.format(java.util.Locale.ROOT, "small: moved %.1f s, half the smallest gap is %.1f s", delta(kept, now), minGap / 2);
            default -> null;
        };
    }

    private static double delta(Object kept, Object now) {
        if (kept instanceof Number a && now instanceof Number b) return Math.abs(a.doubleValue() - b.doubleValue());
        if (kept instanceof PathPrice.Walk a && now instanceof PathPrice.Walk b) return Math.abs(a.seconds() - b.seconds());
        if (kept instanceof PathPrice.Answer a && now instanceof PathPrice.Answer b && a.walk() != null && b.walk() != null) return Math.abs(a.walk().seconds() - b.walk().seconds());
        return Double.NaN;
    }

    /** A tool's uses went down (wear), both known. */
    static boolean worn(Object kept, Object now) { return kept instanceof Number a && now instanceof Number b && b.intValue() < a.intValue(); }

    /** A price the answer waited for has landed: computing then, priced or estimated now. */
    public static boolean landed(PathPrice.Answer a, PathPrice.Answer b) {
        return a.kind() == PathPrice.Kind.COMPUTING && (b.kind() == PathPrice.Kind.PRICED || b.kind() == PathPrice.Kind.ESTIMATED);
    }

    /** Off Baritone, step 0 (13 addendum 1): a price that was computing is known now, whatever it says - a walk, an estimate or no way there. */
    static boolean settled(PathPrice.Answer a, PathPrice.Answer b) { return a.kind() == PathPrice.Kind.COMPUTING && b.kind() != PathPrice.Kind.COMPUTING; }

    /** A price the answer read is being searched again (the bot moved off the last path; queued): the read price is kept. */
    public static boolean searchedAgain(PathPrice.Answer a, PathPrice.Answer b) {
        return (a.kind() == PathPrice.Kind.PRICED || a.kind() == PathPrice.Kind.ESTIMATED) && b.kind() == PathPrice.Kind.COMPUTING;
    }

    /** A price that was a walk is no walk now (unreachable, none, chunks): never small. */
    static boolean lost(PathPrice.Answer a, PathPrice.Answer b) {
        return a.walk() != null && (b.kind() == PathPrice.Kind.UNREACHABLE || b.kind() == PathPrice.Kind.NONE || b.kind() == PathPrice.Kind.CHUNKS);
    }

    /** Design 06b part 2: a change under half the smallest gap cannot flip the pick; no gap known, or a tie (under 1 s): nothing is small. */
    static boolean small(double delta, double minGap) {
        if (!on("planner.smallChanges")) return false;
        return Double.isFinite(minGap) && minGap >= 1 && delta < minGap / 2;     // structural: 1 s = a tie on the grid's scale
    }

    /** Design 06b B5.2: the items a running step may change - its plan counts' keys and the item the step names (word form). */
    public static Set<String> progressItems(Progress p) {
        Set<String> out = new HashSet<>();
        if (p == null) return out;
        for (String k : p.uses().keySet()) out.add(word(k));
        String named = switch (p.running()) {
            case Step.Collect s -> s.item();
            case Step.ChopTree s -> s.item();
            case Step.MineAt s -> s.family();
            case Step.Mine s -> s.family();
            case Step.Cave s -> s.family();
            case Step.Tunnel s -> s.item();
            case Step.Craft s -> s.item();
            case Step.Smelt s -> s.item();
            case Step.Cook s -> s.item();
            case Step.TakeStation s -> s.item();
            case Step.PlaceNear s -> s.item();
            case Step.TakeNear s -> s.item();
            case Step.Fetch s -> s.item();
            case null, default -> null;
        };
        if (named != null) out.add(word(named));
        return out;
    }

    /** A bag or step word in one form: no namespace, no tag mark ("minecraft:oak_log" and "oak_log" alike). */
    public static String word(String s) {
        if (s == null) return "";
        String w = s.startsWith("#") ? s.substring(1) : s;
        int i = w.indexOf(':');
        return i < 0 ? w : w.substring(i + 1);
    }

    /** A tool any running step may wear (a pickaxe, axe or shovel by the game's tier data, no name read). */
    static boolean isTool(String id) {
        return MiningTiers.toolTier(id, "pickaxe") > 0 || MiningTiers.toolTier(id, "axe") > 0 || MiningTiers.toolTier(id, "shovel") > 0;
    }

    static boolean isStation(String field) {
        return "table".equals(field) || "station".equals(field) || "tableNear".equals(field) || "furnaceNear".equals(field);
    }

    /** A step that places, takes or uses a station: its station facts move with it. */
    static boolean stationStep(Step s) {
        return s instanceof Step.PlaceNear || s instanceof Step.TakeStation || s instanceof Step.ToStation || s instanceof Step.Craft
                || s instanceof Step.Smelt || s instanceof Step.Cook || s instanceof Step.TakeNear;
    }

    /** Where the running step works: its cell, else the feet (null: neither known). */
    static int[] near(Progress p) { return p.cell() != null ? p.cell() : p.feetNow(); }

    /** Every spot added, removed or changed between the two lists is within planner.progressReach of {@code at}. */
    static boolean allNear(List<?> a, List<?> b, int[] at) {
        if (at == null) return false;
        double reach = Tuning.get("planner.progressReach");
        Map<String, Object> x = byCell(a), y = byCell(b);
        boolean any = false;
        Set<String> cells = new HashSet<>(x.keySet());
        cells.addAll(y.keySet());
        for (String c : cells) {
            if (Deep.equal(x.get(c), y.get(c)) && sameSpot(x.get(c), y.get(c))) continue;
            int[] at2 = cellOf(c);
            if (at2 == null || dist(at, at2) > reach) return false;
            any = true;
        }
        return any || !x.keySet().equals(y.keySet());
    }

    private static boolean sameSpot(Object a, Object b) { return a != null && b != null; }

    /** The spots of {@code b} at a cell {@code a} has none at, "x y z". */
    static List<String> added(List<?> a, List<?> b) {
        Map<String, Object> x = byCell(a);
        List<String> out = new ArrayList<>();
        for (String c : byCell(b).keySet()) if (!x.containsKey(c)) out.add(c);
        return out;
    }

    private static Map<String, Object> byCell(List<?> l) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object o : l) {
            if (o instanceof NeedChain.Spot s) out.put(s.x() + " " + s.y() + " " + s.z(), noDist(s));
            else if (o instanceof NeedChain.CaveWay c) out.put(c.x() + " " + c.y() + " " + c.z(), c);
        }
        return out;
    }

    private static Object noDist(NeedChain.Spot s) { return List.of(s.block() == null ? "" : s.block(), s.count()); }

    private static int[] cellOf(String c) {
        String[] p = c.split(" ");
        if (p.length != 3) return null;
        try {
            return new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static double dist(int[] a, int[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean on(String setting) { return Tuning.i(setting) != 0; }

    /** structural: one value's words in a field diff are cut here */
    static final int VALUE_CUT = 40;
    /** structural: a field diff names at most this many fields, then "+N more" */
    static final int FIELDS_MAX = 6;

    /**
     * Design 06b B0: what differs between two values in words - the record components that differ ("explored 0.0 ->
     * 0.12"), for two lists of spots or caves the cells added and removed and the fields of a cell in both, else one
     * "old -> new". Each value cut at {@link #VALUE_CUT} characters, at most {@link #FIELDS_MAX} entries then "+N more".
     */
    public static List<String> fieldDiff(Object kept, Object now) {
        List<String> out = new ArrayList<>();
        if (kept instanceof List<?> a && now instanceof List<?> b && (isPlaces(a) || isPlaces(b))) {
            Map<String, Object> x = cells(a), y = cells(b);
            for (String c : y.keySet()) if (!x.containsKey(c)) out.add("added " + c);
            for (String c : x.keySet()) if (!y.containsKey(c)) out.add("removed " + c);
            for (String c : x.keySet()) if (y.containsKey(c) && !Deep.equal(x.get(c), y.get(c)))
                for (String d : recordDiff(x.get(c), y.get(c))) out.add(c + " " + d);
            if (out.isEmpty()) out.add("order");
        } else if (kept != null && now != null && kept.getClass() == now.getClass() && kept.getClass().isRecord()) {
            out.addAll(recordDiff(kept, now));
        } else out.add(cut(kept) + " -> " + cut(now));
        if (out.size() > FIELDS_MAX) {
            int more = out.size() - FIELDS_MAX;
            out = new ArrayList<>(out.subList(0, FIELDS_MAX));
            out.add("+" + more + " more");
        }
        return out;
    }

    private static boolean isPlaces(List<?> l) {
        for (Object o : l) return o instanceof NeedChain.Spot || o instanceof NeedChain.CaveWay;
        return false;
    }

    private static Map<String, Object> cells(List<?> l) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Object o : l) {
            if (o instanceof NeedChain.Spot s) out.putIfAbsent(s.x() + " " + s.y() + " " + s.z(), o);
            else if (o instanceof NeedChain.CaveWay c) out.putIfAbsent(c.x() + " " + c.y() + " " + c.z(), o);
        }
        return out;
    }

    private static List<String> recordDiff(Object a, Object b) {
        List<String> out = new ArrayList<>();
        if (a == null || b == null || a.getClass() != b.getClass() || !a.getClass().isRecord()) {
            out.add(cut(a) + " -> " + cut(b));
            return out;
        }
        for (var c : a.getClass().getRecordComponents()) {
            try {
                Object x = c.getAccessor().invoke(a), y = c.getAccessor().invoke(b);
                if (!Deep.equal(x, y)) out.add(c.getName() + " " + cut(x) + " -> " + cut(y));
            } catch (ReflectiveOperationException e) {
                io.github.mojolowjo.entropybot.Quiet.warn("FactKinds.fieldDiff: " + c.getName() + " not readable", e);
                out.add(c.getName() + " (not readable)");
            }
        }
        return out;
    }

    static String cut(Object v) {
        String s = v == null ? "null" : v instanceof int[] a ? java.util.Arrays.toString(a) : v instanceof Object[] a ? java.util.Arrays.deepToString(a) : v.toString();
        return s.length() <= VALUE_CUT ? s : s.substring(0, VALUE_CUT) + "...";
    }
}
