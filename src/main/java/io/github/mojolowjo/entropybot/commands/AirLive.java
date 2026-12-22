package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.AirWatch;
import io.github.mojolowjo.entropybot.aa.moves.DriveCount;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.Steps;
import io.github.mojolowjo.entropybot.nav.drive.DriveLive;
import io.github.mojolowjo.entropybot.nav.drive.NavPricing;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.search.Breath;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.common.NeoForgeMod;
import org.slf4j.Logger;

import java.util.concurrent.CompletableFuture;

/**
 * Off-baritone step 3: the live side of air. {@link #tick} watches every step that no route of ours covers ({@link AirWatch})
 * and sends the bot up in time, through the running order when there is one. {@link #budget} hands the route searches the body's breath, read from the game
 * each time, so a respiration helmet, a potion or a modpack's own breathing item counts without the nav knowing why.
 *
 * <p>Not pure (the game side); the rules are AirWatch, AirBudget and Breath (JUnit: AirWatchTest, AirBudgetTest, AirRouteTest). Loader notes: vanilla
 * LocalPlayer (getAirSupply, getMaxAirSupply, isEyeInFluid), Attributes.OXYGEN_BONUS, MobEffectUtil.hasWaterBreathing;
 * NeoForge canDrownInFluidType (Fabric: canBreatheUnderwater).
 */
public final class AirLive {
    private static final Logger LOG = LogUtils.getLogger();

    private AirLive() {}

    /** The breath of now; null: air is not counted (water breathing, conduit power, creative, or nav.airBudget 0). */
    public static AirBudget budget(LocalPlayer p) {
        if (Tuning.i("nav.airBudget") == 0 || MobEffectUtil.hasWaterBreathing(p) || p.getAbilities().invulnerable
                || !p.canDrownInFluidType(NeoForgeMod.WATER_TYPE.value())) return null;
        return AirBudget.of(p.getAirSupply(), p.getMaxAirSupply(), p.getAttributeValue(Attributes.OXYGEN_BONUS), Tuning.get("judge.airReserveS"));
    }

    /** The game takes air from this body now: its eyes are in water, and not in a bubble column. */
    public static boolean under(LocalPlayer p) {
        return p.isEyeInFluid(FluidTags.WATER) && !p.level().getBlockState(BlockPos.containing(p.getEyePosition())).is(net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN);
    }

    /** The game takes air from a head in this cell; an unloaded one is not known to be water. */
    private static final GoalAir.Cells CELLS = (x, y, z) -> {
        var level = Minecraft.getInstance().level;
        return level != null && Breath.water(level.getBlockState(new BlockPos(x, y, z)));
    };

    /** The walk to the nearest air; it digs and places as any walk of ours does (a wall that holds water back stays shut). */
    static GoalWalk.Ask ask(LocalPlayer p) {
        float0 = -1;
        return GoalWalk.Ask.to(new GoalAir(CELLS));
    }

    enum Fill { FILLING, FULL, SANK }

    /** The tick the breath began; -1: none. */
    private static long float0 = -1;
    /** The last tick the head was in air. */
    private static long headUp;
    /** Ticks the head may dip under the waves while the bot takes its breath, before the way up starts again. */
    private static final int DIP = 40;                                         // structural: two seconds

    /** At the nearest air: up at the top of the water until the breath is full. Asked every tick. */
    static Fill fill(LocalPlayer p) {
        long now = Core.INSTANCE.tick();
        if (float0 < 0) { float0 = now; headUp = now; DriveLive.INSTANCE.afloat(true); }
        boolean under = under(p);
        if (!under) headUp = now;
        if (!under && p.getAirSupply() >= p.getMaxAirSupply()) {
            DriveLive.INSTANCE.afloat(false);
            LOG.info("[entropybot] air: reached {}, full after {} s", Jobs.fmt(Jobs.here(p)), (now - float0) / TPS);
            float0 = -1;
            WATCH.up(now);
            return Fill.FULL;
        }
        if (now - headUp <= DIP) return Fill.FILLING;
        DriveLive.INSTANCE.afloat(false);
        float0 = -1;
        return Fill.SANK;
    }

