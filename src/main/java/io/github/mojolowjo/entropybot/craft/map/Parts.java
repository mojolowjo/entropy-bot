package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Brain plan 6 step 1, the "ingredients for X" order (m0j 2026-11-28: {@code aa want parts furnace}): the inputs of one
 * recipe for {@code item}, so the bot gathers them instead of making the item. Plain data only (no Minecraft types).
 *
 * <ul>
 *   <li>The recipe: {@link RecipeMap#cost} of each way with the bag; the cheapest wins. Two or more tied ways (different
 *       inputs) is a question, never a guess (m0j: ask back): {@link Answer#ways} lists them for {@code aa pick <n>}.</li>
 *   <li>Counts: batches = ceil(n / what one craft makes); each input times the batches.</li>
 *   <li>Furnace recipes add their fuel (m0j: "also inputs"): one coal per {@link #SMELTS_PER_FUEL} smelts, charcoal when
 *       the bag holds more charcoal than coal.</li>
 *   <li>One level by default (each input is then a normal want: the planner makes intermediates as it always does);
 *       {@code raw} follows the map's best way of each input down to raw items, taking intermediates the bag already
 *       holds first. Raw items themselves are not taken from the bag here: their want counts the bag ("hold n").</li>
 * </ul>
 * Item ids are full ids ("minecraft:furnace"), the bag too.
 */
public final class Parts {
    public static final int SMELTS_PER_FUEL = 8;          // structural: a coal burns 8 smelts in a furnace
    public static final String COAL = "minecraft:coal", CHARCOAL = "minecraft:charcoal";
    private static final int MAX_DEPTH = 64;              // structural: a guard; the map's best ways never loop

    private Parts() {}

    /** One way to make the item: the recipe, the exact input per need, and its cost for one batch with the bag. */
    public record Way(RecipeData recipe, RecipeMap.Pick pick) {
        /** "8 cobblestone" style list of one batch's inputs. */
        public String inputs() {
            StringBuilder sb = new StringBuilder();
            var needs = recipe.needs();
            for (int i = 0; i < needs.size(); i++)
                sb.append(i == 0 ? "" : ", ").append(needs.get(i).amount()).append(' ').append(shortId(pick.picks().get(i)));
            return sb.toString();
        }
    }

    /**
     * The answer: {@code err} (said, nothing to do), or {@code ways} (two or more tied: ask which), or {@code wants} (item
     * to count, in recipe order) with {@code text} saying what was chosen.
     */
    public record Answer(String err, List<Way> ways, LinkedHashMap<String, Integer> wants, String text) {
        static Answer err(String e) { return new Answer(e, List.of(), new LinkedHashMap<>(), null); }
        public boolean asks() { return err == null && ways.size() > 1; }
    }

    /** The ways that tie for cheapest with the bag (different inputs only; the map's tolerance), cheapest first. */
    public static List<Way> bestWays(RecipeMap map, String item, Map<String, Integer> bag) {
        List<Way> all = new ArrayList<>();
        for (RecipeData r : map.recipesFor(item)) {
            RecipeMap.Pick p = map.cost(r, bag);
            if (p != null) all.add(new Way(r, p));
        }
        Way best = null;
        for (Way w : all) if (best == null || RecipeMap.cheaper(w.pick(), best.pick())) best = w;
        List<Way> out = new ArrayList<>();
        if (best == null) return out;
        Set<String> sigs = new HashSet<>();
        for (Way w : all) {
            if (RecipeMap.cheaper(best.pick(), w.pick())) continue;           // dearer than the best: out
            if (sigs.add(sig(w))) out.add(w);
        }
        return out;
    }

    /** Two recipes with the same inputs and the same output count are one way to the owner. */
    private static String sig(Way w) {
        Map<String, Integer> m = new java.util.TreeMap<>();
        var needs = w.recipe().needs();
        for (int i = 0; i < needs.size(); i++) m.merge(w.pick().picks().get(i), needs.get(i).amount(), Integer::sum);
        return w.recipe().type() + "|" + w.recipe().outCount() + "|" + m;
    }

    /**
     * The parts for {@code n} of {@code item}. {@code choice}: the way the owner picked (1-based, from a question's
     * {@link Answer#ways}), 0 for none yet.
     */
    public static Answer of(RecipeMap map, String item, int n, Map<String, Integer> bag, boolean raw, int choice) {
        if (n < 1) n = 1;
        String s = shortId(item);
        if (map.recipesFor(item).isEmpty()) {
            String why = map.why(item);
            return Answer.err(why != null ? s + ": " + why : s + " has no recipe: aa want " + s + " gets it");
        }
        List<Way> ways = bestWays(map, item, bag);
        if (ways.isEmpty()) {
            String why = map.why(item);
            return Answer.err(s + ": no recipe I can price" + (why == null ? "" : " (" + why + ")"));
        }
        Way way;
        if (choice > 0) {
            if (choice > ways.size()) return Answer.err("pick 1.." + ways.size());
            way = ways.get(choice - 1);
        } else if (ways.size() > 1) {
            return new Answer(null, ways, new LinkedHashMap<>(), s + ": " + ways.size() + " ways cost the same - which one? " + waysText(ways) + " (aa pick <n>)");
        } else way = ways.get(0);

        RecipeData r = way.recipe();
        int batches = (n + r.outCount() - 1) / r.outCount();
        LinkedHashMap<String, Integer> wants = new LinkedHashMap<>();
        int[] smelts = {0};
        Map<String, Integer> left = new HashMap<>(bag);
        var needs = r.needs();
        if (furnace(r)) smelts[0] += batches;
        for (int i = 0; i < needs.size(); i++) {
            String in = way.pick().picks().get(i);
            int amount = needs.get(i).amount() * batches;
            if (raw) down(map, in, amount, left, wants, smelts, 0, new LinkedHashSet<>());
            else wants.merge(in, amount, Integer::sum);
        }
        String fuel = fuel(bag);
        int fuelN = (smelts[0] + SMELTS_PER_FUEL - 1) / SMELTS_PER_FUEL;
        if (fuelN > 0) wants.merge(fuel, fuelN, Integer::sum);

        StringBuilder t = new StringBuilder("parts for ").append(n).append(' ').append(s)
                .append(" (").append(batches).append(batches == 1 ? " craft" : " crafts")
                .append(r.outCount() > 1 ? " of " + r.outCount() : "").append(", ").append(r.id())
                .append(raw ? ", raw items" : "").append("): ").append(wantsText(wants));
        if (fuelN > 0) t.append(" (").append(fuelN).append(' ').append(shortId(fuel)).append(" for ").append(smelts[0]).append(smelts[0] == 1 ? " smelt)" : " smelts)");
        if (batches * r.outCount() > n) t.append(" - makes ").append(batches * r.outCount());
        return new Answer(null, List.of(way), wants, t.toString());
    }

    /** -raw: {@code count} of {@code item} down the map's best ways to raw items; intermediates the bag holds are taken first. */
    private static void down(RecipeMap map, String item, int count, Map<String, Integer> left, Map<String, Integer> wants,
                             int[] smelts, int depth, Set<String> path) {
        RecipeMap.Price p = map.price(item);
        if (p == null || p.isRaw() || depth >= MAX_DEPTH || path.contains(item)) {
            wants.merge(item, count, Integer::sum);
            return;
        }
        int have = Math.min(left.getOrDefault(item, 0), count);
        if (have > 0) left.merge(item, -have, Integer::sum);
        count -= have;
        if (count <= 0) return;
        RecipeData r = map.recipe(p.recipe());
        if (r == null) {
            wants.merge(item, count, Integer::sum);
            return;
        }
        int batches = (count + r.outCount() - 1) / r.outCount();
        if (furnace(r)) smelts[0] += batches;
        path.add(item);
        var needs = r.needs();
        for (int i = 0; i < needs.size(); i++)
            down(map, p.picks().get(i), needs.get(i).amount() * batches, left, wants, smelts, depth + 1, path);
        path.remove(item);
    }

    /**
     * A furnace recipe (it burns fuel). The map holds only crafting and furnace recipes (RecipeMapGame), so the recipe's
     * own type says it; blasting, smoking and machine types come with plan 5c and their station's own data.
     */
    static boolean furnace(RecipeData r) {
        return RecipeData.SMELTING.equals(r.type());
    }

    /** Coal, or charcoal when the bag holds more charcoal. */
    static String fuel(Map<String, Integer> bag) {
        return bag.getOrDefault(CHARCOAL, 0) > bag.getOrDefault(COAL, 0) ? CHARCOAL : COAL;
    }

    public static String waysText(List<Way> ways) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ways.size(); i++)
            sb.append(i == 0 ? "" : "; ").append(i + 1).append(") ").append(ways.get(i).inputs())
                    .append(furnace(ways.get(i).recipe()) ? " (furnace)" : ways.get(i).recipe().crafting() ? "" : " (" + ways.get(i).recipe().type() + ")");
        return sb.toString();
    }

    public static String wantsText(Map<String, Integer> wants) {
        StringBuilder sb = new StringBuilder();
        for (var e : wants.entrySet()) sb.append(sb.isEmpty() ? "" : ", ").append(shortId(e.getKey())).append(' ').append(e.getValue());
        return sb.toString();
    }

    static String shortId(String id) { return id.startsWith("minecraft:") ? id.substring(10) : id; }
}
