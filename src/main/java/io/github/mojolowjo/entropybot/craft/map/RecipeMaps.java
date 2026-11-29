package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;
import io.github.mojolowjo.entropybot.craft.RecipeData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The planner's side of the recipe map (brain plan 5b step 3): which of an item's recipes the planner tries. The map
 * does not choose alone (every raw item counts one for now, so "torch from coal" would always beat "torch from charcoal"
 * even with logs at hand and no coal known); it trims: a recipe with a need the map knows cannot be had (a dead end, a
 * loop with no raw way in) is dropped with its reason, the rest are ordered by the map's price for one item given the bag
 * (what the bag holds is taken first) and the cheapest {@code ways} are kept. NeedChain prices those by time as before.
 *
 * <p>An item's recipes are matched to the map's by their shape (kind, count made, each filled cell's items in order),
 * since the planner's recipes ({@link ItemWorth.Recipe}) carry no id. A recipe the map does not hold is kept, last (never
 * silently lost). With no map yet, or the item's branch rebuilding, the answer is null: the old search runs and it is said
 * once ({@link #sayOnce}).
 *
 * <p>Pure (JUnit: MapWaysTest). Loader notes: none; the runtime is set by {@link RecipeMapGame}.
 */
public final class RecipeMaps {
    private static volatile RecipeMapRuntime runtime;
    private static volatile Consumer<String> log = s -> { };
    private static final Set<String> SAID = ConcurrentHashMap.newKeySet();

    private RecipeMaps() {}

    /** The runtime the planner reads (the adapter sets it on the first join; tests set their own). */
    public static void use(RecipeMapRuntime rt, Consumer<String> logTo) {
        runtime = rt;
        log = logTo == null ? s -> { } : logTo;
        SAID.clear();
    }

    public static RecipeMapRuntime runtime() { return runtime; }

    /** Says a line once per key until the next {@link #use}. */
    static void sayOnce(String key, String line) {
        if (SAID.add(key)) log.accept(line);
    }

    private record Ranked(int i, RecipeMap.Pick p, int outCount) {}
    private static RecipeMap.Pick pickOf(Object o) { return ((Ranked) o).p(); }
    private static double outOf(Object o) { return ((Ranked) o).outCount(); }

    /** The planner's answer for one item: the recipes to try (indices into the given list, in order) and what was dropped. */
    public record Trim(List<Integer> keep, List<String> dropped) {}

    /**
     * Which of {@code recipes} (the item's crafting and furnace recipes as the planner has them) to try, or null: use them
     * all (no map yet, the item rebuilding, or the item not in the map). ways: how many to keep at most.
     */
    public static Trim trim(String item, List<ItemWorth.Recipe> recipes, Map<String, Integer> bag, int ways) {
        RecipeMapRuntime rt = runtime;
        if (rt == null) return null;
        String wait = rt.waiting(item);
        if (wait != null) {
            sayOnce("wait:" + wait, wait + ": crafting uses the old recipe search until it is in");
            return null;
        }
        return trim(rt.map(), item, recipes, bag, ways);
    }

    static Trim trim(RecipeMap map, String item, List<ItemWorth.Recipe> recipes, Map<String, Integer> bag, int ways) {
        if (map == null || recipes.isEmpty()) return null;
        Map<String, RecipeData> bySig = new HashMap<>();
        for (RecipeData d : map.recipesFor(item)) bySig.putIfAbsent(sig(d), d);
        List<Ranked> priced = new ArrayList<>();
        List<Integer> unknown = new ArrayList<>(), unpriced = new ArrayList<>();
        List<String> dropped = new ArrayList<>();
        for (int i = 0; i < recipes.size(); i++) {
            ItemWorth.Recipe r = recipes.get(i);
            RecipeData d = bySig.get(sig(r));
            if (d == null) { unknown.add(i); continue; }
            RecipeMap.Pick p = map.cost(d, bag);
            // review 2: a need the map cannot price may still come from a chest, a trade or fishing (not raw in the map):
            // kept, after the priced ways, for the planner to judge; the path guard still ends a real loop
            if (p == null) { unpriced.add(i); continue; }
            priced.add(new Ranked(i, p, Math.max(1, d.outCount())));
        }
        priced.sort(Comparator.comparingDouble((Ranked k) -> k.p().rawSpend() / k.outCount())
                .thenComparingDouble(k -> k.p().steps() / k.outCount()).thenComparingInt(Ranked::i));
        List<Integer> keep = new ArrayList<>();
        int n = Math.max(1, ways);
        Ranked last = null;
        for (Ranked k : priced) {
            // review 2: a way tied with the last one kept stays too (ties are not cut by list order)
            boolean tie = last != null && same(k, last);
            if (keep.size() < n || tie) { keep.add(k.i()); last = k; }
            else dropped.add(k.p().recipe() + ": " + n + " cheaper ways kept");
        }
        keep.addAll(unpriced);
        keep.addAll(unknown);
        return new Trim(keep, dropped);
    }

    private static boolean same(Object a, Object b) {
        RecipeMap.Pick x = pickOf(a), y = pickOf(b);
        double ox = outOf(a), oy = outOf(b);
        double rx = x.rawSpend() / ox, ry = y.rawSpend() / oy, sx = x.steps() / ox, sy = y.steps() / oy;
        return Math.abs(rx - ry) <= MapBuilder.CHECK_EPS * Math.max(1, Math.abs(ry)) && Math.abs(sx - sy) <= MapBuilder.CHECK_EPS * Math.max(1, Math.abs(sy));
    }

    static String sig(RecipeData d) {
        List<List<String>> filled = new ArrayList<>();
        for (List<String> c : d.cells()) if (!c.isEmpty()) filled.add(c);
        return sig(d.type(), d.outCount(), filled);
    }

    static String sig(ItemWorth.Recipe r) {
        return sig(r.kind(), r.outCount(), r.options());
    }

    private static String sig(String kind, int out, List<List<String>> cells) {
        StringBuilder sb = new StringBuilder(kind).append('|').append(out);
        for (List<String> c : cells) sb.append('|').append(String.join(",", c));
        return sb.toString();
    }
}
