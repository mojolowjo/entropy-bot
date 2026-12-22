package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import net.minecraft.core.BlockPos;

import java.util.Objects;

/**
 * A right click on a block: a table, a furnace, a chest, a bed, a lever (whatever is in the hand), or with an item (a hoe, seeds,
 * bone meal). It gets to where a side of the block is in sight and in reach (its real shape, not a full cube), turns the head and
 * clicks: at most {@code use.clicks} times. It worked when a menu opened or the block changed; with an item also when the block
 * over it or the item's count did. Never "I clicked": nothing seen is a named failure.
 *
 * <p>The bot's own station that no place to stand sees is dug to, never through. After a click the game took, the next one waits
 * the whole settle time: a second click on a menu that is just opening shuts it (0.39.z7). Pure (JUnit: OwnHandTest). Loader
 * notes: none here.
 */
final class UsePart extends HandPart {
    private final BlockPos on;
    private final String item;
    private final boolean dig;
    private String name;
    private static final int STARTS = 5;                                       // structural: the block may slip out of sight this often before a click (bobbing in water)

    private boolean clicking, walked;
    private int starts;
    private long stageAt, lastClick;
    private int clicks;
    private boolean taken, opened0;
    private int menu0, count0;
    private Object state0, above0;

    UsePart(HandWorld w, BlockPos on, String item, boolean dig) {
        super(w);
        this.on = on;
        this.item = item;
        this.dig = dig;
    }

    @Override End tick(long now) {
        int stuck = w.ticks(Tuning.i("interact.stuckTicks"));
        if (!w.loaded(on)) {
            clicking = false;
            return walkTo(HandWorld.For.NEAR, on, name == null ? "block" : name, false, stuck, now);
        }
        if (clicking) return click(now);
        if (clicks > 0) {                                                      // it was held right after a click: that click may have done it
            End did = did(now);
            if (did != null) return did;
        }
        String is = w.name(on);
        if (name == null && !w.air(on)) name = is;
        if (w.air(on) || !is.equals(name)) return end(Kind.GONE, "the " + (name == null ? "block" : name) + " at " + at(on) + " is gone: the block there is " + is + " now", on);
        if (!walking() && w.steady()) {
            if (w.see(on, item != null) != null) {
                if (++starts > STARTS) return end(Kind.NO_SIGHT, "the " + name + " at " + at(on) + " slipped out of sight " + STARTS + " times before a click (from " + at(w.feet()) + ")", on);
                start(now);
                return click(now);
            }
            if (!walked) walked = true;
            else if (!notSeenHere()) return null;
            else if (triedEnough()) return end(Kind.NO_SIGHT, "no side of the " + name + " at " + at(on) + " in sight from " + tried(), on);
        }
        return walkTo(item == null ? HandWorld.For.USE : HandWorld.For.CLICK, on, name, dig, stuck, now);
    }

    private void start(long now) {
        clicking = true;
        w.touched();                                                           // an earlier click is not this one's
        stageAt = now;
        clicks = 0;
        taken = false;
        menu0 = w.menu();
        opened0 = w.screen();
        state0 = w.state(on);
        above0 = w.state(on.above());
        count0 = item == null ? 0 : w.count(item);
    }

    /** What the clicks did, or null: nothing yet. */
    private End did(long now) {
        if (w.menu() != menu0 || w.screen() != opened0) return end(Kind.DONE, "opened " + what(on) + " (" + clicks + (clicks == 1 ? " click, " : " clicks, ") + (now - stageAt) + " ticks at it)", on);
        if (!Objects.equals(w.state(on), state0)) return end(Kind.DONE, "used " + name + " at " + at(on) + ": " + state0 + " -> " + w.state(on), on);
        if (item != null && !Objects.equals(w.state(on.above()), above0)) return end(Kind.DONE, "used " + item + " on " + what(on) + ": over it " + above0 + " -> " + w.state(on.above()), on);
        if (item != null && w.count(item) != count0) return end(Kind.DONE, "used " + item + " on " + what(on) + ": " + count0 + " -> " + w.count(item) + " in the bag", on);
        return null;
    }

    private End click(long now) {
        var t = w.touched();
        if (t != null && t.clicked()) {
            clicks++;
            lastClick = now;
            taken = t.taken();
        }
        if (clicks > 0) {
            End did = did(now);
            if (did != null) return did;
        } else if (!Objects.equals(w.state(on), state0)) {
            clicking = false;                                                  // it changed by itself (a chest shut, a furnace lit): look again
            return null;
        }
        int settle = w.ticks(Tuning.i("use.settleTicks")), max = Tuning.i("use.clicks");
        long since = now - lastClick;
        String hand = "in hand " + w.inHand() + ", from " + at(w.feet());
        if (clicks >= max && since >= settle) return end(Kind.NOTHING, "clicked " + clicks + " times, nothing opened and nothing changed (" + what(on) + ", " + hand + ")", on);
        if (now - stageAt > w.ticks(Tuning.i("use.stageTicks"))) {
            return end(Kind.TIME, (clicks > 0 ? "clicked " + clicks + " times, nothing opened" : "the crosshair did not come onto it (on " + (t == null ? "nothing" : t.under()) + ")")
                    + " in " + s(now - stageAt) + " (" + what(on) + ", " + hand + ")", on);
        }
        if (item != null) {
            String no = w.take(item);
            if (no != null) return end(Kind.NO_ITEM, no + " (for " + what(on) + ")", on);
        }
        var aim = w.see(on, item != null);
        if (aim == null) {
            if (clicks > 0) { doing = "waiting for the click's answer"; return null; }
            clicking = false;
            return null;
        }
        seen();
        String no = w.standNo(w.feet());
        if (no != null) return end(Kind.NOT_ALLOWED, "stand refused at " + at(w.feet()) + " before click " + (clicks + 1) + " on " + what(on) + ": " + no, on);
        boolean go = clicks < max && (clicks == 0 || since >= (taken ? settle : w.ticks(Tuning.i("use.gapTicks"))));
        doing = clicks == 0 ? "turning to " + what(on) : "clicked " + what(on) + " " + clicks + (clicks == 1 ? " time" : " times");
        w.touch(aim, go);
        return null;
    }

    @Override void letGo(String why) {
        var t = clicking ? w.touched() : null;
        if (t != null && t.clicked()) clicks++;
        super.letGo(why);
        clicking = false;
    }
}
