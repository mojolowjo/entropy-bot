package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.ghost.CheckBudget;
import io.github.mojolowjo.entropybot.ghost.GhostInput;
import io.github.mojolowjo.entropybot.ghost.GhostPlayer;
import io.github.mojolowjo.entropybot.nav.steer.Choice;
import io.github.mojolowjo.entropybot.nav.steer.Sim;
import io.github.mojolowjo.entropybot.nav.steer.Steerer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.Locale;

/**
 * Steering S2 (plan to-do/nav-steer.md, m0j 2026-11-27): the real ghost behind the {@link Pilot}'s steerer. Each try
 * starts from a fresh copy of the real player ({@link GhostPlayer#copyFrom}) and runs the game's own movement code, with
 * the keys turned into the impulses as {@link NavInput} does (the sneak key scales by the player's sneaking speed), the
 * head turning at most {@code walkTurn} a tick toward the wanted facing as the real head does, and sprint only with
 * forward held, enough food and no wall. A try "hurts" when it touches lava or fire, drowns, or lands a fall the game
 * would charge damage for.
 *
 * <p>The ghost's steps share the 9c budget numbers ({@code ghost.ticksPerTick}, {@code ghost.msPerTick}) per game tick,
 * counted from {@link #newTick}. Ghost steps and ms are counted for {@code aa nav status}.
 *
 * <p>Pure: no (the game side; the choosing is {@code nav.steer.Steerer}, JUnit SteererTest). Loader notes: vanilla
 * {@code LocalPlayer}, {@code Attributes.SNEAKING_SPEED}, {@code FluidTags}, {@code BlockTags.FIRE}/{@code CLIMBABLE}, collision shapes and the bounding box (the scene); the ghost's own notes ({@link GhostPlayer}).
 */
final class GhostSteer implements Pilot.Ghost, Sim {
    private final LocalPlayer real;
    private final float walkTurn;
    private final double sensitivity;
    private GhostPlayer g;
    private boolean hurt;
    /** Who a try starts from: the real player, or for a steer-only trip the plan's ghost body (GhostRollout). */
    private final net.minecraft.world.entity.player.Player source;
    /** False for a steer-only trip's ghost body: its ticks are not a try to draw. */
    private final boolean show;
    private long tickStart, lastStepEnd;
    private int tickSteps;
    private long steps, maxNanos, sumNanos, ticks;

    GhostSteer(LocalPlayer real, float walkTurn, double sensitivity) {
        this(real, real, true, walkTurn, sensitivity);
    }

    /** A ghost whose tries start from {@code source} (steer-only trip: the plan's ghost body); {@code show} draws its tries. */
    GhostSteer(LocalPlayer real, net.minecraft.world.entity.player.Player source, boolean show, float walkTurn, double sensitivity) {
        this.real = real;
        this.source = source;
        this.show = show;
        this.walkTurn = walkTurn;
        this.sensitivity = sensitivity;
    }

    /** The ghost itself (a steer-only trip's body is this ghost, never reset again). */
    GhostPlayer ghostPlayer() {
        return g;
    }

    /** Is this the ghost for that player (a respawn or a new world makes a new player)? */
    boolean isFor(LocalPlayer p) {
        return p == real;
    }

    /** True when the ghost can be built (its accessor mixins applied). */
    static boolean ready() {
        return GhostPlayer.ready();
    }

    /** A new game tick: the budget starts again; the last tick's time goes into the counters. */
    void newTick() {
        if (tickStart != 0 && tickSteps > 0) {
            long n = lastStepEnd - tickStart;                                  // the steering work, not the whole game tick
            sumNanos += n;
            maxNanos = Math.max(maxNanos, n);
            ticks++;
        }
        tickStart = System.nanoTime();
        tickSteps = 0;
        if (rollout != null) rollout.newTick();
    }

    @Override public boolean inWater() {
        return real.isInWater() || real.isUnderWater();
    }

    @Override public Sim sim() { return this; }

