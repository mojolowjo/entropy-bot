package io.github.mojolowjo.entropybot.engine;


import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.commands.GoalWalk;
import io.github.mojolowjo.entropybot.events.EventRing;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.nav.drive.HeadTurn;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * The owner's word {@code pillar}: up on throwaway blocks out of reach, then hold there and hit what comes near. It ends
 * when nothing has been near for danger calm ticks, after the longest time, or when it cannot go on (always with a
 * "done ...: why" or "failed ...: why" event). While it runs the reflexes hold the job (Reflexes.hold). Never throws
 * from a tick.
 *
 * <p>Off Baritone 0b (m0j 2026-12-22): the flee, the burrow, the dig-in and the danger facts are gone; nothing started
 * them since the task stack became the brain (the death line has its own way out, commands/DeathLineLive).
 *
 * <p>Off Baritone 7: the way up is one walk of our nav ({@link OwnWalk}): to the cell straight above, or, when there is no way
 * to it, to any cell of that height; what its end means is {@link #after}.
 *
 * <p>Loader notes: vanilla client reads plus {@code MultiPlayerGameMode.attack}.
 */
public final class DangerMoves {
    private static final Logger LOG = LogUtils.getLogger();

    public enum Move { NONE, PILLAR }

    static long calmTicks() { return Tuning.l("dangerMoves.calmTicks"); }
    static long maxTicks() { return Tuning.l("dangerMoves.maxTicks"); }
    static long upTicks() { return Math.round(20 * Tuning.get("moves.pillarS")); }  // game fact: 20 game ticks per second

    private final EventRing events;
    private final OwnWalk walk;
    private String doing = "";
    private Move move = Move.NONE;
    private long now, start, calmSince;
    private boolean holding;
    private BlockPos anchor;              // the cell it holds in (the pillar's top)
    private String failure;

    DangerMoves(EventRing events, OwnWalk walk) {
        this.events = events;
        this.walk = walk;
    }

    /** Backbone step 2: the last way that failed ("burrow: gave up at ..."), once; null none. AaRuntime feeds it to AA. */
    public String takeFailure() {
        String f = failure;
        failure = null;
        return f;
    }

    /** 0.38.b9 (review: a verb started a move with a stale clock and the first tick ended it): the client tick, every tick. */
    void time(long tick) {
        now = tick;
    }

    public boolean active() { return move != Move.NONE; }

    public Move move() { return move; }

    public String doing() {
        if (move == Move.NONE) return "none";
        String m = move.name().toLowerCase();
        return holding ? m + " done, holding" : m + ": " + doing;
    }

    // ---- the verbs ----

    /** "pillar": Tuning danger.pillarUp on throwaway blocks, then hold and hit what comes in reach. */
    public String pillar() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return "error: not in a world";
        if (p.isInLava()) return "error: in lava";
        // backbone step 2 (owner: water is parked): no pillar in or beside water, out of water included
        if (waterNear(mc, p.blockPosition())) return "error: water in or beside me: no pillar here (water ways parked)";
        int[] tw = throwaway(p);
        if (!p.onGround()) return "error: not standing on ground";
        int head = headRoom(mc, p);
        int up = Math.min((int) Tuning.get("danger.pillarUp"), Math.min(head, tw[0]));
        if (up < (int) Tuning.get("danger.pillarMinUp")) return "error: no pillar here (" + tw[0] + " blocks, head room " + head + ")";
        BlockPos feet = p.blockPosition();
        for (int k = 0; k < up; k++)
            if (Guard.INSTANCE.placeRefused(mc.level, feet.above(k))) return "error: no placing at " + c(feet.above(k)) + " (an area rule): no pillar here";
        begin(Move.PILLAR, "pillaring " + up + " up");
        BlockPos top = feet.above(up);
        doing = "up to " + c(top);
        // straight up when there is a way; else any cell that high (a ceiling or an area over this one)
        walk.start(p, new GoalWalk.Ask(new GoalLevel(top.getY(), top.getY() + 1), new GoalBlock(top.getX(), top.getY(), top.getZ()),
                new int[]{top.getX(), top.getY(), top.getZ()}, true, true), "pillar up");
        return "ok: pillaring " + up + " up";
    }

    private static String c(BlockPos q) {
        return q.getX() + " " + q.getY() + " " + q.getZ();
    }

    /** Backbone step 2: water in the cell, at the head, or beside either (the danger ways are not possible there). */
    static boolean waterNear(Minecraft mc, BlockPos feet) {
        for (BlockPos q : new BlockPos[]{feet, feet.above()}) {
            if (wet(mc, q)) return true;
            for (Direction d : Direction.Plane.HORIZONTAL) if (wet(mc, q.relative(d))) return true;
        }
        return wet(mc, feet.below());
    }

    private static boolean wet(Minecraft mc, BlockPos q) {
        return mc.level.getFluidState(q).is(net.minecraft.tags.FluidTags.WATER);
    }

    private void begin(Move m, String line) {
        if (move != Move.NONE) walk.stop("replaced by " + m.name().toLowerCase());
        move = m;
        start = calmSince = now = io.github.mojolowjo.entropybot.Core.INSTANCE.tick();      // the own clock stood still while a walk drove
        holding = false;
        anchor = null;
        events.push("reflex", line, null);
        LOG.info("[entropybot] danger move: {}", line);
    }

    /** Ends the move as done (got away, calm, held): the body goes back to the job. */
    public void stop(String why) {
        end(why, false);
    }

    /**
     * Backbone step 2 (step3-watch: "burrow gave up", then "wait 120" in the open): ends the move as failed; the line is
     * kept for {@link #takeFailure} so AA's danger job fails its chain (and holds that way) instead of going on.
     */
    void fail(String why) {
        end(why, true);
    }

    private void end(String why, boolean failed) {
        if (move == Move.NONE) return;
        String m = move.name().toLowerCase();
        events.push("reflex", (failed ? "failed " : "done ") + m + ": " + why, null);
        LOG.info("[entropybot] danger move {} {}: {}", m, failed ? "failed" : "done", why);
        if (failed) failure = m + ": " + why;
        move = Move.NONE;
        holding = false;
        anchor = null;
        walk.stop("pillar: " + why);
    }

    // ---- the tick ----

    /** One tick while a move runs (Reflexes calls it before the fight code). */
    void tick(Minecraft mc, LocalPlayer p, long tick) {
        now = tick;
        if (move == Move.NONE) return;
        try {
            Entity t = nearest(mc, p);
            if (t != null) calmSince = now;
            if (now - start >= maxTicks()) { fail("gave up at " + move.name().toLowerCase() + " after " + maxTicks() / 20 + " s at " + c(p.blockPosition()) + " (" + doing + ")"); return; }  // game fact: 20 game ticks per second
            if (!holding) {
                String a = after(walk.going(), walk.end(), now - start, upTicks());
                if (a == null) return;
                if (!a.isEmpty()) { fail("gave up " + doing + ": " + a); return; }
                holding = true;
                anchor = p.blockPosition();
                calmSince = now;            // the hold starts its own calm wait
                events.push("reflex", "pillared up, holding", null);
            }
            if (p.isInWater() || p.isInLava() || Math.abs(p.getX() - (anchor.getX() + 0.5)) > 1 || Math.abs(p.getZ() - (anchor.getZ() + 0.5)) > 1) {
                fail("knocked out of the pillar");
                return;
            }
            holdOn(mc, p, t, "pillar");
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] danger move {} failed: {}", move, e.toString());
            fail("error: " + e);
        }
    }

    /** The way up: null - it goes on; "" - up; else why it failed. */
    static String after(boolean going, String end, long ticks, long max) {
        if (going) return ticks > max ? "timed out after " + max / 20 + " s" : null;  // game fact: 20 game ticks per second
        return end == null ? "" : end;
    }

    private void holdOn(Minecraft mc, LocalPlayer p, Entity t, String what) {
        hitInReach(mc, p, t);
        if (now - calmSince >= calmTicks()) stop("nothing near the " + what);
    }

    // ---- helpers ----

    /** The nearest counted hostile within LOOK (the calm clock and the hits), or null. */
    private static Entity nearest(Minecraft mc, LocalPlayer p) {
        Entity best = null;
        double bd = ReflexRules.look();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == p || !(e instanceof LivingEntity le) || !le.isAlive() || !Hostility.INSTANCE.kind(e, true).counts()) continue;
            double d = p.distanceTo(e);
            if (d < bd) { bd = d; best = e; }
        }
        return best;
    }

    /** The strike in the hold: our own head turn, the hit by the game mode. */
    private void hitInReach(Minecraft mc, LocalPlayer p, Entity t) {
        if (t == null || p.distanceTo(t) > ReflexRules.reach() || !Hostility.mayAttack(t)) return;
        Vec3 eye = t.getEyePosition();
        HeadTurn.toward(p, eye.x, eye.y, eye.z);
        if (p.getAttackStrengthScale(0f) < 0.9f) return;  // game fact: a swing at 90% attack strength or more is a full hit
        mc.gameMode.attack(p, t);
        p.swing(InteractionHand.MAIN_HAND);
    }

    private static int headRoom(Minecraft mc, LocalPlayer p) {
        BlockPos feet = p.blockPosition();
        int head = 0;
        int up = (int) Tuning.get("danger.pillarUp");
        while (head < up &&mc.level.getBlockState(feet.above(2 + head)).getCollisionShape(mc.level, feet.above(2 + head)).isEmpty()) head++;
        return head;
    }

    /** The blocks the danger moves place, in the bag ({@link io.github.mojolowjo.entropybot.aa.AaEscape#pillarBlock}: throwaway and planks), and the slot of the first. */
    static int[] throwaway(LocalPlayer p) {
        // review 0.39.a4 4: the one count (AaEscape.placeable: planks over the reserve); a plain block's slot first, planks last
        int slot = -1, plankSlot = -1;
        List<java.util.Map.Entry<String, Integer>> items = new ArrayList<>();
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {  // game fact: the player inventory has 36 slots (hotbar is slots 0-8)
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() || !(s.getItem() instanceof net.minecraft.world.item.BlockItem)) continue;
            String id = BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
            if (!io.github.mojolowjo.entropybot.aa.AaEscape.pillarBlock(id)) continue;
            items.add(java.util.Map.entry(id, s.getCount()));
            boolean plank = id.endsWith("_planks");
            if (plank) { if (plankSlot < 0 || (plankSlot >= 9 && i < 9)) plankSlot = i; }  // game fact: the hotbar is inventory slots 0-8
            else if (slot < 0 || (slot >= 9 && i < 9)) slot = i;  // game fact: the hotbar is inventory slots 0-8
        }
        int n = io.github.mojolowjo.entropybot.aa.AaEscape.placeable(items);
        return new int[]{n, n <= 0 ? -1 : slot >= 0 ? slot : plankSlot};
    }

}
