package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.HashMap;
import java.util.Map;

/**
 * Judgment step 9 (m0j 2026-12-05 question 6: "respawn and tell; a death is a fact, not a ban; 2 deaths on one order =
 * say and stop"; 2026-12-16 decision 6: "ask when the walk back is long or the bag was valuable, carry on otherwise").
 * After the respawn the adapter hands in what the death cost: the walk back from the respawn point to where it died, and
 * the gear pieces (tools, weapons, armour: the item data's gear worth) the bag no longer holds. The answer:
 * <ul>
 * <li>{@link Call#STOP}: the {@code judge.deathsPerOrder}th death on the same order: say it, the line pauses.</li>
 * <li>{@link Call#ASK}: the walk back is {@code judge.deathFarBlocks} or more (or another dimension), or
 *     {@code judge.deathGear} gear pieces or more were lost: the line pauses and m0j says (aa resume, aa skip, aa clear).</li>
 * <li>{@link Call#CARRY_ON}: said, the order goes on from what it has.</li>
 * </ul>
 *
 * <p>Pure (JUnit: DeathsTest). Loader notes: none (the adapter reads isDeadOrDying, respawn(), the last damage source, the
 * bag before and after, and the positions).
 */
public final class Deaths {
    public enum Call { CARRY_ON, ASK, STOP }

    public record Verdict(Call call, String why) {}

    private final Map<String, Integer> perOrder = new HashMap<>();

    public static int perOrderLimit() { return Tuning.i("judge.deathsPerOrder"); }
    public static double farBlocks() { return Tuning.get("judge.deathFarBlocks"); }
    public static int gearLimit() { return Tuning.i("judge.deathGear"); }

    /**
     * One death. {@code order}: the order it died on (null: none ran); {@code walkBack}: blocks from the respawn point to
     * the death spot, -1 another dimension or not known; {@code gearLost}: gear pieces the bag lost; {@code cause}: the
     * game's words for it.
     */
    public Verdict died(String order, double walkBack, int gearLost, String cause) {
        String what = "died" + (cause == null || cause.isBlank() ? "" : " (" + cause + ")");
        int n = order == null ? 0 : perOrder.merge(order, 1, Integer::sum);
        if (order != null && n >= perOrderLimit())
            return new Verdict(Call.STOP, what + ": " + n + " deaths on order " + order + "; I stop here (aa resume to try again, aa skip to drop it, aa clear to clear all)");
        boolean far = walkBack < 0 || walkBack >= farBlocks();
        boolean dear = gearLost >= gearLimit();
        if (order != null && (far || dear))
            return new Verdict(Call.ASK, what + "; " + (far ? (walkBack < 0 ? "the way back is in another dimension or not known" : "the way back is " + Math.round(walkBack) + " blocks") : "")
                    + (far && dear ? " and " : "") + (dear ? gearLost + " gear piece" + (gearLost == 1 ? "" : "s") + " lost" : "")
                    + ". Go back on? (aa resume carries on, aa skip drops order " + order + ", aa clear clears all)");
        return new Verdict(Call.CARRY_ON, what + (order == null ? "" : "; carrying on with " + order + " from what I have"));
    }

    /** Orders that left the line: their deaths go (an order given again starts from none). */
    public void retain(java.util.Collection<String> open) { perOrder.keySet().retainAll(open); }
}
