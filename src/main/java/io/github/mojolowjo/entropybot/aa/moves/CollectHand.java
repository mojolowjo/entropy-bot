package io.github.mojolowjo.entropybot.aa.moves;

import java.util.ArrayList;
import java.util.List;

/**
 * 0.39.z78 vein (owner 2026-10-27 via the manager, "a vein is not a chop"; RULES 17): which of Baritone's processes a
 * cut or collect runs on, and the words its own end gives the step. A tree (logs) and a station take run the fork's chop;
 * ore runs the fork's vein - only blocks in view, from the priced spot (it takes no spot: the step walks there first, on
 * the priced goal; Baritone picks the stand); any other block set runs the stock mine under the run lease (mineWith),
 * which ENDS when it knows none of the block ("none in sight (N blocks of the feet)" / "none in range") instead of its
 * explore. A thin adapter: the process decides, the step only says why it ended (rule 7). Pure (JUnit: CollectHandTest).
 */
public final class CollectHand {
    private CollectHand() {}

    /** The process a cut / collect runs on; {@code name} is what the step's lines call it. */
    public enum Hand {
        CHOP("chop"), VEIN("vein"), MINE("mine");

        public final String name;

        Hand(String name) { this.name = name; }
    }

    /** {@code component}: a station take (the chop's component whatever the block); {@code logs} / {@code ores}: every block of the set is one. */
    public static Hand of(boolean component, boolean logs, boolean ores) {
        if (component || logs) return Hand.CHOP;
        return ores ? Hand.VEIN : Hand.MINE;
    }

    /** The mine's own end: it knew none of the block in sight / in range (the fork's IMineProcess.lastEnd under a run lease). */
    public static boolean noneKnown(String mineEnd) {
        return mineEnd != null && (mineEnd.startsWith("none in sight") || mineEnd.startsWith("none in range"));
    }

    /**
     * The collect at its priced spot whose mine ended knowing none of the block ({@link #noneKnown}): the step's failure
     * text (the words of the explore watch it replaces, with the process's own end), the spot's near-collect fact said
     * ({@link FactChange#nearCollect}); null: another end, or no spot priced (the caller says the end as it is).
     */
    public static String mineNoneKnown(Step.Collect spot, String mineEnd, int[] feet, String what, int got, int want) {
        return mineNoneKnown(spot, mineEnd, feet, what, got, want, null);
    }

    /** job-sight: the sightings store's covered mark (x y z, why): true when newly marked. */
    @FunctionalInterface
    public interface Cover { boolean mark(int x, int y, int z, String why); }

    /**
     * As above; job-sight (run JAH 00:29): a "none in sight" end at a spot the chunk read called exposed marks it covered
     * in the store ({@code cover}) with that end - the planner re-prices once (a price fact, {@link FactChange#covered}),
     * now as a dig to it. Already marked (or no store): the near-collect fact as before, so it is not priced again per
     * re-sighting.
     */
    public static String mineNoneKnown(Step.Collect spot, String mineEnd, int[] feet, String what, int got, int want, Cover cover) {
        if (spot == null || spot.at() == null || !noneKnown(mineEnd)) return null;
        boolean sight = mineEnd.startsWith("none in sight");
        String why = what + ": Baritone's mine knows no " + spot.item() + (sight ? " in its sight (" + Step.Collect.MINE_SIGHT + " blocks of the feet)" : " in range")
                + " and ended (its end: " + mineEnd + ") - the priced spot " + spot.spot() + " (" + Math.round(spot.dist(feet)) + " m) is not what it goes for, got " + got + " of " + want;
        if (sight && cover != null && cover.mark(spot.at()[0], spot.at()[1], spot.at()[2], "none in sight: " + mineEnd)) {
            String marked = why + "; the spot " + spot.spot() + " marked covered (priced again once, as a dig to it)";
            FactChange.covered(spot.at(), marked);
            return marked;
        }
        FactChange.nearCollect(spot.item(), spot.at(), why);
        return why;
    }

    /**
     * The vein at the priced spot ended with none of it in view ("none in view", the fork's IVeinProcess.lastEnd) short of
     * the want: the step's failure text, the spot's near-collect fact said; null: another end or no spot (the chop's end
     * rules apply, ChopEnd).
     */
    public static String veinNoneInView(Step.Collect spot, String veinEnd, int[] feet, String what, int got, int want) {
        if (spot == null || spot.at() == null || veinEnd == null || !veinEnd.startsWith("none in view") || got >= want) return null;
        String why = what + ": Baritone's vein has no " + spot.item() + " in view at the priced spot " + spot.spot() + " (" + Math.round(spot.dist(feet))
                + " m from it; its end: " + veinEnd + "), got " + got + " of " + want;
        FactChange.nearCollect(spot.item(), spot.at(), why);
        return why;
    }

