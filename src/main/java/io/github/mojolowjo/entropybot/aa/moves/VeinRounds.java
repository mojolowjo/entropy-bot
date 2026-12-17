package io.github.mojolowjo.entropybot.aa.moves;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * todo 11 (coal game 2026-12-17, 05-coal-b 00:52: "collect 35 coal" at -16 22 -62 took 1 of a vein of 17, the rest behind
 * stone): the collect rounds an order ran on one vein. A round is one vein collect that ended short; the vein is the item
 * and the cells still known after the round (the first round's priced spot is its anchor). The order's first start clears
 * it (AaRuntime.runTyped), so the count is per order and per vein. Pure (JUnit: CollectHandTest, VeinRoundsTest). Loader
 * notes: none (cells as x y z).
 */
public final class VeinRounds {
    /** The one counter the live hands use (StepHands); tests make their own. */
    public static final VeinRounds LIVE = new VeinRounds();

    /** One vein: the item, where its first round was priced, the cells known after its last round, the rounds and gains. */
    public static final class Vein {
        public final String item;
        public final int[] anchor;
        final Set<Long> cells = new HashSet<>();
        int rounds;
        int lastGain = -1;
        int gained;

        Vein(String item, int[] anchor) {
            this.item = item;
            this.anchor = anchor.clone();
        }

        public int rounds() { return rounds; }
        public int lastGain() { return lastGain; }
        public int gained() { return gained; }
        public boolean has(int x, int y, int z) { return cells.contains(cell(x, y, z)); }
        public String at() { return anchor[0] + " " + anchor[1] + " " + anchor[2]; }
    }

    private final List<Vein> veins = new ArrayList<>();

    /** The order's first start: no rounds counted yet. */
    public synchronized void clear() { veins.clear(); }

    /**
     * The vein a short end at {@code at} belongs to: one of the item whose known cells hold {@code at}, or whose anchor is
     * within {@code reach} of it; else a new one anchored there.
     */
    public synchronized Vein of(String item, int[] at, int reach) {
        for (Vein v : veins) {
            if (!v.item.equals(item)) continue;
            if (v.has(at[0], at[1], at[2]) || dist(v.anchor, at) <= reach) return v;
        }
        Vein v = new Vein(item, at);
        veins.add(v);
        return v;
    }

    /** A round ended on {@code v}: {@code got} gained, {@code left} the cells still known. */
    public synchronized void round(Vein v, int got, List<int[]> left) {
        v.rounds++;
        v.lastGain = got;
        v.gained += Math.max(0, got);
        v.cells.clear();
        for (int[] c : left) v.cells.add(cell(c[0], c[1], c[2]));
    }

    /** The vein whose known cells hold x y z (a dig to one of them refused); null: none. */
    public synchronized Vein holding(int x, int y, int z) {
        for (Vein v : veins) if (v.has(x, y, z)) return v;
        return null;
    }

    /** The vein is done with (held, or none of it known): forgotten. */
    public synchronized void forget(Vein v) { veins.remove(v); }

    public synchronized int size() { return veins.size(); }

    static long cell(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);   // structural: BlockPos.asLong's packing
    }

    static double dist(int[] a, int[] b) {
        double dx = a[0] - b[0], dy = a[1] - b[1], dz = a[2] - b[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
