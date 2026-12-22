package io.github.mojolowjo.entropybot.aa.moves;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.utils.RotationUtils;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.engine.EngineProcess;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.List;

/**
 * The {@link Car} on Baritone: the owner's pillar is a goal through the mod's {@link EngineProcess} override (its one
 * Baritone process, so the job's goal is kept under it), with the bag's pillar blocks (planks included) as throwaway
 * for its run through the fork's run lease (engine.RunThrowaway, 0.39.z38), ended on stop.
 *
 * <p>Loader notes: Baritone API only (BaritoneAPI.getProvider().getPrimaryBaritone(), goals). Client thread only. Never
 * throws.
 */
public final class BaritoneCar implements Car {
    private static final Logger LOG = LogUtils.getLogger();
    /** Ticks of failed path calculations before a goal leg fails (Baritone retries a few). */
    static long calcFails() { return (long) io.github.mojolowjo.entropybot.aa.brain.Tuning.get("moves.calcFails"); }

    private final EngineProcess engine;
    private Goal goal;
    private String what = "";
    private long calcAtStart;
    /** 0.39.z38: this car holds the fork's run throwaway lease (the bag's pillar blocks) for its leg. */
    private boolean throwHeld;

    private void holdThrow() {
        if (throwHeld) return;
        io.github.mojolowjo.entropybot.engine.RunThrowaway.add(this, bagBlocks());
        throwHeld = true;
    }

    public BaritoneCar(EngineProcess engine) {
        this.engine = engine;
    }

    private static IBaritone b() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    private void fresh() {
        restore();
        goal = null;
    }


    @Override public void pillar(int[] top) {
        fresh();
        holdThrow();     // 0.39.z38: the bag's pillar blocks through the fork's run lease (never written here; failures logged there)
        goal = new GoalBlock(pos(top));
        what = "pillar to " + top[0] + " " + top[1] + " " + top[2];
        calcAtStart = engine.calcFails();
        engine.override(goal);
    }

    /** The look of an asked-for fight and of the pillar's hold: Baritone's LookBehavior, without turning the player's own camera. */
    public static void lookAt(Vec3 at) {
        try {
            var ctx = b().getPlayerContext();
            if (ctx.player() == null) return;
            b().getLookBehavior().updateTarget(RotationUtils.calcRotationFromVec3d(ctx.playerHead(), at, ctx.playerRotations()), false);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] moves: look failed: {}", e.toString());
        }
    }

    @Override public Status status() {
        Status s = status0();
        if (s.state() != State.RUNNING) restore();      // review: the lease goes back as soon as the leg ends, not after the hold
        return s;
    }

    private Status status0() {
        try {
            if (goal == null) return Status.failed("no command");
            var ctx = b().getPlayerContext();
            if (ctx.player() == null) return Status.failed("no player");
            if (goal.isInGoal(ctx.playerFeet())) return Status.done(what);
            if (engine.calcFails() - calcAtStart >= calcFails()) return Status.failed("Baritone found no path (" + what + ")");
            if (engine.mode() != EngineProcess.Mode.OVERRIDE) engine.override(goal);     // a cancel dropped it
            return Status.running(what);
        } catch (RuntimeException e) {
            return Status.failed("status: " + e);
        }
    }

    @Override public void stop(String why) {
        fresh();
        engine.hold();
    }

    @Override public void release() {
        stop("released");
        engine.release();
    }

    private void restore() {
        if (throwHeld) io.github.mojolowjo.entropybot.engine.RunThrowaway.end(this);
        throwHeld = false;
    }

    /** The bag's blocks the pillar may place (AaEscape.pillarBlock: throwaway and planks). */
    private static List<Item> bagBlocks() {
        return io.github.mojolowjo.entropybot.engine.RunThrowaway.bagBlocks(Minecraft.getInstance().player);     // run HV: one reader
    }

    private static BlockPos pos(int[] c) {
        return new BlockPos(c[0], c[1], c[2]);
    }
}
