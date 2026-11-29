package io.github.mojolowjo.entropybot.nav.steer;

import java.util.Locale;

/**
 * Scenario library (m0j 2026-11-29: "what if we save simulated scenarios so all it has to do is find one that is
 * similar?"): the fingerprint of the spot the steerer is in, turned so the target is straight ahead. Two spots with the
 * same fingerprint should want the same keys, because the steerer's tries face the target every tick (a try's keys
 * are relative to the target's direction).
 *
 * <p>The fingerprint: the cells around the feet (2 across each side, 1 behind to 3 ahead, 1 below to 2 above), each one
 * of {@link #AIR}, {@link #SOLID}, {@link #WATER}, {@link #DANGER}; where the target sits (whole blocks ahead, up,
 * across); and the body: on ground, in water, where in its cell (quarter blocks), its speed (0.05 a tick across,
 * 0.08 up) and its head's facing against the target's direction (45 degrees). The turn is one of four (a quarter turn
 * nearest the target's direction), so a diagonal target is "ahead and across".
 *
 * <p>Pure (JUnit: ScenarioBookTest). Loader notes: none; the live cells come from GhostSteer.
 */
public final class Scene {
    private Scene() {}

    public static final int AIR = 0, SOLID = 1, WATER = 2, DANGER = 3;       // structural: the cell kinds

    /** The world's cells as the fingerprint's kinds. */
    @FunctionalInterface
    public interface Cells {
        int kind(int x, int y, int z);
    }

    // structural: the box around the feet and the quantization steps (a fingerprint's shape, not a tuning)
    static final int ACROSS = 2, BEHIND = 1, AHEAD = 3, BELOW = 1, ABOVE = 2;   // structural: the box
    static final double POS_STEP = 0.25, SPEED_STEP = 0.05, VY_STEP = 0.08, YAW_STEP = 45;   // structural: a saved book is keyed by these

    /**
     * The fingerprint of a body at (x, y, z) with speed (vx, vy, vz), head yaw {@code yaw} (the game's: 0 = +z, 90 = -x),
     * heading for {@code t}.
     */
    public static String key(Cells c, double x, double y, double z, double vx, double vy, double vz, float yaw,
                             boolean onGround, boolean inWater, Target t) {
        double dx = t.x() - x, dz = t.z() - z;
        // the quarter turn nearest the target's direction: ahead = (fx, fz), across (to the right of ahead) = (-fz, fx)
        int fx, fz;
        if (Math.abs(dx) >= Math.abs(dz)) {
            fx = dx >= 0 ? 1 : -1;
            fz = 0;
        } else {
            fx = 0;
            fz = dz >= 0 ? 1 : -1;
        }
        int ax = -fz, az = fx;
        int bx = (int) Math.floor(x), by = (int) Math.floor(y + 1e-6), bz = (int) Math.floor(z);   // structural: a floor counts as its cell
        StringBuilder s = new StringBuilder(96);
        for (int oy = -BELOW; oy <= ABOVE; oy++) {
            for (int b = -BEHIND; b <= AHEAD; b++) {
                for (int a = -ACROSS; a <= ACROSS; a++) {
                    s.append((char) ('0' + c.kind(bx + fx * b + ax * a, by + oy, bz + fz * b + az * a)));
                }
            }
        }
        double along = dx * fx + dz * fz, side = dx * ax + dz * az;
        s.append('|').append(Math.round(along)).append(',').append(Math.round(t.y() - y)).append(',').append(Math.round(side));
        double px = x - bx - 0.5, pz = z - bz - 0.5;                           // where in the cell, turned
        double sx = vx * fx + vz * fz, sa = vx * ax + vz * az;
        float headOf = (float) Math.toDegrees(Math.atan2(-fx, fz));            // the game's yaw for "ahead"
        float rel = ((yaw - headOf) % 360 + 540) % 360 - 180;
        s.append('|').append(onGround ? 'g' : 'a').append(inWater ? 'w' : 'd')
                .append(String.format(Locale.ROOT, "|%d,%d|%d,%d,%d|%d",
                        Math.round((px * fx + pz * fz) / POS_STEP), Math.round((px * ax + pz * az) / POS_STEP),
                        Math.round(sx / SPEED_STEP), Math.round(vy / VY_STEP), Math.round(sa / SPEED_STEP), Math.round(rel / YAW_STEP)));
        return s.toString();
    }
}
