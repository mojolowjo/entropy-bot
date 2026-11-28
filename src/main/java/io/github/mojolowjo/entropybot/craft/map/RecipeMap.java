package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.Crafter;
import io.github.mojolowjo.entropybot.craft.RecipeData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The bottom-up recipe map (brain plan 5b): every item's cheapest way, priced once from the raw items upward by
 * {@link MapBuilder}, so the planner never searches down at ask time. Immutable; plain data only (no Minecraft types), so
 * it is built on a background thread and handed over in one swap.
 *
 * <p>An item is either priced ({@link #price}: raw cost, craft steps, the recipe and the exact item picked for every
 * ingredient), a named dead end ({@link #deadEnd}: a loop with no raw way in, no source at all, or it needs a dead end), or
 * not in the map (no recipe names it).
 */
public final class RecipeMap {
    /**
     * One item's best way. raw: the raw items it costs per one made; steps: the crafts per one made (the tie-break);
     * recipe: the recipe id, null when the item itself is raw; picks: for each of the recipe's needs (in
     * {@link RecipeData#needs()} order) the alternative it uses ("any planks" becomes oak_planks).
     */
    public record Price(double raw, double steps, String recipe, List<String> picks) {
        public Price {
            picks = picks == null ? List.of() : List.copyOf(picks);
        }

        public boolean isRaw() { return recipe == null; }
    }

    public enum Why { LOOP, NO_SOURCE, NEEDS }

    /**
     * Why an item has no price. LOOP: it is made only through a loop with no raw way in (detail: the loop's items);
     * NO_SOURCE: no recipe makes it and it is not raw; NEEDS: every recipe needs an item that is a dead end (detail: that item).
     */
    public record DeadEnd(Why why, List<String> detail) {
        public DeadEnd {
            detail = List.copyOf(detail);
        }
    }

    final String fingerprint;
    final List<RecipeData> recipes;
    final Map<String, Double> raw;
    final Map<String, Price> prices;
    final Map<String, DeadEnd> deadEnds;
    /** Items whose price kept falling through a loop that makes more than it takes (frozen at the last price; said). */
    final Set<String> multiplying;
    private final Map<String, RecipeData> byId = new HashMap<>();
    private final Map<String, List<RecipeData>> byOutput = new HashMap<>();

    RecipeMap(String fingerprint, List<RecipeData> recipes, Map<String, Double> raw, Map<String, Price> prices,
              Map<String, DeadEnd> deadEnds, Set<String> multiplying) {
        this.fingerprint = fingerprint;
        this.recipes = List.copyOf(recipes);
        this.raw = Map.copyOf(raw);
        this.prices = Map.copyOf(prices);
        this.deadEnds = Map.copyOf(deadEnds);
        this.multiplying = Set.copyOf(multiplying);
        for (RecipeData r : this.recipes) {
            byId.put(r.id(), r);
            byOutput.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(r);
        }
    }

    public String fingerprint() { return fingerprint; }
    public List<RecipeData> recipes() { return recipes; }
    public Map<String, Double> raw() { return raw; }
    public Map<String, Price> prices() { return prices; }
    public Map<String, DeadEnd> deadEnds() { return deadEnds; }
    public Set<String> multiplying() { return multiplying; }

    /** The item's best way, or null (a dead end or not in the map). */
    public Price price(String item) { return prices.get(item); }

    /** Why the item has no price, or null (priced, or not in the map). */
    public DeadEnd deadEnd(String item) { return deadEnds.get(item); }

    public RecipeData recipe(String id) { return byId.get(id); }

    /**
     * A dead end in words, following NEEDS to its root: "a loop with no raw way in (a, b)", "no recipe and no raw source",
     * "needs x: a loop with no raw way in (x, y)". Null when the item is not a dead end.
     */
    public String why(String item) {
        DeadEnd d = deadEnds.get(item);
        if (d == null) return null;
        StringBuilder sb = new StringBuilder();
        Set<String> seen = new HashSet<>();
        String at = item;
        while (d != null && seen.add(at)) {
            switch (d.why()) {
                case LOOP -> { sb.append("a loop with no raw way in (").append(String.join(", ", d.detail())).append(')'); return sb.toString(); }
                case NO_SOURCE -> { sb.append(at.equals(item) ? "" : at + ": ").append("no recipe and no raw source"); return sb.toString(); }
                case NEEDS -> {
                    at = d.detail().get(0);
                    if (sb.isEmpty()) sb.append("needs ").append(at).append(", ");
                    d = deadEnds.get(at);
                }
            }
        }
        return sb.append("a dead end").toString();
    }

    /**
     * Ask time (plan 5b step 3): which way to make one batch of {@code item} given the bag, with no search. Each way (the
     * recipes that make it) is costed with what the bag already holds taken first and the rest at the map's price; the
     * cheapest raw spend wins, then the fewest crafts. Null when the map has no way. The bag is not changed.
     */
    public Pick pick(String item, Map<String, Integer> bag) {
        Pick best = null;
        for (RecipeData r : byOutput.getOrDefault(item, List.of())) {
            Pick p = cost(r, bag);
            if (p != null && (best == null || cheaper(p, best))) best = p;
        }
        return best;
    }

    /** The recipes in the map that make the item, by id. */
    public List<RecipeData> recipesFor(String item) { return byOutput.getOrDefault(item, List.of()); }

    /** One batch of the recipe given the bag (taken first), the rest at the map's price; null when a need has no way. */
    public Pick cost(RecipeData r, Map<String, Integer> bag) {
        Map<String, Integer> left = new HashMap<>(bag);
        double rawSpend = 0, steps = 1;
        List<String> picks = new ArrayList<>();
        for (Crafter.Need n : r.needs()) {
            String chosen = null;
            double cRaw = 0, cSteps = 0;
            int cUse = 0;
            for (String alt : n.alts()) {
                int have = Math.min(left.getOrDefault(alt, 0), n.amount());
                int rest = n.amount() - have;
                Price p = prices.get(alt);
                if (rest > 0 && p == null) continue;
                double ar = rest == 0 ? 0 : rest * p.raw(), as = rest == 0 ? 0 : rest * p.steps();
                if (chosen == null || ar < cRaw - MapBuilder.tol(cRaw) || (Math.abs(ar - cRaw) <= MapBuilder.tol(cRaw) && as < cSteps - MapBuilder.tol(cSteps))) {
                    chosen = alt;
                    cRaw = ar;
                    cSteps = as;
                    cUse = have;
                }
            }
            if (chosen == null) return null;
            if (cUse > 0) left.merge(chosen, -cUse, Integer::sum);
            rawSpend += cRaw;
            steps += cSteps;
            picks.add(chosen);
        }
        return new Pick(r.id(), picks, rawSpend, steps);
    }

    /** Fewer raw items to get, then fewer crafts. */
    static boolean cheaper(Pick a, Pick b) {
        return a.rawSpend < b.rawSpend - MapBuilder.tol(b.rawSpend)
                || (Math.abs(a.rawSpend - b.rawSpend) <= MapBuilder.tol(b.rawSpend) && a.steps < b.steps - MapBuilder.tol(b.steps));
    }

    /** {@link #pick}'s answer: the recipe, the item per need, the raw items still to get and the crafts, for one batch. */
    public record Pick(String recipe, List<String> picks, double rawSpend, double steps) {}
}