    private static final int TPS = 20;                                         // game fact: 20 ticks a second
    private static final int SAY_S = 10;                                       // structural: a log line's pace

    private static final AirWatch WATCH = new AirWatch();
    private static CompletableFuture<Double> search;
    private static long drownSaid = Long.MIN_VALUE / 2;
    private static boolean noneSaid;
    /** The way up with no order running. */
    private static GoalWalk alone;

    /** Every tick, before the steps' own: {@code by} drives now. */
    static void tick(Steps steps, DriveCount.By by) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || p.isDeadOrDying()) { search = null; alone = null; DriveLive.INSTANCE.afloat(false); return; }
        long now = Core.INSTANCE.tick();
        boolean under = under(p);
        Step step = steps.stepNow();
        String what = step == null ? "no step" : step.text();
        if (float0 >= 0 && alone == null && (steps.paused() || !(step instanceof Step.ToAir))) {     // the step that took the breath was ended or paused from outside
            float0 = -1;
            DriveLive.INSTANCE.afloat(false);
        }
        if (under && p.getAirSupply() <= 0 && now - drownSaid >= SAY_S * TPS) {
            drownSaid = now;
            LOG.warn("[entropybot] drowning at {}, step: {}, driver {}", Jobs.fmt(Jobs.here(p)), what, by);
        }
        if (search != null && search.isDone()) {
            try {
                WATCH.answered(search.join());
            } catch (RuntimeException e) {
                Quiet.warn("AirLive: the search for the nearest air failed, not known", e);
            }
            search = null;
        }
        if (alone != null) { upAlone(p); return; }
        if (now % AirWatch.checkTicks() != 0) return;
        if (!under) noneSaid = false;
        if (step instanceof Step.ToAir) return;
        int[] feet = Jobs.here(p);
        switch (WATCH.look(new AirWatch.See(under, DriveLive.INSTANCE.driving(), budget(p), feet, now))) {
            case FINE -> { }
            case ASK -> {
                if (search != null) return;
                WATCH.asked(feet);
                search = NavPricing.INSTANCE.ticksTo(new GoalAir(CELLS));
                LOG.info("[entropybot] air: ask (left {}, driver {}, step: {})", p.getAirSupply(), by, what);
            }
            case GO -> go(p, steps, by, feet, now, what);
        }
    }

    private static void go(LocalPlayer p, Steps steps, DriveCount.By by, int[] feet, long now, String what) {
        double to = WATCH.toAir();
        if (Double.isInfinite(to) && !noneSaid) {
            noneSaid = true;
            LOG.warn("[entropybot] air: no air in reach from {}", Jobs.fmt(feet));
        }
        LOG.info("[entropybot] air: go (left {}, to air {}, cut {}, driver {})", p.getAirSupply(), Double.isNaN(to) ? "not known" : Double.isInfinite(to) ? "none" : Math.round(to) + " ticks", what, by);
        boolean loop = WATCH.goes(feet, now);
        if (loop && steps.running()) {
            LOG.warn("[entropybot] air: loop at {}, failed {}", Jobs.fmt(feet), what);
            steps.noProgress("runs out of air at " + Jobs.fmt(feet));
        }
        // no order runs (or its last step just failed): the way up by itself; the next order's first step is stopped for it the same way
        if (!steps.forAir("air")) alone = GoalWalk.start(p, ask(p), "up for air");
    }

    /** No order runs: the same walk and breath, by itself; an order that starts takes over. */
    private static void upAlone(LocalPlayer p) {
        switch (alone.state()) {
            case RUNNING -> { }
            case ENDED -> { LOG.info("[entropybot] air: the way up ended: {}", alone.end().text()); alone = null; float0 = -1; DriveLive.INSTANCE.afloat(false); }
            case ARRIVED -> {
                Fill f = fill(p);
                if (f == Fill.FULL) alone = null;
                else if (f == Fill.SANK) alone = GoalWalk.start(p, ask(p), "up for air");
            }
        }
    }
}
