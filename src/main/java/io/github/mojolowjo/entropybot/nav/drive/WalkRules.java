package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.judge.HazardCells;
import io.github.mojolowjo.entropybot.aa.judge.HeartLoss;
import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.CostAdvisor;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * todo 2: the one place that says how our nav walks - the config and block rules, the drop cap by health, the jumps, the
 * hazard cells - used by the search that walks ({@link LiveRoute}) and by the search that prices ({@link NavPricing}), so a
 * walk is priced by the rules it is walked with. Also the two small facts both need: the cell a search starts from
 * ({@link #start}, Baritone's pathStart) and a path ended at the first cell of a walk's goal ({@link #endAt}).
 * Pure (JUnit: OneContextTest). Loader notes: none (the adapters read the player and the world).
 */
final class WalkRules {
    private WalkRules() {}

    /** The configs and the rules built for each (the search context wants rules built for its own config). */
    private static final NavConfig[] CONFIGS = new NavConfig[16];               // structural: parkour x breaks x under water x places
    private static final BlockRules[] RULESETS = new BlockRules[16];
    static {
        for (int i = 0; i < 16; i++) {                                        // structural: the four bits of index
            CONFIGS[i] = LiveRoute.config((i & 1) != 0, (i & 2) == 0, (i & 8) == 0, (i & 4) != 0);
            RULESETS[i] = new BlockRules(CONFIGS[i], BlockRules.Cells.NONE, (i & 4) != 0);   // S4: steering swims flowing water too
        }
    }

    private static int index(boolean parkour, boolean breaks, boolean places) {
        return (parkour ? 1 : 0) | (breaks ? 0 : 2) | (places ? 0 : 8) | (Tuning.i("steer.on") != 0 ? 4 : 0);   // structural: the CONFIGS index bits
    }

    /** The block rules of {@link #context} for these walk settings. */
    static BlockRules rules(boolean parkour, boolean breaks, boolean places) { return RULESETS[index(parkour, breaks, places)]; }

    /** One search's context: a walk's (LiveRoute) and a price's (NavPricing) are both made here and nowhere else. */
    static SearchContext context(BlockView view, BodySnapshot body, float health, CostAdvisor advisor, boolean parkour, boolean breaks, boolean places, AirBudget air) {
        int k = index(parkour, breaks, places);
        SearchContext c = new SearchContext(CONFIGS[k], RULESETS[k], view, body, advisor);
        // judgment step 4: no planned drop may leave under judge.keepHp (the task stack is the one brain, m0j 2026-12-16)
        c.maxFallHeightNoWater = io.github.mojolowjo.entropybot.aa.judge.DeathLine.maxDrop(c.maxFallHeightNoWater, health);
        c.placeBlockCost(Tuning.get("walk.placePenalty"));                    // step 1e: what a placement costs a walk, as Baritone's walks had it
        if (parkour && Tuning.i("nav.longJump") != 0) c.parkourReach = 5;     // structural: 4-block jumps (m0j 2026-11-29): a 4-air gap
        if (parkour && Tuning.i("nav.diagJump") != 0) c.diagJump = true;      // diagonal jumps (m0j 2026-11-29)
        c.air = air;                                                          // off-baritone step 3: the breath, the same for a price and its walk
        c.airLevels = Math.max(1, Tuning.i("nav.airBuckets"));
        return c;
    }

    /** Judgment step 6a: the cells where hearts went with no known cause, and their neighbours, cost judge.hazardCost times more. */
    static void hazards(Favoring f) {
        List<HeartLoss.Hazard> cells = HazardCells.get();
        if (cells.isEmpty()) return;
        double k = Tuning.get("judge.hazardCost");
        Set<Long> done = new HashSet<>();
        for (var h : cells)
            for (int dx = -1; dx <= 1; dx++)                // structural: the cell and its 26 neighbours
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        long hash = BetterBlockPos.longHash(h.x() + dx, h.y() + dy, h.z() + dz);
                        if (done.add(hash)) f.multiply(hash, k);
                    }
    }

    /** What a price also depends on beyond PriceStamp: a kept price is dropped when one of these changes. */
    static Map<String, Object> stamp(SearchContext c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("drop cap by health", c.maxFallHeightNoWater);
        m.put("parkourReach", c.parkourReach);
        m.put("diagJump", c.diagJump);
        m.put("under water", c.config.moves().pathUnderWater());
        m.put("air", c.air == null ? "not counted" : c.air.fixed());          // not the air left: that moves every tick under water (offer looks at it)
        StringBuilder cells = new StringBuilder();
        for (var h : HazardCells.get()) cells.append(h.x()).append(' ').append(h.y()).append(' ').append(h.z()).append("; ");   // not until when: that moves with every hurt
        m.put("hazard cells", cells.isEmpty() ? "" : cells + "x" + Tuning.get("judge.hazardCost"));
        return m;
    }

    /**
     * Baritone's PathingBehavior.pathStart: the cell a search starts from. Standing on a block's edge with nothing under the
     * feet cell: the nearest of the four closest cells that holds the body; in a jump: the cell below when that one stands.
     */
    static BetterBlockPos start(BlockRules rules, BlockView view, MoveDriver.Body b) {
        BetterBlockPos feet = b.feet();
        if (rules.canWalkOn(view, feet.x, feet.y - 1, feet.z)) return feet;
        if (!b.onGround()) return rules.canWalkOn(view, feet.x, feet.y - 2, feet.z) ? feet.below() : feet;   // structural: two below = in a jump
        List<BetterBlockPos> near = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) near.add(new BetterBlockPos(feet.x + dx, feet.y, feet.z + dz));
        near.sort(Comparator.comparingDouble(c -> sq(c.x + 0.5 - b.x()) + sq(c.z + 0.5 - b.z())));   // structural: cell centres
        for (int i = 0; i < 4; i++) {                                         // structural: Baritone's four closest
            BetterBlockPos c = near.get(i);
            if (Math.abs(c.x + 0.5 - b.x()) > 0.8 && Math.abs(c.z + 0.5 - b.z()) > 0.8) continue;   // structural: Baritone's reach of a sneak off an edge
            if (rules.canWalkOn(view, c.x, c.y - 1, c.z) && rules.canWalkThrough(view, c.x, c.y, c.z)
                    && rules.canWalkThrough(view, c.x, c.y + 1, c.z)) return c;
        }
        return feet;
    }

    /** Off-baritone step 1d: the feet are still where a route that was searched off the game thread starts: within a block of one of its first cells. */
    static boolean atStart(Path p, int[] feet) {
        if (p == null || p.positions().isEmpty()) return true;                // no route: the answer stands wherever the feet are
        for (BetterBlockPos c : p.positions().subList(0, Math.min(FIRST_CELLS, p.positions().size())))
            if (Math.abs(c.x - feet[0]) <= 1 && Math.abs(c.y - feet[1]) <= 1 && Math.abs(c.z - feet[2]) <= 1) return true;
        return false;
    }

    private static final int FIRST_CELLS = 3;                                 // structural: a route's start, for a body that bobs or slides a little

    private static double sq(double v) { return v * v; }

    /** The path as this walk drives it: ended at its first cell in {@code end} (the whole path when it enters it nowhere). */
    static Path endAt(Path p, Goal end) {
        List<BetterBlockPos> cells = p.positions();
        for (int i = 0; i < cells.size() - 1; i++) {
            BetterBlockPos c = cells.get(i);
            if (end.isInGoal(c.x, c.y, c.z)) return Path.of(cells.subList(0, i + 1), p.steps().subList(0, i), end);
        }
        return Path.of(cells, p.steps(), end);
    }
}
