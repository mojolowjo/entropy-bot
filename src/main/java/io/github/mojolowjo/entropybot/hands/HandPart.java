package io.github.mojolowjo.entropybot.hands;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * One piece of hand work: a click on a block, a block placed, a block broken. It is ticked once a game tick while nothing else has
 * the bot; its clock stands still in between. Pure (JUnit: OwnHandTest). Loader notes: none.
 */
abstract class HandPart {
    static final int TPS = 20;                                                 // game fact: ticks a second
    private static final int WALK_TRIES = 2;                                   // structural: a walk that did not come off is tried once more
    private static final int LOOK_AGAIN = 5;                                   // structural: ticks for the body to come to rest before "not in sight" counts

    /** Why it ended. */
    enum Kind { DONE, GONE, NO_WAY, NOT_KNOWN, NO_SIGHT, STUCK, NOTHING, NOT_ALLOWED, NO_ITEM, NO_CELL, IN_WAY, UNDONE, TIME, BREAK, CALLED_OFF }

    /** The end: its kind, the line, and the cell it is about (null: none). */
    record End(Kind kind, String why, BlockPos cell) {
        boolean ok() { return kind == Kind.DONE; }
    }

    final HandWorld w;
    /** What it is doing. */
    String doing = "";
    /** The feet cells that turned out not to see the block. */
    final Set<BlockPos> refused = new HashSet<>();
    private HandWorld.Walk walk;
    private int walkTries, unseen;
    private boolean again;
    private BlockPos still;
    private long stillSince;

    HandPart(HandWorld w) { this.w = w; }

    /** One tick at {@code now} (this work's own clock); null: it goes on. */
    abstract End tick(long now);

    /** Something else has the bot, or the work is called off: let go of everything. */
    void letGo(String why) {
        if (walk != null) walk.cancel(why);
        walk = null;
        still = null;
    }

    static String at(BlockPos p) { return p.getX() + " " + p.getY() + " " + p.getZ(); }

    String what(BlockPos p) { return w.name(p) + " at " + at(p); }

    static String s(long ticks) { return String.format(Locale.ROOT, "%.0f s", ticks / (double) TPS); }

    static End end(Kind k, String why, BlockPos cell) { return new End(k, why, cell); }

    /**
     * The block is not in sight: walk to where it is. Null: it goes on (or the bot has arrived: look again next tick).
     * {@code name}: the block as it was; {@code dig}: a way may be dug to beside it.
     */
    End walkTo(HandWorld.For what, BlockPos p, String name, boolean dig, int stuck, long now) {
        if (walk == null) {
            if (!w.steady()) { doing = "landing"; return null; }
            still = null;
            walk = w.walk(what, p, refused, dig);
            if (walk == null) {
                return end(Kind.NO_SIGHT, (refused.isEmpty() ? "no stand within reach: no cell to stand in sees a side of the " : "no other cell to stand in sees a side of the ")
                        + name + " at " + at(p) + " (from " + at(w.feet()) + ", tried " + tried() + ")", p);
            }
        }
        HandWorld.Way way = walk.way();
        doing = walk.text();
        switch (way) {
            case RUNNING -> {
                BlockPos f = w.feet();
                // a step up or down in the same column is the same spot (bobbing in water)
                if (still == null || f.getX() != still.getX() || f.getZ() != still.getZ() || Math.abs(f.getY() - still.getY()) > 1) { still = f; stillSince = now; }
                if (now - stillSince < stuck) return null;
                letGo("stuck");
                return end(Kind.STUCK, "stuck " + s(stuck) + " short of the " + name + " at " + at(p) + " (feet " + at(f) + ")", p);
            }
            case STOPPED -> { return null; }
            case AGAIN -> { walk = null; return null; }
            case ARRIVED -> {
                walk = null;
                walkTries = 0;
                return null;
            }
            case NO_WAY -> {
                String why = walk.text();
                walk = null;
                return end(Kind.NO_WAY, "no path to the " + name + " at " + at(p) + " (" + (dig ? "breaking allowed; " : "") + why + ")", p);
            }
            case OVER -> {
                String why = walk.text();
                walk = null;
                return end(Kind.CALLED_OFF, "the walk to the " + name + " at " + at(p) + " was called off: " + why, p);
            }
            default -> {
                String why = walk.text();
                walk = null;
                if (++walkTries < WALK_TRIES) return null;
                return end(Kind.NOT_KNOWN, "could not get to the " + name + " at " + at(p) + ": " + why, p);
            }
        }
    }

    boolean walking() { return walk != null; }

    /** It stands where it should see the block and does not: a few ticks to come to rest, then this cell counts as tried. True: look for another. */
    boolean notSeenHere() {
        if (!w.steady() || ++unseen < LOOK_AGAIN) { doing = "looking"; return false; }
        unseen = 0;
        if (!refused.add(w.feet())) again = true;
        return true;
    }

    /** Two places tried, or one twice: no more of it. */
    boolean triedEnough() { return refused.size() > 1 || again; }

    void seen() { unseen = 0; }

    String tried() {
        if (refused.isEmpty()) return "none";
        StringBuilder b = new StringBuilder();
        for (BlockPos p : refused) b.append(b.isEmpty() ? "" : ", ").append(at(p));
        return b.toString();
    }
}
