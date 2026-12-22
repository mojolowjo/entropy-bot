package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;


import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.clear.ClearGrid;
import io.github.mojolowjo.entropybot.clear.LeaseSet;
import io.github.mojolowjo.entropybot.clear.McClearWorld;
import io.github.mojolowjo.entropybot.clear.PlaceRules;
import io.github.mojolowjo.entropybot.clear.Pos;
import io.github.mojolowjo.entropybot.gui.Gui;
import io.github.mojolowjo.entropybot.restore.Ledger;
import io.github.mojolowjo.entropybot.restore.PlacedPlan;
import io.github.mojolowjo.entropybot.restore.RestorePlan;
import io.github.mojolowjo.entropybot.restore.RestoreRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * P1: one restore, stepped by {@link Jobs} every tick: the planned cells newest first, each put back with the mod's own placement ({@link Clearing#placeAt} with
 * a restore lease: any guard mode, never in a protect box, only into air or water). A cell that is no longer empty is
 * dropped from the ledger (someone built there); a wet or occupied one, or one it can't reach, stays for "restore now".
 * Every cell that is not put back is a {@link RestorePlan.Left} the end line names.
 */
final class RestoreRun {
    private static final Logger LOG = LogUtils.getLogger();
    static long checkTicks() { return io.github.mojolowjo.entropybot.aa.brain.GameClock.latencyTicks((int) Tuning.l("restoreRun.checkTicks")); }   // did the placed block stay (the server's answer): wall time at a raised client rate

    final List<RestorePlan.Action> queue;
    final List<RestorePlan.Left> left = new ArrayList<>();
    final LeaseSet leases = Clearing.newLeases();
    int placed, idx, tries;
    String stage, item;
    long stageTick;
    boolean ended;

    /** aa-litter: "restore placed" takes down the scaffold the bot left (breaks instead of places); {@code placed} counts breaks. */
    final boolean placedMode;
    /** The block being taken down. */
    private TakeBlocks take;

    RestoreRun(RestorePlan.Plan plan) {
        this(plan, false);
    }

    RestoreRun(RestorePlan.Plan plan, boolean placedMode) {
        queue = new ArrayList<>(plan.actions());
        left.addAll(plan.left());
        this.placedMode = placedMode;
    }

    boolean empty() { return queue.isEmpty(); }

    int total() { return queue.size(); }

    String summary() { return placedMode ? PlacedPlan.summary(placed, left) : RestorePlan.summary(placed, left); }

    /** The rest of the queue is not done (a stop, a fight that ended the job): each a Left with why. */
    void stopRest(String why) {
        for (int i = idx; i < queue.size(); i++) left.add(new RestorePlan.Left(queue.get(i).entry(), why));
        idx = queue.size();
    }

    void end() {
        if (ended) return;
        ended = true;
        if (take != null) take.stop("the restore ended");
        leases.releaseAll();
    }

    private void next() {
        idx++;
        stage = null;
        tries = 0;
        item = null;
    }

    private void skip(Ledger.Entry e, String why) {
        left.add(new RestorePlan.Left(e, why));
        LOG.info("[entropybot] restore: left {} {} {} ({})", e.x, e.y, e.z, why);
        if (placedMode) leases.releaseAll();
        next();
    }

