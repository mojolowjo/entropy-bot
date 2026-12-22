package io.github.mojolowjo.entropybot.nav.drive;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Off-baritone step 7: the head turned toward a point outside a walk or a break (a fight, the pillar's hold). One call is one
 * tick's turn, as capped and as rounded to whole mouse steps as the driver's own ({@link LookMath#step}); call it every tick.
 * Our nav turns the head by itself while it drives, so do not call this then. Game thread only.
 * Loader notes: vanilla {@code LocalPlayer} and the sensitivity option.
 */
public final class HeadTurn {
    private static final DriveConfig CONFIG = DriveConfig.defaults();

    private HeadTurn() {}

    /** One tick's turn toward the point; true when the head points at it (within the driver's own slack). */
    public static boolean toward(LocalPlayer p, double x, double y, double z) {
        LookMath.Turn to = LookMath.toward(p.getX(), p.getEyeY(), p.getZ(), x, y, z);
        LookMath.Turn n = LookMath.step(p.getYRot(), p.getXRot(), to.yaw(), to.pitch(), CONFIG.maxTurn(), Minecraft.getInstance().options.sensitivity().get());
        p.setYRot(n.yaw());
        p.setXRot(n.pitch());
        return LookMath.reached(n.yaw(), n.pitch(), to.yaw(), to.pitch(), CONFIG.lookWithin());
    }
}