    // ---- todo 11: a collect takes the whole vein it was priced for ----

    /** todo 11: the world's answers about one cell, from the live read (TRUE / FALSE; null: not loaded, rule 15). */
    public interface VeinWorld {
        /** The cell holds a block of the collect's set that fair play lets the bot count (Mining.fairOk). */
        Boolean vein(int x, int y, int z);
        /** The cell is open (no collision: air, water, a plant), Nearby's exposed-face test. */
        Boolean open(int x, int y, int z);
    }

    /** todo 11: the start of the store's covered mark on a vein's next block behind stone (Nearby counts such a cell). */
    public static final String VEIN_MARK = "vein: ";

    /** The bound of one vein read (cells), whatever the reach: a structural guard on the read, not a price. */
    static final int VEIN_READ_CAP = 4096;   // structural: the read's own bound

    /** todo 11: the deepest cover column the next-block pick reads (deeper columns count as this deep). */
    static final int COVER_READ = 16;        // structural: a bound on the read, the planner prices any depth (Nearby.withCover)

    /** The vein's end words the new rule reads: "none in view" and the chop rules' "picked up K of N". */
    public static boolean shortEnd(String veinEnd) {
        return veinEnd != null && (veinEnd.startsWith("none in view") || veinEnd.contains("picked up"));
    }