    /** One tick; true once every cell had its turn. */
    boolean step(LocalPlayer p, long now) {
        if (idx >= queue.size()) return true;
        if (placedMode) return stepPlaced(p, now);
        RestorePlan.Action a = queue.get(idx);
        Ledger.Entry e = a.entry();
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        BlockPos pos = new BlockPos(e.x, e.y, e.z);
        if (!level.isLoaded(pos)) {
            skip(e, "too far");
            return false;
        }
        BlockState st = level.getBlockState(pos);
        if (!"check".equals(stage)) {
            if (!st.getFluidState().isEmpty()) {
                skip(e, st.getFluidState().is(net.minecraft.tags.FluidTags.LAVA) ? "lava" : "water");
                return false;
            }
            if (!st.canBeReplaced()) {
                RestoreLive.INSTANCE.drop(e);
                skip(e, e.x + " " + e.y + " " + e.z + " is no longer empty");
                return false;
            }
            AABB cell = new AABB(pos);
            if (!level.getEntitiesOfClass(LivingEntity.class, cell, en -> en != p && en.isAlive()).isEmpty()) {
                skip(e, "occupied");
                return false;
            }
        }
        if (stage == null) {
            item = pickItem(p, e, a.item());
            if (item == null) {
                skip(e, "no " + RestoreRules.shortId(e.items.get(e.items.size() - 1)));
                return false;
            }
            // builder placements: the put-back is a one-block schematic; Baritone's builder walks, picks the face, clicks
            stage = "place";
        }
        switch (stage) {
            case "retry" -> {
                if (now - stageTick >= 10) stage = "place";
                return false;
            }
            case "place" -> {
                String r;
                try {
                    r = Clearing.placeAt(p, item, e.x, e.y, e.z, leases, null, true);
                } catch (RuntimeException ex) {
                    r = "error: " + ex;
                }
                if (r.equals(PlaceRules.ALREADY_THERE)) {
                    done(e);
                    return false;
                }
                if (!r.startsWith("ok")) {
                    tries++;
                    if (tries >= 3 || r.contains("guard refused")) {
                        skip(e, "couldn't place: " + r.replaceFirst("^error: ", ""));
                        return false;
                    }
                    stage = "retry";
                    stageTick = now;
                    return false;
                }
                stage = "check";
                stageTick = now;
                return false;
            }
            case "check" -> {
                if (now - stageTick < checkTicks()) return false;
                if (Clearing.placing(e.x, e.y, e.z) && now - stageTick < io.github.mojolowjo.entropybot.aa.moves.JobHands.waitTicks()) return false;     // the builder still walks / places
                if (!level.getBlockState(pos).canBeReplaced()) {
                    done(e);
                    return false;
                }
                tries++;
                if (tries >= 3) {
                    String last = io.github.mojolowjo.entropybot.aa.moves.JobHands.get().lastFailure(e.x, e.y, e.z);
                    skip(e, "couldn't place: it didn't stay" + (last == null ? "" : "; Baritone: " + last));
                    return false;
                }
                stage = "place";
                return false;
            }
            default -> {
                stage = null;
                return false;
            }
        }
    }

    /**
     * aa-litter: one tick of taking a placed block down. Gone already = dropped from the ledger; else {@link TakeBlocks} takes
     * that one block (off-baritone step 7: beside it, or dug to, by our nav) under a one-cell force lease. Every block not
     * taken down is a Left with its reason.
     */
    private boolean stepPlaced(LocalPlayer p, long now) {
        Ledger.Entry e = queue.get(idx).entry();
        if (take != null) {
            var s = take.poll(p);
            if (s.state() == io.github.mojolowjo.entropybot.aa.moves.Car.State.RUNNING) return false;
            TakeBlocks t = take;
            take = null;
            if (t.taken() > 0) {
                leases.releaseAll();
                done(e);
            } else skip(e, "couldn't take it down: " + io.github.mojolowjo.entropybot.take.TakePlan.words(t.end()) + ", " + t.why());
            return false;
        }
        Level level = Minecraft.getInstance().level;
        BlockPos pos = new BlockPos(e.x, e.y, e.z);
        if (!level.isLoaded(pos)) {
            skip(e, "too far");
            return false;
        }
        BlockState st = level.getBlockState(pos);
        // gone, or not the block I placed (the placement failed, or someone built there): not mine to break
        if (st.isAir() || st.canBeReplaced() || !net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString().equals(e.block)) {
            RestoreLive.INSTANCE.drop(e);
            next();
            return false;
        }
        String le = leases.take("restore placed " + e.x + " " + e.y + " " + e.z, new io.github.mojolowjo.entropybot.clear.ClearBox(e.x, e.y, e.z, e.x, e.y, e.z), false, true);
        if (le != null) {
            skip(e, "couldn't break: " + le.replaceFirst("^error: ", ""));
            return false;
        }
        io.github.mojolowjo.entropybot.take.TakeFails.LIVE.forget(Storage.dim(), new int[]{e.x, e.y, e.z});      // asked for by its cell: an earlier try does not count
        var block = st.getBlock();
        take = TakeBlocks.start(p, new TakeBlocks.Job(io.github.mojolowjo.entropybot.take.TakePlan.Mode.ONE, List.of(new int[]{e.x, e.y, e.z}), b -> b.getBlock() == block,
                null, 1, null, false, false, "restore placed " + e.x + " " + e.y + " " + e.z), q -> true);     // the lease and the guard answer for this cell
        return false;
    }

    private void done(Ledger.Entry e) {
        placed++;
        RestoreLive.INSTANCE.drop(e);
        next();
    }

    /** The planned item when the bag still has it, else any other of the entry's items it has; null for none. */
    private static String pickItem(LocalPlayer p, Ledger.Entry e, String planned) {
        Map<String, Integer> inv = Gui.inventory(p);
        if (planned != null && inv.getOrDefault(planned, 0) > 0) return planned;
        for (String c : e.items) if (inv.getOrDefault(c, 0) > 0) return c;
        return null;
    }
}
