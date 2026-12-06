package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.judge.DeathLine;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.MagmaBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Judgment step 4: the game side of the death line. Reads the body's facts ({@link #body}) for {@link DeathLine#at}
 * and, when the line fires, finds the smallest safe move ({@link #way}): the first air cell straight above the eyes
 * (swim up to it), or the nearest cell by steps (a flood fill through open cells) to stand in with no lava, no fire and solid ground that does not burn
 * (step out). It never moves the bot: the way is a Walk step the task stack's safe helper runs on the car.
 *
 * <p>Not pure (the game side); the rule is DeathLine (JUnit: DeathLineTest). Loader notes: vanilla LocalPlayer
 * (getAirSupply, getMaxAirSupply, isEyeInFluid, isInLava, isOnFire, fallDistance, onGround, getDeltaMovement), Level
 * block and fluid states, BlockTags.FIRE, FluidTags.WATER/LAVA, MagmaBlock.
 */
public final class DeathLineLive {
    private DeathLineLive() {}

    static int airScan() { return Tuning.i("judge.airScan"); }
    static int fallScan() { return Tuning.i("judge.fallScan"); }
    static int outRadius() { return Tuning.i("judge.outRadius"); }

    /** The body's facts now. */
    public static DeathLine.Body body(LocalPlayer p) {
        Level lv = p.level();
        BlockPos feet = p.blockPosition();
        BlockPos eyes = BlockPos.containing(p.getEyePosition());
        boolean eyesWet = p.isEyeInFluid(FluidTags.WATER);
        int[] air = eyesWet ? airAbove(lv, eyes) : null;
        boolean fireBlock = lv.getBlockState(feet).is(BlockTags.FIRE) || lv.getBlockState(feet.above()).is(BlockTags.FIRE);
        boolean falling = !p.onGround() && p.getDeltaMovement().y < 0 && !p.isInWater() && !p.onClimbable() && !p.isFallFlying();
        int drop = -1;
        boolean wet = false;
        if (falling) {
            for (int d = 0; d < fallScan(); d++) {
                BlockPos c = feet.below(d);
                BlockState s = lv.getBlockState(c);
                // review 4: the feet land on top of the block at feet.y - d, a drop of d - 1 more blocks
                if (s.getFluidState().is(FluidTags.WATER)) { wet = true; drop = Math.max(0, d - 1); break; }
                if (!s.getCollisionShape(lv, c).isEmpty()) { drop = Math.max(0, d - 1); break; }
            }
        }
        return new DeathLine.Body(p.getHealth(), p.getAirSupply(), p.getMaxAirSupply(), eyesWet, air == null ? -1 : air[0],
                p.isInLava(), fireBlock, p.isOnFire(), falling, p.fallDistance, drop, wet);
    }

    /** {water cells, y of the air cell} from the eyes up; null when a solid block or the scan's end comes first. */
    private static int[] airAbove(Level lv, BlockPos eyes) {
        for (int d = 0; d <= airScan(); d++) {
            BlockPos c = eyes.above(d);
            BlockState s = lv.getBlockState(c);
            if (s.getFluidState().is(FluidTags.WATER)) continue;
            if (!s.getFluidState().isEmpty() || !s.getCollisionShape(lv, c).isEmpty()) return null;
            return new int[]{d, c.getY()};
        }
        return null;
    }

    /** The way out for the verdict's move (a Walk step), or null when none is found here. */
    public static List<Step> way(LocalPlayer p, DeathLine.Verdict v) {
        if (v == null || !v.fires()) return null;
        Level lv = p.level();
        BlockPos feet = p.blockPosition();
        switch (v.move()) {
            case UP_TO_AIR -> {
                BlockPos eyes = BlockPos.containing(p.getEyePosition());
                int[] a = airAbove(lv, eyes);
                if (a == null) return null;
                // review 4: onto the cell under the air cell (near 0): only reached with the head in the air (near 1 ended at once)
                return List.of(new Step.Walk(eyes.getX(), a[1] - 1, eyes.getZ(), 0));   // structural: feet one under the air cell, the head in it
            }
            case OUT_OF_HEAT -> {
                BlockPos best = nearestReachable(lv, feet, outRadius());
                return best == null ? null : List.of(new Step.Walk(best.getX(), best.getY(), best.getZ(), 0));
            }
            default -> { return null; }
        }
    }

    /**
     * Review 4 (a straight-line nearest cell could be behind a wall or above a ceiling): a flood fill from the feet through
     * cells the body passes (no collision; lava and fire pass, they are what it leaves), at most {@code r} steps away
     * each way; the first standable cell in fill order is the nearest by steps.
     */
    private static BlockPos nearestReachable(Level lv, BlockPos feet, int r) {
        java.util.ArrayDeque<BlockPos> q = new java.util.ArrayDeque<>();
        java.util.Set<BlockPos> seen = new java.util.HashSet<>();
        q.add(feet);
        seen.add(feet);
        while (!q.isEmpty()) {
            BlockPos c = q.poll();
            if (!c.equals(feet) && standable(lv, c)) return c;
            for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
                BlockPos n = c.relative(dir);
                if (Math.abs(n.getX() - feet.getX()) > r || Math.abs(n.getY() - feet.getY()) > r || Math.abs(n.getZ() - feet.getZ()) > r) continue;
                if (!seen.add(n) || !lv.getBlockState(n).getCollisionShape(lv, n).isEmpty()) continue;
                q.add(n);
            }
        }
        return null;
    }

    /** Feet and head cells open with no fluid and no fire; the block under solid, not lava, not a magma block. */
    private static boolean standable(Level lv, BlockPos c) {
        for (BlockPos x : new BlockPos[]{c, c.above()}) {
            BlockState s = lv.getBlockState(x);
            if (!s.getFluidState().isEmpty() || s.is(BlockTags.FIRE) || !s.getCollisionShape(lv, x).isEmpty()) return false;
        }
        BlockPos under = c.below();
        BlockState u = lv.getBlockState(under);
        return !u.getCollisionShape(lv, under).isEmpty() && !u.getFluidState().is(FluidTags.LAVA) && !(u.getBlock() instanceof MagmaBlock)
                && !u.is(BlockTags.FIRE);
    }
}