    /**
     * todo 11: the cells of the vein still known: every cell of the set within {@code reach} of {@code at} and every cell
     * joined to those (26 neighbours, the fork's component rule), read through {@code w}.
     */
    public static List<int[]> veinLeft(VeinWorld w, int[] at, int reach) {
        List<int[]> out = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        for (int dx = -reach; dx <= reach; dx++) for (int dy = -reach; dy <= reach; dy++) for (int dz = -reach; dz <= reach; dz++) {
            if (dx * dx + dy * dy + dz * dz > reach * reach) continue;
            int x = at[0] + dx, y = at[1] + dy, z = at[2] + dz;
            if (Boolean.TRUE.equals(w.vein(x, y, z)) && seen.add(VeinRounds.cell(x, y, z))) q.add(new int[]{x, y, z});
        }
        while (!q.isEmpty() && out.size() < VEIN_READ_CAP) {
            int[] c = q.poll();
            out.add(c);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                int x = c[0] + dx, y = c[1] + dy, z = c[2] + dz;
                if (!seen.contains(VeinRounds.cell(x, y, z)) && Boolean.TRUE.equals(w.vein(x, y, z))) {
                    seen.add(VeinRounds.cell(x, y, z));
                    q.add(new int[]{x, y, z});
                }
            }
        }
        return out;
    }

    /** todo 11: a face of the cell is open (TRUE), all six closed (FALSE), none open and one not loaded (null). */
    static Boolean exposed(VeinWorld w, int[] c) {
        boolean unknown = false;
        for (int[] d : new int[][]{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            Boolean o = w.open(c[0] + d[0], c[1] + d[1], c[2] + d[2]);
            if (Boolean.TRUE.equals(o)) return true;
            if (o == null) unknown = true;
        }
        return unknown ? null : false;
    }

    /** todo 11: the closed cells straight over the cell up to the first open one (the dig column Nearby.withCover prices), at most COVER_READ. */
    static int coverOver(VeinWorld w, int[] c) {
        int d = 0;
        while (d < COVER_READ && !Boolean.TRUE.equals(w.open(c[0], c[1] + d + 1, c[2]))) d++;
        return d;
    }

    /** todo 11: the next block of a vein: an exposed one nearest the feet, else the buried one with the shortest dig column (then nearest). */
    record Next(int[] at, boolean exposed, int cover) {}

    static Next next(VeinWorld w, List<int[]> left, int[] feet) { return next(w, left, feet, null); }

    /** As above, {@code skip} (a walk that could not reach it) passed over while another block is known. */
    static Next next(VeinWorld w, List<int[]> left, int[] feet, int[] skip) {
        if (skip != null && left.size() > 1) {
            List<int[]> rest = new ArrayList<>();
            for (int[] c : left) if (c[0] != skip[0] || c[1] != skip[1] || c[2] != skip[2]) rest.add(c);
            if (!rest.isEmpty()) left = rest;
        }
        Next best = null;
        double bestD = Double.MAX_VALUE;
        for (int[] c : left) {
            if (!Boolean.TRUE.equals(exposed(w, c))) continue;
            double d = feet == null ? 0 : VeinRounds.dist(c, feet);
            if (d < bestD) { bestD = d; best = new Next(c, true, 0); }
        }
        if (best != null) return best;
        int bestCover = Integer.MAX_VALUE;
        for (int[] c : left) {
            int cov = coverOver(w, c);
            double d = feet == null ? 0 : VeinRounds.dist(c, feet);
            if (cov < bestCover || (cov == bestCover && d < bestD)) { bestCover = cov; bestD = d; best = new Next(c, false, cov); }
        }
        return best;
    }

    /**
     * todo 11 (coal game 2026-12-17: "collect 35 coal" took 1 of a vein of 17, "collect 34 coal" 0 of 34, the rest behind
     * stone, then the vein was held and the bot explored): a vein collect that ended short ({@link #shortEnd}) while blocks
     * of that vein are still known goes on by the next means - a price fact on the next block (an exposed one: walk to it;
     * a buried one: marked covered in the store through {@code cover}, the planner prices the dig to it), no try counted,
     * nothing held. The vein is held (the near-collect fact, today's) only when a round after the first gained nothing, at
     * {@code collect.veinRounds}, or when the store takes no mark; none of it known: the step ends with what it got (a
     * re-price, nothing to hold). Null: not this rule (no spot, the want met, another end, {@code collect.veinKeepsGoing 0}):
     * the old ends apply ({@link #veinNoneInView}, ChopEnd).
     */
    public static String veinShort(Step.Collect spot, String veinEnd, int[] feet, String what, int got, int want, VeinWorld w, Cover cover, VeinRounds rounds) {
        if (spot == null || spot.at() == null || got >= want || !shortEnd(veinEnd) || w == null || rounds == null) return null;
        if (io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinKeepsGoing") == 0) return null;
        return round(spot, what + ": took " + got + " (its end: " + veinEnd + ")", veinEnd, feet, got, w, cover, rounds, false);
    }

    /**
     * todo 11 addendum 1 (rerun C 05:27:45: "collect 29 coal" at -16 23 -62, the walk before the vein ended with the feet at
     * -17 22 -63, out of the walk's goal, and veinWalkShort held a vein of 29 known blocks): the walk ended with the feet
     * within {@code collect.veinReach} of the priced spot or of a known block of its vein - the vein starts from here (it
     * takes what is in view). False: not near, or {@code collect.veinKeepsGoing 0}.
     */
    public static boolean nearVein(Step.Collect spot, int[] feet, VeinWorld w) {
        if (spot == null || spot.at() == null || feet == null || w == null) return false;
        if (io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinKeepsGoing") == 0) return false;
        int reach = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinReach");
        if (VeinRounds.dist(spot.at(), feet) <= reach) return true;
        for (int[] c : veinLeft(w, spot.at(), reach)) if (VeinRounds.dist(c, feet) <= reach) return true;
        return false;
    }

    /**
     * todo 11 addendum 1 (rerun C 05:26:02: the walk to 0 38 -39 ended 10 m short, CALC_FAILED, and the vein was held): a
     * walk before the vein that ended short, not near the vein ({@link #nearVein}), is a round that gained 0 under the same
     * rule as a short vein ({@link #veinShort}): the first a price fact on the next known block, a second zero round in a
     * row the hold with its numbers. {@code collect.veinKeepsGoing 0} or no world read: {@link #veinWalkShort}, as before.
     */
    public static String veinWalkEnd(Step.Collect spot, int[] feet, String what, String baritone, VeinWorld w, Cover cover, VeinRounds rounds) {
        if (w == null || rounds == null || io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinKeepsGoing") == 0) return veinWalkShort(spot, feet, what, baritone);
        String end = "the walk to the priced spot ended " + Math.round(spot.dist(feet)) + " m from it" + (baritone == null || baritone.isEmpty() ? "" : " (" + baritone + ")");
        return round(spot, what + ": took 0 (" + end + ")", end, feet, 0, w, cover, rounds, true);
    }

    /**
     * todo 11: one round's end on the vein of {@code spot}: the next block's price fact, the hold, or "none left" (said).
     * {@code walk}: the round is a walk that ended short - it holds only after a round before it that gained 0 too (twice in
     * a row); a vein's own end holds on any later round that gained 0.
     */
    private static String round(Step.Collect spot, String head, String veinEnd, int[] feet, int got, VeinWorld w, Cover cover, VeinRounds rounds, boolean walk) {
        int reach = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinReach");
        List<int[]> left = veinLeft(w, spot.at(), reach);
        VeinRounds.Vein v = rounds.of(spot.item(), spot.at(), reach);
        int before = v.lastGain();               // -1: no round before
        rounds.round(v, got, left);
        int round = v.rounds();
        if (left.isEmpty()) {
            rounds.forget(v);
            String why = head + ", no known block of the vein at " + v.at() + " left (" + v.gained() + " taken in " + round + " round" + (round == 1 ? "" : "s") + "): priced again";
            FactChange.veinNext(spot.at(), why);
            return why;
        }
        int cap = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("collect.veinRounds");
        String hold = null;
        if (round > 1 && got <= 0 && (!walk || before == 0)) hold = (walk ? "two rounds in a row gained 0, the last: " : "last round gained 0 (") + veinEnd + (walk ? "" : ")");
        else if (round >= cap) hold = "collect.veinRounds " + cap + " reached";
        // review: a walk that could not reach the priced spot is not sent to that same spot again while another block is known
        Next n = hold == null ? next(w, left, feet, walk ? spot.at() : null) : null;
        if (n != null && !n.exposed()) {
            // a mark already there (an earlier round or order) stands: the planner prices the dig to it all the same
            if (cover == null) hold = "no store to mark the next block covered";
            else cover.mark(n.at()[0], n.at()[1], n.at()[2], VEIN_MARK + left.size() + " known blocks left behind stone (todo 11)");
        }
        if (hold != null) {
            rounds.forget(v);
            String why = head + "; vein at " + v.at() + " held after " + round + " round" + (round == 1 ? "" : "s") + ": " + hold + ", " + left.size() + " known block"
                    + (left.size() == 1 ? "" : "s") + " left, " + v.gained() + " taken";
            FactChange.nearCollect(spot.item(), spot.at(), why);
            return why;
        }
        String why = head + ", " + left.size() + " known block" + (left.size() == 1 ? "" : "s") + " of the vein left"
                + (n.exposed() ? ": walking to " + xyz(n.at()) + " next" : " behind stone: digging to " + xyz(n.at()) + " next (" + n.cover() + " block" + (n.cover() == 1 ? "" : "s") + " over it)")
                + " (round " + (round + 1) + " of at most " + cap + ")";
        if (n.exposed()) FactChange.veinNext(n.at(), why);
        else FactChange.covered(n.at(), why);
        return why;
    }

    /**
     * todo 11: a dig to a block of a counted vein was refused (keep-out, no-break, water or lava): the vein is held once,
     * with the reason; false: no counted vein holds that cell.
     */
    public static boolean digRefused(VeinRounds rounds, int x, int y, int z, String reply) {
        VeinRounds.Vein v = rounds == null ? null : rounds.holding(x, y, z);
        if (v == null) return false;
        rounds.forget(v);
        String why = "vein at " + v.at() + " held after " + v.rounds() + " round" + (v.rounds() == 1 ? "" : "s") + ": the dig to " + x + " " + y + " " + z + " was refused (" + reply + "), "
                + v.gained() + " taken";
        FactChange.nearCollect(v.item, v.anchor, why);
        return true;
    }

    private static String xyz(int[] c) { return c[0] + " " + c[1] + " " + c[2]; }

    /**
     * 0.39.z77 J2 E4, for the mine and (review of 4e5e57e1) the vein after its walk: Baritone's goal cells ({@code goals})
     * all more than {@code moved} (failures.moved) from the priced spot - it goes for other blocks, not the priced ones: the
     * step's failure text, the spot's near-collect fact said; null: no spot, no goal cell, or one near it (rule 15).
     */
    public static String targetAway(Step.Collect spot, java.util.List<int[]> goals, double moved, Hand hand, String what, int got, int want) {
        if (spot == null || !spot.targetAway(goals, moved)) return null;
        String why = what + ": Baritone's " + hand.name + " goes for blocks away from the priced spot " + spot.spot() + " (its " + goals.size() + " goal cell"
                + (goals.size() == 1 ? "" : "s") + " all more than failures.moved " + Math.round(moved) + " from it), got " + got + " of " + want;
        FactChange.nearCollect(spot.item(), spot.at(), why);
        return why;
    }

    /**
     * The walk to the priced spot before the vein ended with the feet not by it: the step's failure text, the spot's
     * near-collect fact said ({@code baritone}: Baritone's last word on the walk, null: none).
     */
    public static String veinWalkShort(Step.Collect spot, int[] feet, String what, String baritone) {
        String why = what + ": the walk to the priced spot " + spot.spot() + " before the vein ended " + Math.round(spot.dist(feet)) + " m from it"
                + (baritone == null || baritone.isEmpty() ? " (Baritone said nothing)" : " (" + baritone + ")") + ", got 0 of " + spot.n();
        FactChange.nearCollect(spot.item(), spot.at(), why);
        return why;
    }
}
