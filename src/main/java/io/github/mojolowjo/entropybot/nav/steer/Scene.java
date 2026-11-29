package io.github.mojolowjo.entropybot.nav.steer;

import java.util.Locale;

/**
 * Scenario library (m0j 2026-11-29: "what if we save simulated scenarios so all it has to do is find one that is
 * similar?"; "anything the hitbox touches should be saved ... head hitter jumps, jumps on a ladder"): the spot the
 * steerer is in, turned so the target is straight ahead. A spot is two parts:
 * <ul>
 * <li>the {@link Spot#key key}: where the target sits (whole blocks ahead, up, across) and the body (on ground, in
 * water, where in its cell in quarter blocks, its speed in 0.05 a tick across and 0.08 up, its head's facing against
 * the target's direction in 45 degrees);</li>
 * <li>the cells: only the blocks the ghost's hitbox touched on the try that got there (the floor it stood on, the
 * landing block, a ceiling it bumped, a wall it slid along, a ladder it climbed), each saved with its kind. A block it
 * never touched does not count: lava under a gap is the route's and the brain's fact, not the jump's.</li>
 * </ul>
 * The turn is one of four (a quarter turn nearest the target's direction), so a diagonal target is "ahead and across".
 * A cell is packed as one int of its turned offset from the feet's cell (ahead, across, up).
 *
 * <p>Pure (JUnit: ScenarioBookTest). Loader notes: none; the live cells and kinds come from GhostSteer.
 */
public final class Scene {
    private Scene() {}

    // structural: the cell kinds; the live side adds PART + a shape number for a block that is not a full cube
    public static final int AIR = 0, SOLID = 1, WATER = 2, DANGER = 3, CLIMB = 4, PART = 16;   // structural: kinds

    /** The world's cells as kinds. */
    @FunctionalInterface
    public interface Cells {
        int kind(int x, int y, int z);
    }

    static final double POS_STEP = 0.25, SPEED_STEP = 0.05, VY_STEP = 0.08, YAW_STEP = 45;   // structural: a saved book is keyed by these
    static final int SPAN = 64;                                                // structural: a packed offset is -63..63 each way

    /** The body's spot heading for a target: the key, and the turned frame its cells are read in. */
    public static final class Spot {
        public final String key;
        private final Cells cells;
        private final int bx, by, bz, fx, fz;

        Spot(String key, Cells cells, int bx, int by, int bz, int fx, int fz) {
            this.key = key;
            this.cells = cells;
            this.bx = bx;
            this.by = by;
            this.bz = bz;
            this.fx = fx;
            this.fz = fz;
        }

        /** The kind at a packed turned offset. */
        public int kindAt(int packed) {
            int b = (packed >> 16 & 0xFF) - SPAN, a = (packed >> 8 & 0xFF) - SPAN, up = (packed & 0xFF) - SPAN;
            int ax = -fz, az = fx;
            return cells.kind(bx + fx * b + ax * a, by + up, bz + fz * b + az * a);
        }

        /** A world cell as a packed turned offset, or -1 when it is too far to pack. */
        public int pack(int x, int y, int z) {
            int dx = x - bx, dz = z - bz, up = y - by;
            int b = dx * fx + dz * fz, a = -dx * fz + dz * fx;                 // the turn is a rotation: its inverse is the dot
            if (Math.abs(b) >= SPAN || Math.abs(a) >= SPAN || Math.abs(up) >= SPAN) return -1;
            return (b + SPAN) << 16 | (a + SPAN) << 8 | (up + SPAN);
        }

        /** World cells (x, y, z triples) as {packed offsets, their kinds here}, or null when one is too far. */
        public int[][] cellsOf(int[] xyz) {
            int n = xyz.length / 3;
            int[] p = new int[n], k = new int[n];
            for (int i = 0; i < n; i++) {
                p[i] = pack(xyz[3 * i], xyz[3 * i + 1], xyz[3 * i + 2]);
                if (p[i] < 0) return null;
                k[i] = kindAt(p[i]);
            }
            return new int[][]{p, k};
        }
    }

    /**
     * The spot of a body at (x, y, z) with speed (vx, vy, vz), head yaw {@code yaw} (the game's: 0 = +z, 90 = -x),
     * heading for {@code t}, its cells read from {@code c}.
     */
    public static Spot spot(Cells c, double x, double y, double z, double vx, double vy, double vz, float yaw,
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
        double along = dx * fx + dz * fz, side = dx * ax + dz * az;
        double px = x - bx - 0.5, pz = z - bz - 0.5;                           // where in the cell, turned
        double sx = vx * fx + vz * fz, sa = vx * ax + vz * az;
        float headOf = (float) Math.toDegrees(Math.atan2(-fx, fz));            // the game's yaw for "ahead"
        float rel = ((yaw - headOf) % 360 + 540) % 360 - 180;
        String key = String.format(Locale.ROOT, "%d,%d,%d|%c%c|%d,%d|%d,%d,%d|%d",
                Math.round(along), Math.round(t.y() - y), Math.round(side), onGround ? 'g' : 'a', inWater ? 'w' : 'd',
                Math.round((px * fx + pz * fz) / POS_STEP), Math.round((px * ax + pz * az) / POS_STEP),
                Math.round(sx / SPEED_STEP), Math.round(vy / VY_STEP), Math.round(sa / SPEED_STEP), Math.round(rel / YAW_STEP));
        return new Spot(key, c, bx, by, bz, fx, fz);
    }
}
