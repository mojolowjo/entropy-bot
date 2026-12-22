package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.Crafter;
import io.github.mojolowjo.entropybot.craft.RecipeData;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap.DeadEnd;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap.Price;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap.Why;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Builds and patches the {@link RecipeMap} (brain plan 5b, m0j 2026-11-28: the planner must not loop or freeze on a big
 * modpack). Bottom-up, no recursion: the raw items get their cost; a recipe whose every need has a priced alternative gets
 * a price per item made (inputs + one craft step, divided by what it makes); an item keeps its cheapest way (raw cost,
 * then craft steps, then the recipe id, so the answer is the same in any order). A changed price is passed on through the
 * "used in" links with a work list until nothing changes. A loop only adds cost, so it settles on its own; an item made
 * only through a loop never gets a price and becomes a named dead end, never a search.
 *
 * <p><b>Patching</b> (m0j): the changed recipes' outputs and everything downstream of them through "used in" (over the old
 * and the new recipes) are reset to unknown and priced again from their untouched neighbours; nothing upstream can change.
 * Reset, not adjust: inside a loop two items could otherwise keep an old cost through each other. A patch that throws,
 * runs past its work or time limit, or fails its self-check (an item whose price is not its cheapest way) throws
 * {@link Failed}; the caller then builds in full ({@link RecipeMapRuntime}).
 *
 * <p><b>Limits</b> (no freeze): a loop that makes more than it takes (A -> 2 B, B -> A) would lower its price forever; an
 * item improved more than {@link #MAX_IMPROVE} times (a settling loop needs a few) is frozen and listed in {@link RecipeMap#multiplying()} (said in the
 * log). The whole build stops with {@link Failed} past {@link #WORK_PER_RECIPE} recipe checks per recipe.
 *
 * <p>Pure (JUnit: RecipeMapTest, RecipeMapPatchTest). Loader notes: none, plain data; {@link RecipeData} comes from
 * {@code McRecipes} (vanilla RecipeManager), so it is the same on Fabric.
 */
public final class MapBuilder {
    /** Relative tolerance for "the same price" (prices are sums and quotients of doubles). */
    static final double EPS = 1e-9; // structural: float tolerance, not a tuning
    /** An item whose price falls more often than this rides a loop that makes more than it takes: frozen there. */
    static final int MAX_IMPROVE = 256; // structural: a mass-keeping loop settles in a few; 256 halvings is past any real cost
    /** The self-check's and the tests' "same price": looser than {@link #EPS}, since two orders may stop a settling loop at different last digits. */
    static final double CHECK_EPS = 1e-6; // structural: float tolerance, not a tuning
    /** Recipe checks per recipe before a build is called runaway (a normal build needs a few per recipe). */
    static final int WORK_PER_RECIPE = 200; // structural: a safety bound well above the measured ~2-5

    private MapBuilder() {}

    /** A build or patch that could not finish: the reason is said, never silent. */
    public static final class Failed extends RuntimeException {
        public Failed(String why) { super(why); }
    }

    static double tol(double v) { return EPS * Math.abs(v); }   // relative: a price halving through a loop is always seen

    /** Is a cheaper than b (raw, then steps, then the recipe id; raw ways first)? b null: yes. */
    static boolean better(Price a, Price b) {
        if (b == null) return true;
        double t = tol(b.raw());
        if (a.raw() < b.raw() - t) return true;
        if (a.raw() > b.raw() + t) return false;
        double ts = tol(b.steps());
        if (a.steps() < b.steps() - ts) return true;
        if (a.steps() > b.steps() + ts) return false;
        String ra = a.recipe() == null ? "" : a.recipe(), rb = b.recipe() == null ? "" : b.recipe();
        return ra.compareTo(rb) < 0;
    }

    /** Same price within tolerance (raw and steps; the recipe may differ). */
    static boolean same(Price a, Price b) {
        if (a == null || b == null) return a == b;
        return Math.abs(a.raw() - b.raw()) <= tol(b.raw()) && Math.abs(a.steps() - b.steps()) <= tol(b.steps());
    }

    /** Same price within {@link #CHECK_EPS} (the self-check and the patch-equals-full test). */
    static boolean close(Price a, Price b) {
        if (a == null || b == null) return a == b;
        return Math.abs(a.raw() - b.raw()) <= CHECK_EPS * Math.max(Math.abs(a.raw()), Math.abs(b.raw()))
                && Math.abs(a.steps() - b.steps()) <= CHECK_EPS * Math.max(Math.abs(a.steps()), Math.abs(b.steps()));
    }

    /** The recipes indexed once: their merged needs, "used in" and "made by". */
    static final class Graph {
        final List<RecipeData> recipes;
        final List<List<Crafter.Need>> needs = new ArrayList<>();
        final Map<String, List<Integer>> usedIn = new HashMap<>(), madeBy = new HashMap<>();
        final Set<String> items = new HashSet<>();

        Graph(List<RecipeData> recipes) {
            this.recipes = recipes;
            for (int i = 0; i < recipes.size(); i++) {
                RecipeData r = recipes.get(i);
                List<Crafter.Need> ns = r.needs();
                needs.add(ns);
                madeBy.computeIfAbsent(r.output(), k -> new ArrayList<>()).add(i);
                items.add(r.output());
                Set<String> once = new HashSet<>();
                for (Crafter.Need n : ns) for (String a : n.alts()) if (once.add(a)) {
                    usedIn.computeIfAbsent(a, k -> new ArrayList<>()).add(i);
                    items.add(a);
                }
            }
        }

        /** The recipe's price per item made from the current prices, or null when a need has no priced alternative. */
        Price eval(int i, Map<String, Price> prices) {
            RecipeData r = recipes.get(i);
            double raw = 0, steps = 1;
            List<String> picks = new ArrayList<>();
            for (Crafter.Need n : needs.get(i)) {
                Price best = null;
                String pick = null;
                for (String a : n.alts()) {
                    Price p = prices.get(a);
                    if (p != null && (best == null || better(p, best) && !same(p, best))) {   // a tie keeps the first alternative
                        best = p;
                        pick = a;
                    }
                }
                if (best == null) return null;
                raw += n.amount() * best.raw();
                steps += n.amount() * best.steps();
                picks.add(pick);
            }
            return new Price(raw / r.outCount(), steps / r.outCount(), r.id(), picks);
        }
    }

    /** Builds the whole map from the recipes and the raw costs. */
    public static RecipeMap build(List<RecipeData> recipes, Map<String, Double> raw) {
        return build(recipes, raw, MapStore.fingerprint(recipes, raw));
    }

    static RecipeMap build(List<RecipeData> recipes, Map<String, Double> raw, String fingerprint) {
        Graph g = new Graph(recipes);
        Map<String, Price> prices = new HashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        Set<String> queued = new HashSet<>();
        for (String item : new TreeSet<>(raw.keySet())) {
            prices.put(item, new Price(raw.get(item), 0, null, List.of()));
            queue.add(item);
            queued.add(item);
        }
        Set<String> multiplying = new HashSet<>();
        relax(g, prices, queue, queued, multiplying, null, Long.MAX_VALUE);
        return new RecipeMap(fingerprint, recipes, raw, prices, deadEnds(g, prices, raw), multiplying);
    }

    /** The work list: pass each changed price on to the recipes that use it. only: when set, only these outputs may change. */
    private static void relax(Graph g, Map<String, Price> prices, ArrayDeque<String> queue, Set<String> queued,
                              Set<String> multiplying, Set<String> only, long deadline) {
        Map<String, Integer> improved = new HashMap<>();
        long work = 0, limit = (long) WORK_PER_RECIPE * Math.max(1, g.recipes.size()) + 1000;
        while (!queue.isEmpty()) {
            String item = queue.poll();
            queued.remove(item);
            for (int i : g.usedIn.getOrDefault(item, List.of())) {
                if (++work > limit) throw new Failed("runaway: over " + limit + " recipe checks for " + g.recipes.size() + " recipes");
                if ((work & 1023) == 0 && System.nanoTime() > deadline) throw new Failed("ran past its time limit");
                String out = g.recipes.get(i).output();
                if (only != null && !only.contains(out)) continue;
                if (multiplying.contains(out)) continue;
                Price p = g.eval(i, prices);
                if (p == null || !better(p, prices.get(out))) continue;
                boolean real = !same(p, prices.get(out));
                if (real && prices.get(out) != null && improved.merge(out, 1, Integer::sum) > MAX_IMPROVE) {
                    multiplying.add(out);
                    continue;
                }
                prices.put(out, p);
                if (queued.add(out)) queue.add(out);
            }
        }
    }

    /**
     * Patches {@code old} to {@code recipes} and {@code raw} (an item whose raw cost came, went or changed is a changed
     * output too: a new recipe for a raw item takes it off the raw list). Throws {@link Failed} when it throws,
     * runs past {@code timeoutNanos}, or fails its self-check.
     */
    public static Patched patch(RecipeMap old, List<RecipeData> recipes, Map<String, Double> raw, long timeoutNanos) {
        long deadline = System.nanoTime() + timeoutNanos;
        if (!old.multiplying.isEmpty()) throw new Failed("the old map has a loop that makes more than it takes");
        Graph g = new Graph(recipes);
        Set<String> region = reach(old, recipes, raw);
        Map<String, Price> prices = new HashMap<>(old.prices);
        prices.keySet().removeAll(region);
        ArrayDeque<String> queue = new ArrayDeque<>();
        Set<String> queued = new HashSet<>();
        for (String item : new TreeSet<>(region)) {
            Double c = raw.get(item);
            if (c != null) prices.put(item, new Price(c, 0, null, List.of()));
        }
        // every recipe into the region once, from its untouched neighbours; the work list does the rest
        for (String item : new TreeSet<>(region)) {
            for (int i : g.madeBy.getOrDefault(item, List.of())) {
                Price p = g.eval(i, prices);
                if (p != null && better(p, prices.get(item))) prices.put(item, p);
            }
            if (prices.containsKey(item) && queued.add(item)) queue.add(item);
        }
        Set<String> multiplying = new HashSet<>();
        relax(g, prices, queue, queued, multiplying, region, deadline);
        if (!multiplying.isEmpty()) throw new Failed("a loop that makes more than it takes: " + first(multiplying));
        String bad = check(g, prices, raw, region);
        if (bad != null) throw new Failed("self-check: " + bad);
        if (System.nanoTime() > deadline) throw new Failed("ran past its time limit");
        RecipeMap m = new RecipeMap(MapStore.fingerprint(recipes, raw), recipes, raw, prices, deadEnds(g, prices, raw), Set.of());
        return new Patched(m, region);
    }

    /** A patch's result: the new map and the items it priced again. */
    public record Patched(RecipeMap map, Set<String> region) {}

    /**
     * The items a change from {@code old}'s recipes to {@code recipes} can touch: the outputs of every added, removed or
     * changed recipe, every item whose raw cost changed, and everything downstream of them ("used in" over the old and the new recipes).
     */
    public static Set<String> reach(RecipeMap old, List<RecipeData> recipes, Map<String, Double> raw) {
        Map<String, RecipeData> was = new HashMap<>(), now = new HashMap<>();
        for (RecipeData r : old.recipes) was.put(r.id(), r);
        for (RecipeData r : recipes) now.put(r.id(), r);
        Set<String> seeds = new HashSet<>();
        for (var e : was.entrySet()) {
            RecipeData n = now.get(e.getKey());
            if (n == null || !MapStore.line(n).equals(MapStore.line(e.getValue()))) {
                seeds.add(e.getValue().output());
                if (n != null) seeds.add(n.output());
            }
        }
        for (var e : now.entrySet()) if (!was.containsKey(e.getKey())) seeds.add(e.getValue().output());
        for (var e : old.raw.entrySet()) if (!e.getValue().equals(raw.get(e.getKey()))) seeds.add(e.getKey());
        for (String k : raw.keySet()) if (!old.raw.containsKey(k)) seeds.add(k);
        Graph go = new Graph(old.recipes), gn = new Graph(recipes);
        Set<String> region = new HashSet<>(seeds);
        ArrayDeque<String> q = new ArrayDeque<>(seeds);
        while (!q.isEmpty()) {
            String it = q.poll();
            for (Graph gg : List.of(go, gn))
                for (int i : gg.usedIn.getOrDefault(it, List.of())) {
                    String out = gg.recipes.get(i).output();
                    if (region.add(out)) q.add(out);
                }
        }
        return region;
    }

    /** Self-check over the whole map; null when every price is its cheapest way and every dead end has no way. */
    public static String check(RecipeMap m) {
        if (!m.multiplying.isEmpty()) return "a loop that makes more than it takes: " + first(m.multiplying);
        return checkSaved(m);
    }

    /**
     * todo 4: the check of a map read from disk, where a loop that makes more than it takes is no fault: the build froze its
     * items ({@code multiplying}) and the same recipes would only freeze them again. Those items' own prices are not compared
     * (they are no cheapest way), every other item's is.
     */
    static String checkSaved(RecipeMap m) {
        Graph g = new Graph(m.recipes);
        Set<String> all = new HashSet<>(g.items);
        all.addAll(m.raw.keySet());
        all.removeAll(m.multiplying);
        return check(g, new HashMap<>(m.prices), m.raw, all);
    }

    private static String check(Graph g, Map<String, Price> prices, Map<String, Double> raw, Set<String> items) {
        for (String item : items) {
            Price best = raw.containsKey(item) ? new Price(raw.get(item), 0, null, List.of()) : null;
            for (int i : g.madeBy.getOrDefault(item, List.of())) {
                Price p = g.eval(i, prices);
                if (p != null && better(p, best)) best = p;
            }
            Price have = prices.get(item);
            if (best == null && have != null) return item + " has a price but no way";
            if (best != null && have == null) return item + " has a way but no price";
            if (best != null && !close(best, have)) return item + " priced " + have.raw() + "/" + have.steps() + ", its cheapest way is " + best.raw() + "/" + best.steps();
        }
        return null;
    }

    /**
     * The named dead ends: every item in the recipes with no price. LOOP when it sits in a loop of unpriced items (or uses
     * itself), NO_SOURCE when nothing makes it, else NEEDS the first unpriced item of its first recipe. Iterative (Tarjan
     * with its own stack), so a 100-level chain cannot overflow the thread's stack.
     */
    static Map<String, DeadEnd> deadEnds(Graph g, Map<String, Price> prices, Map<String, Double> raw) {
        List<String> dead = new ArrayList<>();
        for (String it : new TreeSet<>(g.items)) if (!prices.containsKey(it)) dead.add(it);
        Map<String, List<String>> edges = new HashMap<>();
        for (String it : dead) {
            List<String> l = new ArrayList<>();
            Set<String> once = new HashSet<>();
            for (int i : g.madeBy.getOrDefault(it, List.of()))
                for (Crafter.Need n : g.needs.get(i)) {
                    boolean priced = false;
                    for (String a : n.alts()) if (prices.containsKey(a)) { priced = true; break; }
                    if (!priced) for (String a : n.alts()) if (once.add(a)) l.add(a);
                }
            edges.put(it, l);
        }
        Map<String, Integer> comp = sccs(dead, edges);
        Map<Integer, List<String>> members = new HashMap<>();
        for (String it : dead) members.computeIfAbsent(comp.get(it), k -> new ArrayList<>()).add(it);
        Map<Integer, List<String>> named = new HashMap<>();      // a loop's first six items, sorted once per loop
        for (var e : members.entrySet()) {
            List<String> d = new ArrayList<>(new TreeSet<>(e.getValue()));
            named.put(e.getKey(), List.copyOf(d.size() > 6 ? d.subList(0, 6) : d));
        }
        Map<String, DeadEnd> out = new HashMap<>();
        for (String it : dead) {
            List<String> mine = members.get(comp.get(it));
            boolean self = edges.get(it).contains(it);
            if (mine.size() > 1 || self) {
                out.put(it, new DeadEnd(Why.LOOP, named.get(comp.get(it))));
            } else if (!g.madeBy.containsKey(it)) {
                out.put(it, new DeadEnd(Why.NO_SOURCE, List.of()));
            } else {
                List<String> e = edges.get(it);
                out.put(it, new DeadEnd(Why.NEEDS, List.of(e.isEmpty() ? "?" : e.get(0))));
            }
        }
        return out;
    }

    /** Tarjan's strongly connected components, iterative. Returns the component number per node. */
    private static Map<String, Integer> sccs(List<String> nodes, Map<String, List<String>> edges) {
        Map<String, Integer> index = new HashMap<>(), low = new HashMap<>(), comp = new HashMap<>();
        ArrayDeque<String> stack = new ArrayDeque<>();
        Set<String> onStack = new HashSet<>();
        int[] counter = {0};
        int compN = 0;
        for (String start : nodes) {
            if (index.containsKey(start)) continue;
            ArrayDeque<Object[]> call = new ArrayDeque<>();   // {node, next edge index}
            index.put(start, counter[0]);
            low.put(start, counter[0]++);
            stack.push(start);
            onStack.add(start);
            call.push(new Object[]{start, 0});
            while (!call.isEmpty()) {
                Object[] fr = call.peek();
                String v = (String) fr[0];
                List<String> es = edges.getOrDefault(v, List.of());
                int ei = (Integer) fr[1];
                if (ei < es.size()) {
                    fr[1] = ei + 1;
                    String w = es.get(ei);
                    if (!edges.containsKey(w)) continue;          // a priced item: not in the dead graph
                    if (!index.containsKey(w)) {
                        index.put(w, counter[0]);
                        low.put(w, counter[0]++);
                        stack.push(w);
                        onStack.add(w);
                        call.push(new Object[]{w, 0});
                    } else if (onStack.contains(w)) {
                        low.put(v, Math.min(low.get(v), index.get(w)));
                    }
                } else {
                    call.pop();
                    if (!call.isEmpty()) {
                        String parent = (String) call.peek()[0];
                        low.put(parent, Math.min(low.get(parent), low.get(v)));
                    }
                    if (low.get(v).equals(index.get(v))) {
                        String w;
                        do {
                            w = stack.pop();
                            onStack.remove(w);
                            comp.put(w, compN);
                        } while (!w.equals(v));
                        compN++;
                    }
                }
            }
        }
        return comp;
    }

    private static String first(Set<String> s) {
        return new TreeSet<>(s).first();
    }
}
