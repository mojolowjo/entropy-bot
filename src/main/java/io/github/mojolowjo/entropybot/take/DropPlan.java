package io.github.mojolowjo.entropybot.take;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

/**
 * Off-baritone step 4: which drop of a job is picked up next. One still falling, or one a block just broken must still give,
 * is waited for; one without a way is left and said; nothing that fits in the bag is "bag full".
 *
 * <p>Written from our own Baritone fork's chop rules (LGPL-3, as is the mod). Pure (JUnit: DropPlanTest). Loader notes: none.
 */
public final class DropPlan {
    /** An item on the ground that belongs to the job. {@code still}: it lies; {@code fits}: the bag has room for it. */
    public record Drop(int id, int[] cell, double dist, boolean still, boolean fits) {}

    public enum Act { WAIT, GO, END, FULL }

    /** What to do; {@code drop}: where to go (GO only). */
    public record Next(Act act, Drop drop, String why) {}

    private final Map<Integer, String> given = new HashMap<>();
    private final long start, maxTicks, waitTicks;

    public DropPlan(long start, long maxTicks, long waitTicks) {
        this.start = start;
        this.maxTicks = maxTicks;
        this.waitTicks = waitTicks;
    }

    /** {@code lastBreak}: the tick of the job's last break. */
    public Next next(Collection<Drop> drops, long now, long lastBreak) {
        Drop best = null;
        boolean falling = false;
        int here = 0, full = 0;
        for (Drop d : drops) {
            if (given.containsKey(d.id())) continue;
            here++;
            if (!d.fits()) full++;
            else if (!d.still()) falling = true;
            else if (best == null || d.dist() < best.dist()) best = d;
        }
        if (here > 0 && full == here) return new Next(Act.FULL, null, full + " drop" + (full == 1 ? "" : "s") + " left, none fits in the bag");
        if (now - start > maxTicks && here > 0) return new Next(Act.END, null, here + " left, time is up");
        if (best != null) return new Next(Act.GO, best, null);
        if (falling || now - lastBreak < waitTicks) return new Next(Act.WAIT, null, null);
        return new Next(Act.END, null, given.isEmpty() ? null : given.size() + " left: " + given.values().iterator().next());
    }

    /** Leaves a drop where it is. */
    public void leave(int id, String why) { given.put(id, why); }
}
