package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import net.minecraft.core.BlockPos;

/**
 * One block broken: from here when a side is in sight, else from the nearest place that sees one. Its drop is left. Pure (JUnit:
 * OwnHandTest). Loader notes: none here.
 */
final class DigPart extends HandPart {
    private static final int TRIES = 2;                                        // structural: a break that did not come off is tried once more

    private final BlockPos cell;
    private String name;
    private boolean breaking, walked;
    private int tries;

    DigPart(HandWorld w, BlockPos cell) {
        super(w);
        this.cell = cell;
    }

    @Override End tick(long now) {
        if (!w.loaded(cell)) return walkTo(HandWorld.For.NEAR, cell, "block", false, w.ticks(Tuning.i("interact.stuckTicks")), now);
        if (breaking) {
            var b = w.broke();
            if (b == null) { doing = "breaking " + what(cell); return null; }
            breaking = false;
            if (!b.ok() && ++tries >= TRIES) return end(Kind.BREAK, b.why(), cell);
        }
        if (w.air(cell)) return end(Kind.DONE, "broke " + (name == null ? "nothing, it was empty" : name) + " at " + at(cell), cell);
        name = w.name(cell);
        String no = w.breakNo(cell);
        if (no != null) return end(Kind.NOT_ALLOWED, "break refused at " + at(cell) + " (" + name + "): " + no, cell);
        if (!walking() && w.steady()) {
            if (w.see(cell, false) != null) {
                seen();
                String why = w.startBreak(cell);
                if (why == null) { breaking = true; doing = "breaking " + what(cell); }
                else if (!why.isEmpty()) return end(Kind.NOT_ALLOWED, why, cell);
                return null;
            }
            if (!walked) walked = true;
            else if (!notSeenHere()) return null;
            else if (refused.size() > 1) return end(Kind.NO_SIGHT, "no side of the " + name + " at " + at(cell) + " in sight from " + tried(), cell);
        }
        return walkTo(HandWorld.For.BREAK, cell, name, true, w.ticks(Tuning.i("interact.stuckTicks")), now);
    }

    @Override void letGo(String why) {
        super.letGo(why);
        if (breaking) w.stopBreak(why);
        breaking = false;
    }
}
