package io.github.mojolowjo.entropybot.aa.brain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** aa-kit: the item worths and what the deposit keeps (recover and stash went with the old brain, m0j 2026-12-16). */
@org.junit.jupiter.api.extension.ExtendWith(io.github.mojolowjo.entropybot.aa.brain.VanillaData.class)
class KitTest {
    @Test
    void worthOfToolsFoodAndLoot() {
        double stonePick = ItemWorth.of("minecraft:stone_pickaxe").value();
        assertEquals(stonePick, Kit.toolValue("minecraft:stone_pickaxe"), 1e-9);
        assertTrue(Kit.toolValue("stone_sword") > 0 && Kit.toolValue("iron_chestplate") > 0);
        assertEquals(0, Kit.toolValue("iron_ore"));
        assertTrue(Kit.foodValue("cooked_beef") > 5);
        assertTrue(Kit.kept("bread") && Kit.kept("torch") && !Kit.kept("raw_iron"));
        assertEquals(Tuning.get("kit.unknown"), Kit.itemValue("raw_iron"), 1e-9);      // raw_iron has no data: the logged prior
    }

    /** A modded pack: nothing here is in any list, the roles come from the item data alone. */
    @Test
    void moddedGearFoodLightBenchAndOreAreHandledByRole() {
        TestData d = TestData.vanilla();
        d.tool("moddium:drill", ItemWorth.Role.PICKAXE, 9, 2, 700).food("moddium:glow_stew", 8, 3).block("moddium:lamp", 0, 15).block("moddium:bench", 2.5, 0)
                .block("moddium:rune_ore", 3, 0).block("moddium:rubble", 0.3, 0);
        d.station.add("moddium:bench");
        d.ore.add("moddium:rune_ore");
        d.stone.add("moddium:rubble");
        d.install();
        assertTrue(Kit.toolValue("moddium:drill") > 0, "a fake tool with speed 9 is gear");
        assertEquals(ItemWorth.of("moddium:drill").value(), Kit.toolValue("moddium:drill"), 1e-9);
        assertTrue(Kit.foodValue("moddium:glow_stew") > 0 && Kit.kept("moddium:glow_stew"));
        assertTrue(Kit.kept("moddium:drill") && Kit.kept("moddium:lamp") && Kit.kept("moddium:bench"), "gear, light and a bench are kept by role");
        assertFalse(Kit.kept("moddium:rune_ore") || Kit.kept("moddium:rubble"));
        assertEquals(0.01 * 3 * Tuning.get("worth.oreK"), Kit.itemValue("moddium:rune_ore"), 1e-9, "a modded ore: the ore tag stands for rarity");
    }

    @Test
    void anItemWithNoDataIsTheLoggedPriorNeverZero() {
        java.util.List<String> said = new java.util.ArrayList<>();
        ItemWorth.logTo(said::add);
        assertEquals(Tuning.get("kit.unknown"), Kit.itemValue("moddium:mystery"));
        Kit.itemValue("moddium:mystery");
        assertEquals(1, said.stream().filter(s -> s.contains("mystery")).count(), "said once");
        ItemWorth.logTo(null);
    }

}
