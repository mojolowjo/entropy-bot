package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * todo 3 (m0j 2026-12-16; game 2026-12-22 03:53: "burn 11 light_gray_banner <- 66 light_gray_wool <- 66 light_gray_dye <-
 * 66 oxeye_daisy <- stand"): the crafting routes of an "any of these items" need that can never be cheaper. Each item of the
 * need is worth a value a piece (for fuel its burn ticks). A recipe that uses up {@code c} pieces of an input which is itself
 * in the need is never cheaper than that input alone when {@code value(input) x c >= value(item) x pieces made}: holding the
 * input serves the need at least as well, and the recipe adds work on top. Wool made into a banner burns no longer
 * than the wool; a pack where the made item burns longer keeps its route.
 *
 * <p>Only the ROUTE goes: the item stays in the need (in the bag, seen as a block, dropped by an animal). An input the craft
 * gives back or only wears (a tool, a bucket) is not used up and cuts nothing. The rule is the recipes and values of the
 * world joined, worked out once per item data version (a join, a reload); no names.
 *
 * <p>Pure (JUnit: RoutePruneTest). Loader notes: none; the data comes through {@link ItemWorth}.
 */
final class RoutePrune {
    /** Why a route is out: each of {@code inputs} (one slot's choices) serves the need itself; {@code perBatch} pieces go in a batch. */
    record Cut(Set<String> inputs, int perBatch, int leastValue) {}

    /** No route cut (the setting off, no data). */
    static final RoutePrune NONE = new RoutePrune(Map.of(), Map.of(), Set.of(), Map.of(), 0);

    private final Map<String, Integer> values;
    private final Map<String, Map<ItemWorth.Recipe, Cut>> cuts;
    /** The items whose every recipe is cut (at least one): never made for this need. */
    private final Set<String> neverMade;
    /** A cut route's input -> what it is made from alone (one kind of ingredient) -> the input's pieces a piece of it gives. */
    private final Map<String, Map<String, Double>> madeFrom;
    /** The recipes looked at. */
    final int looked;

    private RoutePrune(Map<String, Integer> values, Map<String, Map<ItemWorth.Recipe, Cut>> cuts, Set<String> neverMade,
                       Map<String, Map<String, Double>> madeFrom, int looked) {
        this.values = values;
        this.cuts = cuts;
        this.neverMade = neverMade;
        this.madeFrom = madeFrom;
        this.looked = looked;
    }

    /** The rule for one recipe of {@code item}; null: the route stands. {@code usedUp}: false for an input a craft does not use up. */
    static Cut neverCheaper(Map<String, Integer> values, Predicate<String> usedUp, String item, ItemWorth.Recipe r) {
        long made = (long) values.getOrDefault(item, 0) * r.outCount();
        if (made <= 0) return null;
        Map<Set<String>, Integer> slots = new LinkedHashMap<>();
        for (List<String> slot : r.options()) slots.merge(new TreeSet<>(slot), 1, Integer::sum);
        for (var e : slots.entrySet()) {
            int least = Integer.MAX_VALUE;                      // every choice of the slot must serve the need as well
            for (String in : e.getKey()) least = Math.min(least, usedUp.test(in) ? values.getOrDefault(in, 0) : 0);
            if (e.getKey().isEmpty() || least <= 0) continue;
            if ((long) least * e.getValue() >= made) return new Cut(e.getKey(), e.getValue(), least);
        }
        return null;
    }

    /** The cut routes of the need whose items are worth {@code values}. */
    static RoutePrune of(Map<String, Integer> values, Predicate<String> usedUp, Function<String, List<ItemWorth.Recipe>> recipes) {
        Map<String, Map<ItemWorth.Recipe, Cut>> out = new HashMap<>();
        Set<String> never = new HashSet<>();
        Map<String, Map<String, Double>> from = new HashMap<>();
        int n = 0;
        for (String item : values.keySet()) {
            List<ItemWorth.Recipe> rs = recipes.apply(item);
            boolean all = !rs.isEmpty();
            for (ItemWorth.Recipe r : rs) {
                n++;
                Cut k = neverCheaper(values, usedUp, item, r);
                all &= k != null;
                if (k == null) continue;
                out.computeIfAbsent(item, x -> new HashMap<>()).put(r, k);
                for (String in : k.inputs()) from.computeIfAbsent(in, x -> sole(recipes.apply(x)));
            }
            if (all) never.add(item);
        }
        return new RoutePrune(Map.copyOf(values), out, never, from, n);
    }

    Cut cut(String item, ItemWorth.Recipe r) { return cuts.getOrDefault(item, Map.of()).get(r); }

    /** The recipes that take one kind of ingredient: ingredient -> pieces made a piece of it (the best recipe). */
    private static Map<String, Double> sole(List<ItemWorth.Recipe> recipes) {
        Map<String, Double> out = new HashMap<>();
        for (ItemWorth.Recipe r : recipes) {
            Set<Set<String>> slots = new HashSet<>();
            for (List<String> s : r.options()) slots.add(new TreeSet<>(s));
            if (slots.size() == 1) for (String i : slots.iterator().next()) out.merge(i, r.outCount() / (double) r.options().size(), Math::max);
        }
        return out;
    }

    /** Every recipe of the item (at least one) is cut: the item is never made for this need. */
    boolean neverMade(String item) { return neverMade.contains(item); }

    /** What {@code input} (a cut route's) is made from alone: ingredient -> pieces a piece of it gives. */
    Map<String, Double> madeFrom(String input) { return madeFrom.getOrDefault(input, Map.of()); }

    int size() {
        int n = 0;
        for (var m : cuts.values()) n += m.size();
        return n;
    }

    /**
     * The pieces of the input the bag may hold with the route still never cheaper, for {@code lack} pieces of {@code item}:
     * what the route uses past what the input alone needs. The planner asks a burn's whole count anew of ONE kind (the bag's
     * part of a mix does not count), while a recipe takes the bag's part first; with more than this in the bag the route may
     * really ask for less, so it is priced as before.
     */
    long slack(String item, ItemWorth.Recipe r, Cut k, int lack) {
        long batches = (lack + r.outCount() - 1L) / r.outCount();
        long need = ((long) lack * values.getOrDefault(item, 0) + k.leastValue() - 1) / k.leastValue();
        return batches * k.perBatch() - need;
    }

    /** The table and the item data version it is of, read as one (review: two fields could pair an old table with a new version). */
    private record Kept(long version, RoutePrune table) {}
    private static volatile Kept fuel;

    /** The fuel table's cut routes, built once per item data version. */
    static RoutePrune fuel() {
        long v = ItemWorth.version();
        Kept k = fuel;
        if (k != null && k.version() == v) return k.table();
        synchronized (RoutePrune.class) {
            k = fuel;
            if (k != null && k.version() == v) return k.table();
            long t0 = System.nanoTime();
            Map<String, Integer> burn = new HashMap<>();
            for (var e : ItemWorth.fuels().entrySet()) if (e.getValue() > 0) burn.put(e.getKey(), e.getValue());
            RoutePrune p = of(burn, id -> !ItemWorth.damageable(id) && !ItemWorth.keptInCraft(id), RoutePrune::planned);
            if (ItemWorth.version() != v) return p;             // the data moved on meanwhile: not kept under either version
            fuel = new Kept(v, p);
            com.mojang.logging.LogUtils.getLogger().info("[entropybot] aa: fuel routes: {} of {} recipes for {} burning items are never cheaper than burning their own input: not priced ({} ms)",
                    p.size(), p.looked, burn.size(), (System.nanoTime() - t0) / 1_000_000);   // structural: ns per ms
            return p;
        }
    }

    /** The item's recipes the planner can run (the crafting grid, the furnace). */
    static List<ItemWorth.Recipe> planned(String item) {
        List<ItemWorth.Recipe> out = new java.util.ArrayList<>(ItemWorth.recipes(item, ItemWorth.CRAFT));
        out.addAll(ItemWorth.recipes(item, ItemWorth.SMELT));
        return out;
    }
}
