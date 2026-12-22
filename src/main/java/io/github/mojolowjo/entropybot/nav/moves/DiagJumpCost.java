package io.github.mojolowjo.entropybot.nav.moves;

import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.cost.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Diagonal jumps (m0j 2026-11-29: "diagonal jumps ... limited to a diagonal length of 2. And up one"): from x y z to
 * (x + 2 dx, z + 2 dz) over the corner cell (x + dx, z + dz), which has no floor (else a plain diagonal step does it),
 * landing level or one up. The 0.6-wide body sweeps the corner cell and the four cells beside the line (x + dx, z),
 * (x, z + dz), (x + 2 dx, z + dz), (x + dx, z + 2 dz): each must be passable from the feet up through the jump's apex
 * (y + 3), as must the start's head room; the landing must hold the feet and be safe to walk into after. Only with
 * parkour on, a sprint, and {@link SearchContext#diagJump}; never placing. Corner to corner the gap is 1.41 blocks, about
 * a straight 1-air jump's distance; it is priced as 3 sprinted cells (2.83 on the diagonal) plus the jump.
 *
 * <p>Pure (JUnit: DiagJumpTest). Loader notes: BlockState, Blocks, StairBlock (common side, Mojang names).
 */
public final class DiagJumpCost implements ActionCosts {
    private DiagJumpCost() {}

    public static void cost(SearchContext c, int x, int y, int z, int dx, int dz, MutableMoveResult res) {
        if (!c.diagJump || !c.allowParkour || !c.canSprint) return;
        if (!c.allowJumpAtBuildLimit && y >= c.minBuildHeight() + c.dimensionHeight()) return;
        int mx = x + dx, mz = z + dz, tx = x + 2 * dx, tz = z + 2 * dz;
        // review: the search checks only the landing's chunk; the side cells can sit in a third chunk at a chunk corner
        if (!c.isLoaded(tx, mz) || !c.isLoaded(mx, tz) || !c.isLoaded(mx, z) || !c.isLoaded(x, mz)) return;
        BlockState midFloor = c.get(mx, y - 1, mz);
        if (BlockRules.canWalkOn(c, mx, y - 1, mz, midFloor)) return;                 // a plain diagonal step does it
        if (c.rules.avoidWalkingInto(midFloor) && midFloor.getFluidState().isEmpty()) return;
        BlockState standingOn = c.get(x, y - 1, z);
        if (!BlockRules.canWalkOn(c, x, y - 1, z, standingOn)) return;
        if (BlockRules.isClimbable(standingOn.getBlock()) || standingOn.getBlock() instanceof StairBlock || BlockRules.isBottomSlab(standingOn)
                || standingOn.getBlock() == Blocks.SOUL_SAND || standingOn.is(Blocks.MAGMA_BLOCK)
                || standingOn.is(Blocks.HONEY_BLOCK)) return;
        if (!standingOn.getFluidState().isEmpty() || !c.get(x, y, z).getFluidState().isEmpty()) return;   // no jump from water
        if (!BlockRules.fullyPassable(c, x, y + 2, z)) return;                          // the start's head room
        int[][] sweep = {{mx, mz}, {mx, z}, {x, mz}, {tx, mz}, {mx, tz}};
        for (int[] s : sweep) {
            for (int dy = 0; dy <= 3; dy++) {                                            // structural: feet to the apex
                if (!BlockRules.fullyPassable(c, s[0], y + dy, s[1])) return;
            }
        }
        if (!BlockRules.fullyPassable(c, tx, y + 3, tz)) return;
        if (!safeAfter(c, tx + dx, y, tz + dz)) return;
        BlockState land = c.get(tx, y - 1, tz);
        if (BlockRules.fullyPassable(c, tx, y, tz) && BlockRules.fullyPassable(c, tx, y + 1, tz) && BlockRules.fullyPassable(c, tx, y + 2, tz)
                && !(land.getBlock() instanceof net.minecraft.world.level.block.FarmBlock) && BlockRules.canWalkOn(c, tx, y - 1, tz, land)) {
            res.x = tx;
            res.y = y;
            res.z = tz;
            res.cost = SPRINT_ONE_BLOCK_COST * 3 + c.jumpPenalty;
            return;
        }
        BlockState step = c.get(tx, y, tz);
        if (c.allowParkourAscend && !(step.getBlock() instanceof net.minecraft.world.level.block.FarmBlock) && BlockRules.canWalkOn(c, tx, y, tz, step)
                && BlockRules.fullyPassable(c, tx, y + 1, tz) && BlockRules.fullyPassable(c, tx, y + 2, tz) && safeAfter(c, tx + dx, y + 1, tz + dz)) {
            res.x = tx;
            res.y = y + 1;
            res.z = tz;
            res.cost = SPRINT_ONE_BLOCK_COST * 3 + JUMP_ONE_BLOCK_COST + c.jumpPenalty;
        }
    }

    /** ParkourCost.checkOvershootSafety: the cells walked into after the landing are not ones to avoid (magma, fire). */
    private static boolean safeAfter(SearchContext c, int x, int y, int z) {
        return !c.rules.avoidWalkingInto(c.bsi.get0(x, y, z)) && !c.rules.avoidWalkingInto(c.bsi.get0(x, y + 1, z));
    }
}
