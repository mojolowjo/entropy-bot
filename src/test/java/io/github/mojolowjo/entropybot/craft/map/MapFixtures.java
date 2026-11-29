package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Recipe lists for the map tests: a tiny builder and the random mass-keeping graphs. */
final class MapFixtures {
    final List<RecipeData> recipes = new ArrayList<>();
    final Map<String, Double> raw = new HashMap<>();

    MapFixtures raw(String... items) {
        for (String i : items) raw.put(i, 1.0);
        return this;
    }

    /** A shapeless recipe: "2 x" style counts as repeated cells; each arg is an item, or "a/b/c" for alternatives. */
    MapFixtures r(String id, String out, int n, Object... ins) {
        recipes.add(shapeless(id, out, n, ins));
        return this;
    }

    static RecipeData shapeless(String id, String out, int n, Object... ins) {
        List<List<String>> cells = new ArrayList<>();
        int times = 1;
        for (Object o : ins) {
            if (o instanceof Integer k) { times = k; continue; }
            List<String> alts = List.of(((String) o).split("/"));
            for (int t = 0; t < times; t++) cells.add(alts);
            times = 1;
        }
        return RecipeData.shapeless(id, out, n, cells);
    }

    RecipeMap build() {
        return MapBuilder.build(recipes, raw);
    }

    /**
     * A random graph that keeps mass: every item has a mass (raw 1..3, made 1..20); a recipe's inputs weigh at least what it
     * makes, so no loop makes more than it takes. Loops of every size come in by chance (one input in five from any item), and a few
     * breakdowns (one item into several) on purpose.
     */
    static MapFixtures random(long seed, int items, int rawItems, int recipeCount) {
        Random rnd = new Random(seed);
        MapFixtures f = new MapFixtures();
        int[] mass = new int[items];
        for (int i = 0; i < items; i++) mass[i] = i < rawItems ? 1 + rnd.nextInt(3) : 1 + rnd.nextInt(20);
        for (int i = 0; i < rawItems; i++) f.raw.put("i" + i, (double) mass[i]);
        for (int k = 0; k < recipeCount; k++) f.recipes.add(randomRecipe(rnd, "r" + seed + "_" + k, items, rawItems, mass));
        return f;
    }

    /** Mostly a lower item (so most items have a raw way in), one in five any item (the loops). */
    private static int pickInput(Random rnd, int out, int items) {
        return rnd.nextInt(5) == 0 ? rnd.nextInt(items) : rnd.nextInt(out);
    }

    static RecipeData randomRecipe(Random rnd, String id, int items, int rawItems, int[] mass) {
        int out = rawItems + rnd.nextInt(items - rawItems);
        if (rnd.nextInt(10) == 0) {          // a breakdown: one heavier item into several
            int[] ns = {2, 4, 9};
            int n = ns[rnd.nextInt(ns.length)];
            int src;
            int tries = 0;
            do { src = rnd.nextInt(items); } while (mass[src] < n * mass[out] && ++tries < 50);
            if (mass[src] >= n * mass[out]) return shapeless(id, "i" + out, n, "i" + src);
        }
        List<Object> ins = new ArrayList<>();
        int total = 0;
        while (total < mass[out] || ins.isEmpty()) {
            int a = pickInput(rnd, out, items);
            String cell = "i" + a;
            int w = mass[a];
            if (rnd.nextInt(6) == 0) {            // an "any of" cell: every alternative must weigh enough
                int b = pickInput(rnd, out, items);
                cell += "/i" + b;
                w = Math.min(w, mass[b]);
            }
            ins.add(cell);
            total += w;
        }
        return shapeless(id, "i" + out, 1, ins.toArray());
    }
}
