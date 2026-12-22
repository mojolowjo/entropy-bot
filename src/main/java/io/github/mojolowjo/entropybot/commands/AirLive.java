package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.effect.MobEffectUtil;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.common.NeoForgeMod;

/**
 * Off-baritone step 3: the live side of air. {@link #budget} hands the route searches the body's breath, read from the game
 * each time, so a respiration helmet, a potion or a modpack's own breathing item counts without the nav knowing why.
 *
 * <p>Not pure (the game side); the rules are AirBudget and Breath (JUnit: AirBudgetTest, BreathTest). Loader notes: vanilla
 * LocalPlayer (getAirSupply, getMaxAirSupply, isEyeInFluid), Attributes.OXYGEN_BONUS, MobEffectUtil.hasWaterBreathing;
 * NeoForge canDrownInFluidType (Fabric: canBreatheUnderwater).
 */
public final class AirLive {
    private AirLive() {}

    /** The breath of now; null: air is not counted (water breathing, conduit power, creative, or nav.airBudget 0). */
    public static AirBudget budget(LocalPlayer p) {
        if (Tuning.i("nav.airBudget") == 0 || MobEffectUtil.hasWaterBreathing(p) || p.getAbilities().invulnerable
                || !p.canDrownInFluidType(NeoForgeMod.WATER_TYPE.value())) return null;
        return AirBudget.of(p.getAirSupply(), p.getMaxAirSupply(), p.getAttributeValue(Attributes.OXYGEN_BONUS), Tuning.get("judge.airReserveS"));
    }

    /** The game takes air from this body now: its eyes are in water, and not in a bubble column. */
    public static boolean under(LocalPlayer p) {
        return p.isEyeInFluid(FluidTags.WATER) && !p.level().getBlockState(net.minecraft.core.BlockPos.containing(p.getEyePosition())).is(net.minecraft.world.level.block.Blocks.BUBBLE_COLUMN);
    }
}
