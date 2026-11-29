package io.github.mojolowjo.entropybot.aa.brain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** Brain plan 3 steps 1, 2 and 4: exact hits at once, a ranked shortlist otherwise, a question for anything unclear. */
class ItemMatchTest {
    static ItemMatch.Index ix(String... idNameTags) {
        List<ItemMatch.Item> l = new ArrayList<>();
        for (String s : idNameTags) {
            String[] p = s.split("\\|", -1);
            l.add(new ItemMatch.Item(p[0], p[1], p.length > 2 && !p[2].isEmpty() ? List.of(p[2].split(",")) : List.of()));
        }
        return new ItemMatch.Index(l);
    }

    static final ItemMatch.Index IX = ix("minecraft:copper_ingot|Copper Ingot|c:ingots/copper", "minecraft:raw_copper|Raw Copper|c:raw_materials/copper",
            "minecraft:copper_block|Block of Copper|c:storage_blocks/copper", "create:copper_sheet|Copper Sheet|c:plates/copper",
            "mod_a:gear|Gear|", "mod_b:gear|Gear|", "minecraft:torch|Torch|");

    @Test void anIdOrANameResolvesAtOnce() {
        for (String w : List.of("minecraft:copper_ingot", "copper_ingot", "Copper Ingot", "copper ingots", "some copper ingots", "torches", "create:copper_sheet")) {
            var r = ItemMatch.match(w, IX, 30, 5);
            assertEquals(ItemMatch.Kind.EXACT, r.kind(), w);
            assertNull(r.question(), w);
        }
        assertEquals("minecraft:torch", ItemMatch.match("TORCH", IX, 30, 5).id());
    }

    @Test void oneWordForManyItemsAsksWithTheMaterialFirst() {
        var r = ItemMatch.match("copper", IX, 30, 5);
        assertEquals(ItemMatch.Kind.ASK, r.kind());
        assertEquals(4, r.shortlist().size());
        assertTrue(r.shortlist().indexOf("minecraft:copper_ingot") < r.shortlist().indexOf("create:copper_sheet"), r.shortlist().toString());
        assertTrue(r.question().startsWith("\"copper\": did you mean 1) "), r.question());
        assertTrue(r.question().contains("aa pick <n>"), r.question());
    }

    @Test void twoItemsWithOneNameAskWhichMod() {
        var r = ItemMatch.match("gear", IX, 30, 5);
        assertEquals(ItemMatch.Kind.ASK, r.kind());
        assertEquals(List.of("mod_a:gear", "mod_b:gear"), r.shortlist());
        assertTrue(r.question().contains("mod_a:gear") && r.question().contains("mod_b:gear"), r.question());
    }

    @Test void sameNamedItemsTheRecipesTakeAlikeAreOne() {
        // m0j 2026-11-29: "all copper ingots work no matter from what mod" - when the recipes say so
        List<List<String>> alike = List.of(List.of("mod_a:gear", "mod_b:gear"), List.of("minecraft:torch"), List.of("mod_b:gear", "mod_a:gear", "x:other"));
        var ix = new ItemMatch.Index(List.of(new ItemMatch.Item("mod_a:gear", "Gear", List.of()), new ItemMatch.Item("mod_b:gear", "Gear", List.of())),
                ids -> ItemMatch.alikeInRecipes(ids, alike));
        var r = ItemMatch.match("gear", ix, 30, 5);
        assertEquals(ItemMatch.Kind.EXACT, r.kind());
        assertEquals("mod_a:gear", r.id());
        assertTrue(r.note().contains("every recipe takes them alike"), r.note());
        // one recipe takes only mod_b's gear: the recipes tell them apart, so it asks
        List<List<String>> apart = List.of(List.of("mod_a:gear", "mod_b:gear"), List.of("mod_b:gear"));
        ix = new ItemMatch.Index(List.of(new ItemMatch.Item("mod_a:gear", "Gear", List.of()), new ItemMatch.Item("mod_b:gear", "Gear", List.of())),
                ids -> ItemMatch.alikeInRecipes(ids, apart));
        assertEquals(ItemMatch.Kind.ASK, ItemMatch.match("gear", ix, 30, 5).kind());
        // no recipe names them at all: nothing says they are alike, so it asks
        assertFalse(ItemMatch.alikeInRecipes(List.of("mod_a:gear", "mod_b:gear"), List.of(List.of("minecraft:torch"))));
    }

