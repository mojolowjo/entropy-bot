package io.github.mojolowjo.entropybot.nav.search.goals;

import net.minecraft.core.BlockPos;

/**
 * Off-baritone step 4: stand by a block to break it: {@link GoalGetToBlock} without its own cell, and without the cell on top
 * of it when the floor under it would not hold the bot once it is gone.
 *
 * <p>Pure (JUnit: TakePlanTest). Loader notes: BlockPos (common side, Mojang names).
 */
public final class GoalBesideBlock extends GoalGetToBlock {
    private final boolean onTop;

    public GoalBesideBlock(BlockPos pos, boolean onTop) {
        super(pos);
        this.onTop = onTop;
    }

    @Override public boolean isInGoal(int x, int y, int z) {
        BlockPos b = getGoalPos();
        if (x == b.getX() && z == b.getZ() && (y == b.getY() || y == b.getY() + 1 && !onTop)) return false;
        return super.isInGoal(x, y, z);
    }

    @Override public boolean equals(Object o) { return o instanceof GoalBesideBlock g && g.onTop == onTop && g.getGoalPos().equals(getGoalPos()); }

    @Override public int hashCode() { return getGoalPos().hashCode() * 31 + (onTop ? 1 : 0); }
}