    /** Steer-only trip: the last ghost body made (its tries' budget is the plan's). */
    private GhostRollout rollout;

    @Override public io.github.mojolowjo.entropybot.nav.steer.SteerPlan.Rollout rollout() {
        rollout = new GhostRollout(real, walkTurn, sensitivity);
        return rollout;
    }

    @Override public Steerer.Budget rolloutBudget() {
        return rollout == null ? budget() : rollout.budget();
    }

    /** The steer-only trip's ghost body, for the drawing (null before the first). */
    GhostRollout lastRollout() {
        return rollout;
    }

    @Override public Steerer.Budget budget() {
        CheckBudget b = new CheckBudget(Tuning.i("ghost.ticksPerTick"), Tuning.get("ghost.msPerTick"), Integer.MAX_VALUE);
        return () -> b.mayStep(tickSteps, (System.nanoTime() - tickStart) / 1e6);
    }

    @Override public void reset() {
        if (g == null || g.level() != real.level()) g = GhostPlayer.of(source);
        else g.copyFrom(source);
        hurt = false;
        nBoxes = 0;
        keepBox(g.getBoundingBox());                                           // the start: the floor it stands on counts
        if (show) SimShow.tryStart();                                          // aa nav show: a new try's path
    }

    /** The try running now (a two-part try keeps one name). */
    private String label;

    @Override public void label(String name) {
        label = name;
    }

    @Override public void step(Choice c, float yaw) {
        tickSteps++;
        steps++;
        LookMath.Turn n = LookMath.step(g.getYRot(), g.getXRot(), yaw, g.getXRot(), walkTurn, sensitivity);
        Keys k = new Keys();
        k.set(Pilot.keysOf(c));
        Keys.Impulse i = k.impulse((float) real.getAttributeValue(Attributes.SNEAKING_SPEED));
        boolean food = real.getFoodData().getFoodLevel() > 6 || real.getAbilities().mayfly;   // structural: LocalPlayer.hasEnoughFoodToStartSprinting
        boolean sprint = c.sprint() && c.forward() > 0 && food && !g.horizontalCollision;
        g.step(new GhostInput(i.forward(), i.left(), c.jump(), sprint, c.sneak(), n.yaw(), n.pitch()));
        keepBox(g.getBoundingBox());
        if (g.isInLava() || g.isOnFire() || g.drowned()) hurt = true;
        for (GhostPlayer.Fall f : g.falls()) if (f.damage() > 0) hurt = true;
        if (show) SimShow.tryPoint(label == null ? c.name() : label, g.getX(), g.getY(), g.getZ(), hurt);
        lastStepEnd = System.nanoTime();
    }

    /**
     * Scenario library (m0j 2026-11-29: "anything the hitbox touches should be saved"): the spot a try starts from (the
     * source body). A cell's kind: lava or fire (fluid tag, block tag) is danger, water (fluid tag) water, a climbable
     * (block tag) climb, no collision box air, a full cube solid, any other box PART plus a number from its boxes.
     */
    @Override public io.github.mojolowjo.entropybot.nav.steer.Scene.Spot spot(io.github.mojolowjo.entropybot.nav.steer.Target t) {
        var level = source.level();
        net.minecraft.core.BlockPos.MutableBlockPos m = new net.minecraft.core.BlockPos.MutableBlockPos();
        var v = source.getDeltaMovement();
        return io.github.mojolowjo.entropybot.nav.steer.Scene.spot((x, y, z) -> {
            m.set(x, y, z);
            var st = level.getBlockState(m);
            var f = st.getFluidState();
            if (f.is(net.minecraft.tags.FluidTags.LAVA) || st.is(net.minecraft.tags.BlockTags.FIRE)) return io.github.mojolowjo.entropybot.nav.steer.Scene.DANGER;
            if (st.is(net.minecraft.tags.BlockTags.CLIMBABLE)) return io.github.mojolowjo.entropybot.nav.steer.Scene.CLIMB;
            if (f.is(net.minecraft.tags.FluidTags.WATER)) return io.github.mojolowjo.entropybot.nav.steer.Scene.WATER;
            var shape = st.getCollisionShape(level, m);
            if (shape.isEmpty()) return io.github.mojolowjo.entropybot.nav.steer.Scene.AIR;
            if (shape == net.minecraft.world.phys.shapes.Shapes.block()) return io.github.mojolowjo.entropybot.nav.steer.Scene.SOLID;
            int h = 0;                                                         // a slab, stairs, a fence: its boxes in sixteenths
            for (var bb : shape.toAabbs()) {
                h = h * 31 + (int) Math.round(bb.minX * 16) * 4913 + (int) Math.round(bb.minY * 16) * 289 + (int) Math.round(bb.minZ * 16) * 17;
                h = h * 31 + (int) Math.round(bb.maxX * 16) * 4913 + (int) Math.round(bb.maxY * 16) * 289 + (int) Math.round(bb.maxZ * 16) * 17;
            }
            return io.github.mojolowjo.entropybot.nav.steer.Scene.PART + (h & 0xFFFFFF);
        }, source.getX(), source.getY(), source.getZ(), v.x, v.y, v.z, source.getYRot(), source.onGround(),
                source.isInWater() || source.isUnderWater(), t);
    }

