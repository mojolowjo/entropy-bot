package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import net.minecraft.core.BlockPos;

/**
 * One block placed into a cell. What is in the cell goes first when it may (grass and thin snow give way by themselves); the bot
 * goes to where it sees a side to place against and is not in the way itself; it sneaks, so a block that opens takes the block.
 * Done when the block is there and stays: a server that takes it back is tried once more, then named. Pure (JUnit: OwnHandTest).
 * Loader notes: none here.
 */
final class PlacePart extends HandPart {
    private static final int UNDONE_TRIES = 2;                                 // structural: a block taken back is placed once more
    private static final int WAIT_FOR_MOB = 2 * TPS;                           // structural: a creature is given 2 s to walk off

    final BlockPos cell;
    final String item;
    private final boolean clear;
    private DigPart dig;
    private boolean walked;
    private long clickAt = -1, lastClick, thereSince = -1, mobSince = -1;
    private int clicks, undone;

    PlacePart(HandWorld w, BlockPos cell, String item, boolean clear) {
        super(w);
        this.cell = cell;
        this.item = item;
        this.clear = clear;
    }

    private String shown() { return item.replaceFirst("^minecraft:", "") + " at " + at(cell); }

    /** The block is there. */
    boolean there() { return w.loaded(cell) && w.holds(cell, item); }

    @Override End tick(long now) {
        int stuck = w.ticks(Tuning.i("interact.stuckTicks"));
        if (!w.loaded(cell)) return walkTo(HandWorld.For.NEAR, cell, "cell", false, stuck, now);
        var t = w.touched();
        if (clickAt >= 0 && t != null && t.clicked()) {
            clicks++;
            lastClick = now;
        }
        if (there()) {
            if (clicks == 0) return end(Kind.DONE, shown() + " was there already", cell);
            if (thereSince < 0) thereSince = now;
            doing = shown() + " is there, waiting whether it stays";
            return now - thereSince < w.ticks(Tuning.i("place.stayTicks")) ? null : end(Kind.DONE, "placed " + shown() + " (" + clicks + (clicks == 1 ? " click)" : " clicks)"), cell);
        }
        if (thereSince >= 0) {
            thereSince = -1;
            if (++undone >= UNDONE_TRIES) return end(Kind.UNDONE, "placed " + shown() + " " + undone + " times, undone by the server each time (a protected place?)", cell);
            clicks = 0;
            clickAt = -1;
        }
        if (!w.soft(cell) || dig != null) {
            if (dig == null) {
                if (!clear) return end(Kind.IN_WAY, at(cell) + ": holds " + w.name(cell) + ", which does not give way (the job did not ask to replace it)", cell);
                dig = new DigPart(w, cell);
            }
            End e = dig.tick(now);
            doing = dig.doing;
            if (e == null) return null;
            dig = null;
            if (!e.ok()) return e;
        }
        String no = w.placeNo(cell);
        if (no != null) return end(Kind.NOT_ALLOWED, at(cell) + ": refused: " + no, cell);
        if (w.count(item) < 1) return end(Kind.NO_ITEM, "no " + item.replaceFirst("^minecraft:", "") + " left in the bag for " + at(cell), cell);
        if (!w.supported(cell)) return end(Kind.NO_CELL, "nothing beside " + at(cell) + " to place against", cell);
        String who = w.inWay(cell, item);
        if (who != null && !who.equals(ME)) {
            if (mobSince < 0) mobSince = now;
            doing = "waiting for " + who + " to leave " + at(cell);
            return now - mobSince < WAIT_FOR_MOB ? null : end(Kind.IN_WAY, who + " stands in " + at(cell), cell);
        }
        mobSince = -1;
        if (!walking() && w.steady() && who == null) {
            var aim = w.seePlace(cell);
            if (aim != null) return click(aim, now);
            if (!walked) walked = true;
            else if (!notSeenHere()) return null;
            else if (refused.size() > 1) return end(Kind.NO_SIGHT, "no side to place " + shown() + " against in sight from " + tried(), cell);
        } else if (!walking() && w.steady()) {
            if (walked && !notSeenHere()) return null;                         // it stands in the cell: step aside
            walked = true;
            if (refused.size() > 1) return end(Kind.IN_WAY, "I stand in " + at(cell) + " and found no place beside it", cell);
        }
        clickAt = -1;
        return walkTo(HandWorld.For.PLACE, cell, "cell for " + item.replaceFirst("^minecraft:", ""), false, stuck, now);
    }

    /** {@link HandWorld#inWay}'s word for the bot itself. */
    static final String ME = "I";

    private End click(HandWorld.Aim aim, long now) {
        seen();
        if (clickAt < 0) clickAt = now;
        var t = w.touched();
        int max = Tuning.i("use.clicks");
        String how = "in hand " + w.inHand() + ", from " + at(w.feet()) + ", crosshair on " + (t == null ? "nothing" : t.under());
        if (clicks >= max && now - lastClick >= w.ticks(Tuning.i("use.settleTicks"))) return end(Kind.NOTHING, "clicked " + clicks + " times, " + shown() + " is not there (" + how + ")", cell);
        if (now - clickAt > w.ticks(Tuning.i("use.stageTicks"))) return end(Kind.TIME, "could not place " + shown() + " in " + s(now - clickAt) + " (" + clicks + " clicks, " + how + ")", cell);
        String no = w.take(item);
        if (no != null) return end(Kind.NO_ITEM, no + " (for " + at(cell) + ")", cell);
        no = w.standNo(w.feet());
        if (no != null) return end(Kind.NOT_ALLOWED, "stand refused at " + at(w.feet()) + " before placing " + shown() + ": " + no, cell);
        doing = "placing " + shown();
        w.touch(aim, clicks < max && (clicks == 0 || now - lastClick >= w.ticks(Tuning.i("use.gapTicks"))));
        return null;
    }

    @Override void letGo(String why) {
        super.letGo(why);
        if (dig != null) dig.letGo(why);
        clickAt = -1;
    }
}