    @Test void nothingLikeItSaysSo() {
        var r = ItemMatch.match("banana", IX, 30, 5);
        assertEquals(ItemMatch.Kind.NONE, r.kind());
        assertTrue(r.shortlist().isEmpty());
        assertTrue(r.question().contains("banana"));
        assertEquals(ItemMatch.Kind.NONE, ItemMatch.match("  ", IX, 30, 5).kind());
        assertEquals(ItemMatch.Kind.NONE, ItemMatch.match("the some", IX, 30, 5).kind());
    }

    @Test void aTypoOrAWordStartAsksNeverGuesses() {
        var r = ItemMatch.match("coper ingot", IX, 30, 5);
        assertEquals(ItemMatch.Kind.ASK, r.kind());
        assertEquals("minecraft:copper_ingot", r.shortlist().get(0));
        r = ItemMatch.match("torc", IX, 30, 5);
        assertEquals(ItemMatch.Kind.ASK, r.kind());
        assertEquals(List.of("minecraft:torch"), r.shortlist());
    }

    @Test void theShortlistAndTheQuestionAreCapped() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 50; i++) many.add("m:stone_" + i + "|Stone " + i + "|");
        var r = ItemMatch.match("stone", ix(many.toArray(String[]::new)), 30, 5);
        assertEquals(30, r.shortlist().size());
        assertTrue(r.question().contains("5) ") && !r.question().contains("6) "), r.question());
        assertTrue(r.question().contains("(45 more)"), r.question());
    }

    @Test void onlyIndexedItemsComeOut() {
        for (String w : List.of("copper", "gear", "torc", "coper", "ingot", "block")) {
            var r = ItemMatch.match(w, IX, 30, 5);
            for (String id : r.shortlist()) assertTrue(IX.has(id), w + " -> " + id);
        }
    }

    @Test void singularAndTypoRules() {
        for (String[] p : new String[][]{{"berry", "berries"}, {"cookie", "cookies"}, {"torch", "torches"}, {"pickaxe", "pickaxes"},
                {"potato", "potatoes"}, {"glass", "glasses"}, {"bush", "bushes"}, {"ingot", "ingots"}, {"zombie", "zombies"}, {"box", "boxes"}})
            assertEquals(ItemMatch.singular(p[0]), ItemMatch.singular(p[1]), p[0] + " and " + p[1] + " meet");
        assertEquals("glass", ItemMatch.singular("glass"));
        assertNotEquals(ItemMatch.singular("glass"), ItemMatch.singular("gla"));
        assertTrue(ItemMatch.oneEdit("cobblestne", "cobblestone"));
        assertTrue(ItemMatch.oneEdit("aloy", "alloy"));
        assertTrue(ItemMatch.oneEdit("furnace", "furnaec"));
        assertFalse(ItemMatch.oneEdit("furnace", "furnxyz"));
    }

    @Test void thingAsksInsteadOfTakingTheFirstOfTwoNames() {
        Thing.Catalog c = new Thing.Catalog(List.of("mod_a:gear", "mod_b:gear", "minecraft:torch"), List.of(),
                Map.of("mod_a:gear", "gear", "mod_b:gear", "gear", "minecraft:torch", "torch"), Map.of(), Map.of());
        var r = Thing.resolve("gear", c);
        assertNotNull(r.err());
        assertTrue(r.err().contains("Which one?"), r.err());
        assertEquals("minecraft:torch", Thing.resolve("torches", c).ids().get(0));
        assertEquals(Set.of(), Set.copyOf(Thing.resolve("banana", c).ids()));
    }
}
