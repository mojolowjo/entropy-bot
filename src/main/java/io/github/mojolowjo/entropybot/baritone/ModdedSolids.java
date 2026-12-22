package io.github.mojolowjo.entropybot.baritone;

import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Which modded blocks no route may walk through (owner's report 2026-10-03: the bot got stuck against the
 * Mystical Agriculture infusion pedestals). Baritone falls back to {@code isPathfindable(LAND)} for blocks it doesn't
 * know, and a modded block that is solid but slimmer than a full cube (a pedestal: collision 1 high, pathfindable
 * true) then counts as walk-through, so paths run into it. Pure rule; the shape is read once per
 * block state when a table is filled: our nav's {@code nav.rules.BlockRules} (off-baritone 2g) and Baritone's, through
 * {@code mixin.FarmlandMixinPrecomputedData}.
 */
public final class ModdedSolids {
    private ModdedSolids() {}

    /** Collision shapes up to this high (carpets, plates, modded farmland edges) stay walk-through. */
    public static double low() { return Tuning.get("moddedSolids.low"); }

    /** Whether this block state is one of them; its shape is read once per state (the tables keep the answer). */
    public static boolean solid(BlockState state) {
        try {
            Block b = state.getBlock();
            String mod = BuiltInRegistries.BLOCK.getKey(b).getNamespace();
            if (mod.equals("minecraft")) return false;
            boolean opens = b instanceof DoorBlock || b instanceof FenceGateBlock || b instanceof TrapDoorBlock;
            VoxelShape s = state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            return solid(mod, opens, s.isEmpty(), s.isEmpty() ? 0 : s.max(Direction.Axis.Y));
        } catch (RuntimeException e) {
            Quiet.warn("ModdedSolids.solid: a shape that needs a real world, taken as not solid", e);
            return false;
        }
    }

    /**
     * True when Baritone's "yes, walk through" must become "no": the block is from a mod, it isn't a door, gate or
     * trapdoor (those open; Baritone handles them), and its collision shape is real and taller than {@link #LOW}.
     */
    public static boolean solid(String namespace, boolean opens, boolean shapeEmpty, double shapeMaxY) {
        if (namespace == null || namespace.equals("minecraft") || opens || shapeEmpty) return false;
        return shapeMaxY > low();
    }
}
