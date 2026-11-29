package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.brain.LootBook;
import io.github.mojolowjo.entropybot.aa.brain.TechTree;
import io.github.mojolowjo.entropybot.craft.Crafter;
import io.github.mojolowjo.entropybot.craft.RecipeData;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The raw items the recipe map prices from (brain plan 5b: mined, chopped, dropped), each at one raw item for now:
 * <ul>
 *   <li>an item the recipes use that no recipe makes (cobblestone, logs, string from a modded mob);</li>
 *   <li>a block's drop when the block itself is not made by any recipe (iron_ore -> raw_iron; a placed block that drops
 *   itself, oak_planks or raw_iron_block, is made by a recipe and so is not a source: that would make the breakdown loop
 *   raw);</li>
 *   <li>a mob's drop.</li>
 * </ul>
 * Chest loot and trades are left out (not a way the bot gets things on its own yet).
 *
 * <p>Pure (JUnit: RecipeMapTest). Loader notes: none; the loot sources come from {@link LootBook} (the jars).
 */
public final class RawItems {
    /** Every raw item costs this many raw items (one); a later step may price by time. */
    static final double ONE = 1.0; // structural: the unit the map counts in

    private RawItems() {}

    public static Map<String, Double> of(List<RecipeData> recipes, List<LootBook.Source> loot) {
        Set<String> made = new HashSet<>(), used = new HashSet<>();
        for (RecipeData r : recipes) {
            made.add(r.output());
            for (Crafter.Need n : r.needs()) used.addAll(n.alts());
        }
        Map<String, Double> raw = new HashMap<>();
        for (String u : used) if (!made.contains(u)) raw.put(u, ONE);
        for (LootBook.Source s : loot) {
            if (s.chance() <= 0) continue;
            String item = TechTree.id(s.item());
            switch (s.kind()) {
                case BLOCK -> { if (!made.contains(TechTree.id(s.from()))) raw.put(item, ONE); }
                case MOB -> raw.put(item, ONE);
                default -> { }   // chests and trades: not a way the bot gets things by itself yet
            }
        }
        return raw;
    }
}
