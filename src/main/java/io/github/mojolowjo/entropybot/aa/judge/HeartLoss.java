package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Judgment step 6a (plans/judgment-stress-test.md finding B1, m0j 2026-12-16 "build 6a and 6b"): hearts dropping and
 * the bot does not know why. The death line knows lava, fire and falls, the air budget knows water; a modpack has saws, crushing wheels, hot
 * fluids, radiation, cactus, berry bushes, magma, wither roses and gravel on the head. None is on a list, and none needs
 * to be: health that falls with no known cause is the fact.
 *
 * <p>Fed one sample per sense (health, the feet cell, and whether a known cause explains a drop: in lava or fire,
 * drowning, starving, a fall that just landed). It fires {@link DeathLine.Call#HURT} when the drops with no known cause
 * in the last {@code judge.lossWindowS} seconds add up to {@code judge.lossHp}, or any such drop leaves health at
 * {@code judge.keepHp} or under. The way out is back along the bot's own trail to the newest cell it passed with health
 * holding for {@code judge.steadyS} seconds before and after ({@link #steadySpot}); the spot where the hearts went is kept as a hazard for the route
 * search ({@link #hazards}) for {@code judge.hazardS} seconds.
 *
 * <p>Pure (JUnit: HeartLossTest, DeathLineBrainTest). Loader notes: none (the adapter reads LocalPlayer health, food,
 * fallDistance and the block position).
 */
public final class HeartLoss {
    /** One sense: when, health, the feet cell, and whether a known cause explains a drop since the last one. */
    record Sample(long t, float hp, int x, int y, int z, boolean known) {}

    /** A cell the hearts went at, kept until {@code until} (ms). */
    public record Hazard(int x, int y, int z, long until) {}

    private final ArrayDeque<Sample> window = new ArrayDeque<>();
    /** The trail of steady spots {x, y, z, t low, t high}, newest last (distinct cells, at most {@link #TRAIL}). */
    private final ArrayDeque<long[]> trail = new ArrayDeque<>();
    private final List<Hazard> hazards = new ArrayList<>();
    private Sample last;
    /** When health last fell (ms); -1 never. */
    private long lastDropAt = -1;
    private boolean firing;
    /** The steady cell the way back was given for this run of losses; reached = the run is over (no walking further back). */
    private int[] target;
    static final int JUMP = 8;   // structural: blocks between two senses that are a teleport or a respawn, not a walk

    static final int TRAIL = 16;  // structural: steady spots kept (the way back needs only the last few)

    public static double lossHp() { return Tuning.get("judge.lossHp"); }
    public static double lossWindowS() { return Tuning.get("judge.lossWindowS"); }
    public static double steadyS() { return Tuning.get("judge.steadyS"); }
    public static double hazardS() { return Tuning.get("judge.hazardS"); }

    /** One sense. {@code known}: a known cause (the death line's own, starving, a landed fall) explains a drop now. */
    public void sample(long now, float hp, int x, int y, int z, boolean known) {
        if (last != null && Math.abs(x - last.x()) + Math.abs(y - last.y()) + Math.abs(z - last.z()) > JUMP) reset();   // review: a teleport
        Sample s = new Sample(now, hp, x, y, z, known);
        if (target != null && target[0] == x && target[1] == y && target[2] == z) {   // review: back at the steady cell: this run is over
            window.clear();
            target = null;
            firing = false;
        }
        boolean dropped = last != null && hp < last.hp();
        if (dropped) {
            lastDropAt = now;
            // the cells of the last few seconds before a drop may be next to what hurt: not steady after all
            long from = now - (long) (steadyS() * 1000);                     // structural: s to ms
            while (!trail.isEmpty() && trail.peekLast()[3] >= from) trail.removeLast();
        } else if (lastDropAt < 0 || now - lastDropAt >= (long) (steadyS() * 1000)) {   // structural: s to ms
            long[] newest = trail.peekLast();
            if (newest == null || newest[0] != x || newest[1] != y || newest[2] != z) {
                trail.addLast(new long[]{x, y, z, now});
                if (trail.size() > TRAIL) trail.removeFirst();
            }
        }
        window.addLast(s);
        long from = now - (long) (lossWindowS() * 1000);                   // structural: s to ms
        while (window.size() > 1 && window.peekFirst().t() < from) window.removeFirst();
        last = s;
        hazards.removeIf(h -> h.until() < now);
    }

    /** The health lost with no known cause in the window. */
    public double unknownLoss() {
        double lost = 0;
        Sample prev = null;
        for (Sample s : window) {
            if (prev != null && s.hp() < prev.hp() && !s.known()) lost += prev.hp() - s.hp();
            prev = s;
        }
        return lost;
    }

    /**
     * The verdict now: {@link DeathLine.Call#HURT} with the way back ({@link DeathLine.Move#BACK_TO_STEADY}) when a steady
     * spot other than this cell is known, else with no move (say it). The first fire of a run of losses marks the cell.
     */
    public DeathLine.Verdict check(long now) {
        double lost = unknownLoss();
        boolean fires = last != null && (lost >= lossHp() || lost > 0 && last.hp() <= DeathLine.keepHp());
        if (!fires) {
            firing = false;
            target = null;
            return DeathLine.Verdict.NONE;
        }
        if (!firing) {
            firing = true;
            hazards.add(new Hazard(last.x(), last.y(), last.z(), now + (long) (hazardS() * 1000)));   // structural: s to ms
        }
        if (target == null) target = steadySpot();          // review: one way back per run of losses, not a cell further each time
        int[] back = target == null ? null : target.clone();
        String why = "losing hearts and I don't know why (" + round1(lost) + " health in " + Math.round(lossWindowS())
                + " s, health " + round1(last.hp()) + ")";
        return new DeathLine.Verdict(DeathLine.Call.HURT, back == null ? DeathLine.Move.NONE : DeathLine.Move.BACK_TO_STEADY,
                back == null ? why + "; no steady spot on my trail" : why + "; back to " + back[0] + " " + back[1] + " " + back[2]);
    }

    /** The newest steady spot on the trail that is not the cell the bot stands in; null when none. */
    public int[] steadySpot() {
        if (last == null) return null;
        for (Iterator<long[]> it = trail.descendingIterator(); it.hasNext(); ) {
            long[] c = it.next();
            int[] cell = {(int) c[0], (int) c[1], (int) c[2]};
            if (!(cell[0] == last.x() && cell[1] == last.y() && cell[2] == last.z()) && !hazardAt(cell)) return cell;
        }
        return null;
    }

    /** Review: a death, a respawn, a new dimension or a teleport: the trail and the losses start again (hazards stay). */
    public void reset() {
        window.clear();
        trail.clear();
        last = null;
        lastDropAt = -1;
        firing = false;
        target = null;
    }

    /** The cells to keep away from (the route search prices them up), newest last. */
    public List<Hazard> hazards() { return List.copyOf(hazards); }

    private boolean hazardAt(int[] c) {
        for (Hazard h : hazards) if (h.x() == c[0] && h.y() == c[1] && h.z() == c[2]) return true;
        return false;
    }

    private static String round1(double v) { return String.valueOf(Math.round(v * 10) / 10.0); }  // structural: one decimal
}
