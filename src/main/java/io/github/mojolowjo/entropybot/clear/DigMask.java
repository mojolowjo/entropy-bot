package io.github.mojolowjo.entropybot.clear;

import io.github.mojolowjo.entropybot.Quiet;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which cells of a dig's box (or of its list) may be broken: not a container, a built block (unless forced), bedrock, a cell in
 * a safe area or a protect box ({@link Fence}), a hazard, a block with water or lava above or beside it, nor an ore the dig
 * leaves in place. An exception while deciding a cell refuses it and is counted ({@link #errors}, the first one kept in
 * {@link #firstError}). Pure (JUnit: DigMaskTest); commands/SmallDig feeds it the live {@link ClearWorld}.
 */
public final class DigMask {
    /** The guard's per-cell veto: null when the cell may be dug, else why not ("safe area", "protect box home"). */
    public interface Fence {
        String refuse(int x, int y, int z);
    }

    /** What the mask says about one cell. Only {@link #DIG} is broken. */
    public enum Verdict {
        /** a block that may be broken */
        DIG,
        /** air or a liquid: nothing to break (liquids are the water round's) */
        EMPTY,
        /** not in the box */
        OUTSIDE,
        /** a block entity, a built block (unless force), Baritone's avoid list */
        PROTECTED,
        /** bedrock, barriers */
        UNBREAKABLE,
        /** in a safe area or a protect box */
        FENCED,
        /** lava, fire, magma... (ClearRules.HAZARD_RE) */
        HAZARD,
        /** water or lava above or beside it (opening it would let the liquid in) */
        WATER,
        /** an ore, left for the owner (without "ores") */
        ORE,
        /** deciding threw: refused (fail-closed) */
        ERROR
    }

    public final ClearBox box;
    public final boolean force, keepOres;
    private final Fence fence;

    /** The exceptions. */
    public final java.util.concurrent.atomic.AtomicLong errors = new java.util.concurrent.atomic.AtomicLong();
    public volatile String firstError;

    public DigMask(ClearBox box, boolean force, boolean keepOres, Fence fence) {
        this(box, force, keepOres, fence, null);
    }

    /**
     * 0.30.0 (P2): an explicit cell list ({@code ClearJob.Options.only}: the staircase quarry, a surface dig). The box is
     * the list's bounding box ({@link #onlyBox}); a cell of the box that is not listed is {@link Verdict#OUTSIDE}, never
     * broken. only null: the whole box.
     */
    public DigMask(ClearBox box, boolean force, boolean keepOres, Fence fence, Set<Long> only) {
        this.box = box;
        this.force = force;
        this.keepOres = keepOres;
        this.fence = fence;
        this.only = only == null ? null : Set.copyOf(only);
    }

    /** The listed cells ({@link #packed}), or null for a whole box. */
    public final Set<Long> only;

    /** The packed cells of an only list (null or empty: null). */
    public static Set<Long> onlyCells(List<Pos> cells) {
        if (cells == null || cells.isEmpty()) return null;
        Set<Long> s = new java.util.HashSet<>();
        for (Pos p : cells) s.add(packed(p.x(), p.y(), p.z()));
        return s;
    }

    /** The bounding box of an only list (what the air fill covers), or null for none. */
    public static ClearBox onlyBox(List<Pos> cells) {
        return cells == null || cells.isEmpty() ? null : ClearBox.around(cells);
    }

    /** May x y z be broken? Never throws. */
    public boolean allows(ClearWorld w, int x, int y, int z) { return safe(w, x, y, z) == Verdict.DIG; }

    private Verdict safe(ClearWorld w, int x, int y, int z) {
        try {
            return verdict(w, x, y, z);
        } catch (RuntimeException e) {
            errors.incrementAndGet();
            if (firstError == null) firstError = x + " " + y + " " + z + ": " + e;
            return Verdict.ERROR;
        }
    }

    /** The rule for one cell (may throw on a broken world; {@link #allows} catches). */
    public Verdict verdict(ClearWorld w, int x, int y, int z) {
        if (!box.contains(x, y, z)) return Verdict.OUTSIDE;
        if (only != null && !only.contains(packed(x, y, z))) return Verdict.OUTSIDE;
        // 0.30.2 (trial 8 snow): only true air (and cave air) is EMPTY; a 1-layer snow, grass or a flower (no collision,
        // not air) falls through to DIG, as Baritone's own bsi sees it as a block to break. Checked: this was already so,
        // so the surface face-box pause (outOfBounds -> assemble null) is not explained by snow layers being EMPTY here.
        if (w.air(x, y, z)) return Verdict.EMPTY;
        if (w.fluid(x, y, z)) return liquidBlock(w, x, y, z) ? Verdict.EMPTY : Verdict.WATER;      // waterlogged: a block stands there
        if (w.unbreakable(x, y, z)) return Verdict.UNBREAKABLE;
        if (w.blockEntity(x, y, z)) return Verdict.PROTECTED;            // never, force or not
        if (w.builtBlock(x, y, z) && !force) return Verdict.PROTECTED;
        if (w.avoided(x, y, z)) return Verdict.PROTECTED;
        if (fence != null && fence.refuse(x, y, z) != null) return Verdict.FENCED;
        if (ClearRules.hazard(w.name(x, y, z))) return Verdict.HAZARD;
        if (ClearEngine.nextToLiquid(w, x, y, z)) return Verdict.WATER;
        if (keepOres && w.ore(x, y, z)) return Verdict.ORE;
        return Verdict.DIG;
    }

    /** A plain liquid block (water, lava, a mod fluid), not a waterlogged block: its name is the fluid's. */
    public static boolean liquidBlock(ClearWorld w, int x, int y, int z) {
        String n = w.name(x, y, z), k = w.fluidKind(x, y, z);
        if (n.equals("water") || n.equals("lava")) return true;
        return k != null && (n.equals(k) || n.equals(ClearRules.blockName(k)));
    }

    /** The liquid cell above or beside x y z (the order of {@link ClearEngine#nextToLiquid}), or null. */
    public static Pos liquidNext(ClearWorld w, int x, int y, int z) {
        int[][] sides = { { 0, 1, 0 }, { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0, 0, -1 } };
        for (int[] s : sides) {
            if (w.fluid(x + s[0], y + s[1], z + s[2])) return new Pos(x + s[0], y + s[1], z + s[2]);
        }
        return null;
    }

    /** What the box still holds, by verdict, with a few example cells each (the end report). */
    public static final class Leftover {
        public final Map<Verdict, Integer> counts = new EnumMap<>(Verdict.class);
        public final Map<Verdict, List<Pos>> examples = new EnumMap<>(Verdict.class);
        /** the liquid next to the first WATER cell (what "blocked by water at x y z" names), or null */
        public Pos liquid;
        public String liquidKind;
        /** the WATER cells (for the water round's skip list), at most {@link #MAX_WATER} */
        public final Map<String, String> waterCells = new LinkedHashMap<>();
        public static final int MAX_WATER = 200; // structural
        public static final int MAX_EXAMPLES = 3; // structural

        public int count(Verdict v) {
            return counts.getOrDefault(v, 0);
        }

        /** Blocks the builder could still have broken: DIG left over (it did not reach them). */
        public int unreachable() {
            return count(Verdict.DIG);
        }

        void add(Verdict v, int x, int y, int z) {
            counts.merge(v, 1, Integer::sum);
            List<Pos> l = examples.computeIfAbsent(v, k -> new ArrayList<>());
            if (l.size() < MAX_EXAMPLES) l.add(new Pos(x, y, z));
        }
    }

    /** The end re-scan: every non-empty cell of the box by verdict. Exceptions count as ERROR (and in {@link #errors}). */
    public Leftover leftover(ClearWorld w) {
        Leftover out = new Leftover();
        for (int y = box.y2(); y >= box.y1(); y--) {
            for (int x = box.x1(); x <= box.x2(); x++) {
                for (int z = box.z1(); z <= box.z2(); z++) {
                    Verdict v = safe(w, x, y, z);
                    if (v == Verdict.EMPTY || v == Verdict.OUTSIDE) continue;
                    out.add(v, x, y, z);
                    if (v == Verdict.WATER) {
                        if (out.waterCells.size() < Leftover.MAX_WATER) out.waterCells.put(Pos.key(x, y, z), ClearEngine.NEXT_TO_LIQUID);
                        if (out.liquid == null) {
                            try {
                                out.liquid = liquidNext(w, x, y, z);
                                if (out.liquid == null && w.fluid(x, y, z)) out.liquid = new Pos(x, y, z);     // waterlogged itself
                                if (out.liquid != null) out.liquidKind = w.fluidKind(out.liquid.x(), out.liquid.y(), out.liquid.z());
                            } catch (RuntimeException caught) { Quiet.warn("DigMask.leftover failed, carrying on with the fallback", caught); }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The cells that may be broken now, the top ones first. */
    public List<int[]> digCells(ClearWorld w) {
        List<int[]> out = new ArrayList<>();
        for (int y = box.y2(); y >= box.y1(); y--) for (int x = box.x1(); x <= box.x2(); x++) for (int z = box.z1(); z <= box.z2(); z++)
            if (safe(w, x, y, z) == Verdict.DIG) out.add(new int[]{x, y, z});
        return out;
    }

    /** A cell as one long (26 bits x, 26 bits z, 12 bits y). */
    public static long packed(int x, int y, int z) {
        return ((long) (x & 0x3ffffff) << 38) | ((long) (z & 0x3ffffff) << 12) | (y & 0xfff);
    }

}
