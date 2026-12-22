package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.engine.RunThrowaway;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * Which blocks our nav may place (off-baritone step 1e): a full block that is cheap filler by the item data
 * ({@code AaEscape.pillarBlock}, the set Baritone's walks place from) and that the order's reserves can spare
 * ({@code RunThrowaway.spare}). Before, any full block went, the biggest stack first: a climb could have placed the planks for
 * the table. The one reader for the search (has it a block), the plug, the hand and the moves.
 * Pure part: {@link #of} (JUnit: SpareBlocksTest). Loader notes: vanilla Inventory, BuiltInRegistries.ITEM.
 */
final class SpareBlocks {
    private SpareBlocks() {}

    /** How many of a stack of {@code n} may be placed: {@code spare} of its item over the reserves, under 0 when that is not known (all of it). */
    static int of(boolean full, boolean filler, int spare, int n) {
        return !full || !filler ? 0 : spare < 0 ? n : Math.min(n, spare);
    }

    static int count(ItemStack s) {
        if (!DriveLive.fullBlock(s)) return 0;
        String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
        return of(true, io.github.mojolowjo.entropybot.aa.AaEscape.pillarBlock(id), RunThrowaway.spare(s.getItem()), s.getCount());
    }

    /** Any block to place in the bag. */
    static boolean any(Player p) {
        for (int i = 0; i < 36; i++) {                                       // structural: the player inventory's 36 slots
            if (count(p.getInventory().getItem(i)) > 0) return true;
        }
        return false;
    }

    /** "no spare block to place (cobblestone 12 kept for furnace 1)"; "(the bag has no full block)" when there is none at all. */
    static String none(Player p) {
        java.util.Set<String> kept = new java.util.LinkedHashSet<>();
        for (int i = 0; i < 36; i++) {                                       // structural: the player inventory's 36 slots
            ItemStack s = p.getInventory().getItem(i);
            if (DriveLive.fullBlock(s) && count(s) == 0) kept.add(BuiltInRegistries.ITEM.getKey(s.getItem()).getPath() + " " + s.getCount());
        }
        return "no spare block to place (" + (kept.isEmpty() ? "the bag has no full block" : String.join(", ", kept) + " kept: " + RunThrowaway.reservedLine()) + ")";
    }
}
