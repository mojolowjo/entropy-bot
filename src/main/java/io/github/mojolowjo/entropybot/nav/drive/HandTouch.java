package io.github.mojolowjo.entropybot.nav.drive;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Off-baritone step 5: what the hands ask of the driver for the next tick ({@link DriveLive#touch}): turn the head to a point, and
 * click when the crosshair is on the block. Pure. Loader notes: BlockPos, Direction, Vec3.
 *
 * @param on    the block to click (null: only look)
 * @param face  only on this side (null: any)
 * @param at    the point the head turns to
 * @param sneak hold sneak
 * @param item  the item does the work when the block takes no click (a bucket)
 * @param click one right click with what is in the hand, if the crosshair is there after the turn
 */
public record HandTouch(BlockPos on, Direction face, Vec3 at, boolean sneak, boolean item, boolean click) {
    /** What came of it: the click went out, the game took it, and what the crosshair was on. */
    public record Result(boolean clicked, boolean taken, String under) {}
}
