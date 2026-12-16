package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Judgment step 6c (m0j 2026-12-16, stress-test decision 3): "If it cant complete the order, and the reason is from not
 * finding iron, then any order that has iron involed for specifically crafting should be skipped and put in notes to tell
 * me later. ... If there is a order for getting iron, that stays, since it is not using it in a recipe."
 *
 * <ul>
 * <li>{@link #of}: the material an order stopped on for want of a source, read from its stop reason (the planner's own
 *     words: an explore step "until X" it stopped at, "no known source for X", "no source of X"); null for any other stop
 *     (a path, a tool, the owner).</li>
 * <li>{@link #craftsWith}: whether the item's best way (the recipe map's picks, the same way the planner takes) has a
 *     crafting recipe with an input made from the material. A smelt or other non-crafting step on the way is followed but
 *     is no use by itself: "get iron" (an ingot smelted from raw iron) stays; a bucket (crafted from ingots) goes.</li>
 * </ul>
 * The material is a set: the item or tag the order stopped on, its tag's members and what those blocks drop (the
 * adapter fills it from the loot data and the tags: no names here).
 *
 * <p>Pure (JUnit: MissingMaterialTest). Loader notes: none (the adapter reads the loot book and the client's tags).
 */
public final class MissingMaterial {
    private MissingMaterial() {}

    private static final Pattern UNTIL = Pattern.compile("\\(explore \\d+ until (\\S+?)[)\\s]");
    private static final Pattern NO_SOURCE = Pattern.compile("no (?:known )?source (?:for|of) ([^)\\s,;]+)");
    private static final int MAX_DEPTH = 64;    // structural: a guard; the map's best ways never loop

    /** The material the stop names, or null when the stop is not for want of a source. */
    public static String of(String stopped) {
        if (stopped == null) return null;
        Matcher m = UNTIL.matcher(stopped);
        if (m.find()) return m.group(1);
        m = NO_SOURCE.matcher(stopped);
        return m.find() ? m.group(1).replaceAll("[:.]$", "") : null;
    }

    /** Whether the item is crafted (somewhere on its best way) with an input made from the material. */
    public static boolean craftsWith(RecipeMap map, String item, Set<String> material) {
        return walk(map, item, material, false, new HashSet<>(), 0);
    }

    /** {@code inCraft}: the item is an input of a crafting recipe above it, so reaching the material counts. */
    private static boolean walk(RecipeMap map, String item, Set<String> material, boolean inCraft, Set<String> seen, int depth) {
        if (inCraft && material.contains(item)) return true;
        if (depth > MAX_DEPTH || !seen.add(item + "|" + inCraft)) return false;
        RecipeMap.Price p = map.price(item);
        if (p == null || p.isRaw()) return false;
        RecipeData r = map.recipe(p.recipe());
        boolean crafts = inCraft || r != null && RecipeData.CRAFTING.equals(r.type());
        for (String in : p.picks()) if (walk(map, in, material, crafts, seen, depth + 1)) return true;
        return false;
    }
}
