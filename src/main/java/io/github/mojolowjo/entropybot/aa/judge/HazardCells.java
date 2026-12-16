package io.github.mojolowjo.entropybot.aa.judge;

import java.util.List;

/**
 * Judgment step 6a (stress test B1: "mark that spot as a hazard for nav"): the cells where hearts went with no known
 * cause ({@link HeartLoss#hazards}), handed from the brain's adapter to the route search, which prices each one and its
 * neighbours up by {@code judge.hazardCost} (soft: a route may still pass when there is no other). Kept in memory only,
 * for {@code judge.hazardS} seconds: not saved.
 *
 * <p>Pure (JUnit: HeartLossTest). Loader notes: none.
 */
public final class HazardCells {
    private HazardCells() {}

    private static volatile List<HeartLoss.Hazard> cells = List.of();

    /** The adapter's each sense: the hazards now. */
    public static void set(List<HeartLoss.Hazard> now) { cells = now == null ? List.of() : List.copyOf(now); }

    /** The hazards the route search prices up. */
    public static List<HeartLoss.Hazard> get() { return cells; }
}