    /** The hitbox after each step of this try (6 numbers a step), for {@link #touched}. */
    private double[] boxes = new double[6 * 64];
    private int nBoxes;

    private void keepBox(net.minecraft.world.phys.AABB bb) {
        if (6 * nBoxes + 6 > boxes.length) boxes = java.util.Arrays.copyOf(boxes, boxes.length * 2);
        int i = 6 * nBoxes++;
        boxes[i] = bb.minX; boxes[i + 1] = bb.minY; boxes[i + 2] = bb.minZ; boxes[i + 3] = bb.maxX; boxes[i + 4] = bb.maxY; boxes[i + 5] = bb.maxZ;
    }

    /** Every cell a hitbox of this try overlapped or rested against (grown by a hair, so a floor, a ceiling, a wall count). */
    @Override public int[] touched() {
        final double eps = 1e-3;                                               // structural: "resting against" is within this
        java.util.LinkedHashSet<Long> seen = new java.util.LinkedHashSet<>();
        for (int i = 0; i < nBoxes; i++) {
            int o = 6 * i;
            for (int x = (int) Math.floor(boxes[o] - eps); x <= (int) Math.floor(boxes[o + 3] + eps); x++)
                for (int y = (int) Math.floor(boxes[o + 1] - eps); y <= (int) Math.floor(boxes[o + 4] + eps); y++)
                    for (int z = (int) Math.floor(boxes[o + 2] - eps); z <= (int) Math.floor(boxes[o + 5] + eps); z++)
                        seen.add(net.minecraft.core.BlockPos.asLong(x, y, z));
        }
        int[] out = new int[3 * seen.size()];
        int k = 0;
        for (long p : seen) {
            out[k++] = net.minecraft.core.BlockPos.getX(p);
            out[k++] = net.minecraft.core.BlockPos.getY(p);
            out[k++] = net.minecraft.core.BlockPos.getZ(p);
        }
        return out;
    }

    @Override public double x() { return g.getX(); }
    @Override public double y() { return g.getY(); }
    @Override public double z() { return g.getZ(); }
    @Override public boolean hurt() { return hurt; }
    @Override public int air() { return g.getAirSupply(); }

    /** The ghost's work for {@code aa nav status}. */
    String status() {
        return String.format(Locale.ROOT, "ghost steps %d, %.2f ms a steered tick on average, worst %.2f ms", steps,
                ticks == 0 ? 0 : sumNanos / 1e6 / ticks, maxNanos / 1e6);
    }

    /** A ghost that would not build or step: logged once a minute by the caller, never thrown into the tick. */
    static void warn(Throwable e) {
        Quiet.warn("steer: the ghost failed (" + e + "); the move's own driver takes over", e);
    }
}
