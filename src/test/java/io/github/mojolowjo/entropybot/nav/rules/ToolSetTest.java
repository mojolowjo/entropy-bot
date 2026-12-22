package io.github.mojolowjo.entropybot.nav.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleBiFunction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** nav step 4: our ToolSet reads a hotbar snapshot; its maths equal the fork's (its photo), its choices are Baritone's. */
public class ToolSetTest {

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    /** The items asked: every 7th of the registry (tools are spread through it) and every pickaxe, shovel and axe tier. */
    static List<Item> items() {
        List<Item> all = new ArrayList<>(), out = new ArrayList<>();
        BuiltInRegistries.ITEM.forEach(all::add);
        for (int i = 0; i < all.size(); i += 7) out.add(all.get(i));
        out.addAll(List.of(Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.IRON_PICKAXE, Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE,
                Items.IRON_SHOVEL, Items.IRON_AXE, Items.SHEARS, Items.IRON_HOE, Items.IRON_SWORD));
        return out;
    }

    public static ForkPhoto.Names names() {
        List<Item> items = items();
        return new ForkPhoto.Names(i -> "with " + items.get(i));
    }

    /** Every item's speed on every block, a row per block. */
    public static void ask(ToDoubleBiFunction<ItemStack, BlockState> speed, ForkPhoto.Rows out) throws Exception {
        List<Item> items = items();
        for (Block b : BuiltInRegistries.BLOCK) {
            List<String> answers = new ArrayList<>(items.size());
            for (Item it : items) answers.add("" + speed.applyAsDouble(new ItemStack(it), b.defaultBlockState()));
            out.row(BuiltInRegistries.BLOCK.getKey(b).toString(), answers);
        }
    }

    @Test
    void speedEqualsTheForkForEveryItemOnEveryBlock() throws Exception {
        ForkPhoto.Seen seen = ForkPhoto.compare("tool-speeds", names(), out -> ask(ToolSet::calculateSpeedVsBlock, out));
        assertTrue(seen.answers() > 10_000, "compared " + seen);
    }

    // JUnit has the registries but no tag data, so a tool's speed on a block (a tag rule in 1.21) is not known here:
    // these cases check the hotbar reading and the settings, not which tool fits which block (the game does that).
    @Test
    void readsTheSnapshotAndTheSettings() {
        NavConfig.Breaking d = NavConfig.defaults().breaking();
        BodySnapshot bar = new BodySnapshot(BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.STICK)).hotbar(),
                1, -1, -1, 0, 1f, 20, false, true, false);
        NavConfig.Breaking noAutoTool = new NavConfig.Breaking(d.allowBreak(), d.allowBreakAnyway(), d.blockBreakAdditionalPenalty(), d.blocksToDisallowBreaking(),
                d.blocksToAvoidBreaking(), d.avoidBreakingMultiplier(), d.allowBreakNextToWater(), d.allowBreakNextToLava(), d.avoidUpdatingFallingBlocks(),
                d.considerPotionEffects(), d.useSwordToMine(), d.itemSaver(), d.itemSaverThreshold(), false, d.assumeExternalAutoTool(), d.preferSilkTouch());
        assertEquals(1, new ToolSet(bar, noAutoTool).getBestSlot(Blocks.STONE, false, true), "autoTool off: the search prices the held item");
        ItemStack worn = new ItemStack(Items.IRON_PICKAXE);
        worn.setDamageValue(worn.getMaxDamage() - 3);
        NavConfig.Breaking saver = new NavConfig.Breaking(d.allowBreak(), d.allowBreakAnyway(), d.blockBreakAdditionalPenalty(), d.blocksToDisallowBreaking(),
                d.blocksToAvoidBreaking(), d.avoidBreakingMultiplier(), d.allowBreakNextToWater(), d.allowBreakNextToLava(), d.avoidUpdatingFallingBlocks(),
                d.considerPotionEffects(), d.useSwordToMine(), true, d.itemSaverThreshold(), true, d.assumeExternalAutoTool(), d.preferSilkTouch());
        ToolSet t = new ToolSet(new BodySnapshot(BodySnapshot.holding(worn).hotbar(), 0, -1, -1, 0, 1f, 20, false, true, false), saver);
        assertTrue(t.getBestSlot(Blocks.STONE, false) != 0, "itemSaver: a tool 3 uses from breaking is not used");
        double stone = t.getStrVsBlock(Blocks.STONE.defaultBlockState());
        assertEquals(ToolSet.calculateSpeedVsBlock(ItemStack.EMPTY, Blocks.STONE.defaultBlockState()), stone, 1e-12);
    }

    @Test
    void hasteAndFatigueScaleAsBaritone() {
        NavConfig.Breaking cfg = NavConfig.defaults().breaking();
        BodySnapshot plain = BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE));
        BodySnapshot haste2 = new BodySnapshot(plain.hotbar(), 0, 1, -1, 0, 1f, 20, false, true, false);
        BodySnapshot fatigue3 = new BodySnapshot(plain.hotbar(), 0, -1, 2, 0, 1f, 20, false, true, false);
        BlockState stone = Blocks.STONE.defaultBlockState();
        double base = new ToolSet(plain, cfg).getStrVsBlock(stone);
        assertEquals(base * 1.4, new ToolSet(haste2, cfg).getStrVsBlock(stone), 1e-12);
        assertEquals(base * 0.0027, new ToolSet(fatigue3, cfg).getStrVsBlock(stone), 1e-12);
    }

    @Test
    void avoidedBlocksCostTheMultiplier() {
        NavConfig.Breaking cfg = NavConfig.defaults().breaking();
        ToolSet t = new ToolSet(BodySnapshot.holding(new ItemStack(Items.IRON_AXE)), cfg);
        double plank = ToolSet.calculateSpeedVsBlock(new ItemStack(Items.IRON_AXE), Blocks.CRAFTING_TABLE.defaultBlockState());
        assertEquals(plank * cfg.avoidBreakingMultiplier(), t.getStrVsBlock(Blocks.CRAFTING_TABLE.defaultBlockState()), 1e-12);
    }
}
