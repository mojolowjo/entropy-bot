package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.judge.FoodOwners;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Judgment step 8: the game side of {@link FoodOwners}. Counts the sides of a cell that meet a fence, a wall or a gate
 * within the scan (the feet's row and the head's), and reads the guard's areas there.
 *
 * <p>Not pure (the game side); the rule is FoodOwners (JUnit: FoodOwnersTest). Loader notes: vanilla Level block states,
 * BlockTags.FENCES / FENCE_GATES / WALLS (a mod's fence carries the same tags).
 */
public final class FoodOwnersLive {
    private FoodOwnersLive() {}

    /** A fence, wall or gate within r on that side (the feet's row or the head's); another solid block at the feet ends the look. */
    private static boolean fenced(Level lv, int x, int y, int z, Direction d, int r) {
        for (int k = 1; k <= r; k++) {
            for (int dy = 0; dy <= 1; dy++) {                       // structural: the feet's row and the head's
                BlockPos c = new BlockPos(x + d.getStepX() * k, y + dy, z + d.getStepZ() * k);
                BlockState s = lv.getBlockState(c);
                if (s.is(BlockTags.FENCES) || s.is(BlockTags.FENCE_GATES) || s.is(BlockTags.WALLS)) return true;
            }
            BlockPos feet = new BlockPos(x + d.getStepX() * k, y, z + d.getStepZ() * k);
            if (!lv.getBlockState(feet).getCollisionShape(lv, feet).isEmpty()) return false;   // a house wall, a hill
        }
        return false;
    }

    /** Null when the animal at the cell may be taken, else why not (logged by the caller). */
    public static String refuse(Level lv, int x, int y, int z) {
        int sides = 0;
        int r = FoodOwners.penScan();
        for (Direction d : Direction.Plane.HORIZONTAL) if (fenced(lv, x, y, z, d, r)) sides++;
        var pol = io.github.mojolowjo.entropybot.Core.INSTANCE.guard == null ? null : io.github.mojolowjo.entropybot.Core.INSTANCE.guard.core.policy();
        String areas = io.github.mojolowjo.entropybot.aa.core.AreaFacts.here(pol, io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv), x, y, z);
        return FoodOwners.refuse(sides, areas);
    }
}
