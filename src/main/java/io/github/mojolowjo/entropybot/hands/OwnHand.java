package io.github.mojolowjo.entropybot.hands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.aa.moves.FactChange;
import io.github.mojolowjo.entropybot.aa.moves.JobHands;
import io.github.mojolowjo.entropybot.aa.moves.UseEnds;
import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/**
 * Off-baritone step 5: the bot's own hands behind {@link JobHands}: use a block, place blocks, place one near, break and click. One
 * piece of work at a time, moved on once a game tick when its state is asked for ({@link JobHands#tick} asks each tick, before the
 * driver acts on the next). A danger move holds it: it lets go, its clock stands still, and it goes on after; held longer than
 * {@code hands.waitS} it ends lost. Every end has a kind and says what, where, from where and with what in the hand.
 *
 * <p>Pure (JUnit: OwnHandTest, a fake {@link HandWorld}). Loader notes: BlockPos only; the game side is
 * {@code commands.HandsLive}.
 */
public final class OwnHand implements JobHands.Hand {
    /** The cells asked for a block "near me": what the place request makes of an item and a radius. */
    public interface NearAsk { PlaceCells.Ask of(String item, BlockPos feet, int radius); }

    private final HandWorld w;
    private final NearAsk near;
    private final Consumer<double[]> looker;

    private final Deque<HandPart> parts = new ArrayDeque<>();
    private Car.Status status;
    private HandPart.End end;
    private String name = "";
    private BlockPos useCell;
    private boolean useOwn;
    /** Ticks this work has had the bot; ticks it was held for in a row; the most it may take (under 0: no limit). */
    private long clock, held, limit;
    private long lastTick;

    public OwnHand(HandWorld w, NearAsk near, Consumer<double[]> looker) {
        this.w = w;
        this.near = near;
        this.looker = looker;
    }

    private static BlockPos pos(int[] c) { return new BlockPos(c[0], c[1], c[2]); }

    private static int[] cell(BlockPos p) { return p == null ? null : new int[]{p.getX(), p.getY(), p.getZ()}; }

    /** A new piece of work; false: no world, and it has its end. */
    private boolean begin(String name, int timeoutTicks) {
        if (status != null && status.state() == Car.State.RUNNING) cancel("replaced by " + name);
        parts.clear();
        this.name = name;
        end = null;
        useCell = null;
        useOwn = false;
        clock = held = 0;
        limit = timeoutTicks;
        lastTick = Long.MIN_VALUE;
        status = Car.Status.running("started " + name);
        if (w.present()) {
            w.touched();
            w.shutMenu();
            return true;
        }
        finish(HandPart.end(HandPart.Kind.CALLED_OFF, "no world", null));
        return false;
    }

    @Override public void start(List<int[]> dig, List<JobHands.Click> clicks, int timeoutTicks) {
        if (!begin("dig " + dig.size() + ", click " + clicks.size(), timeoutTicks * Math.max(1, dig.size() + clicks.size()))) return;
        for (int[] c : dig) parts.add(new DigPart(w, pos(c)));
        for (JobHands.Click c : clicks) parts.add(new UsePart(w, pos(c.on()), c.item(), false));
    }

    @Override public void startUse(int[] on) { startUse(on, io.github.mojolowjo.entropybot.clear.OwnStations.mineAt(on[0], on[1], on[2])); }

    /** {@code own}: the bot's own station: when no place to stand sees it, a way is dug to beside it. */
    void startUse(int[] on, boolean own) {
        if (!begin("use " + HandPart.at(pos(on)), JobHands.NO_CLOCK)) return;
        useCell = pos(on);
        useOwn = own;
        parts.add(new UsePart(w, useCell, null, own));
    }

    @Override public void startBuild(List<int[]> cells, List<String> items, int timeoutTicks, boolean replace) {
        if (!begin("place " + String.join(",", items), timeoutTicks)) return;
        PlaceWork p = new PlaceWork(w, cells.stream().map(OwnHand::pos).toList(), items.stream().map(OwnHand::id).toList(), replace);
        HandPart.End no = p.check();
        if (no != null) finish(no);
        else parts.add(p);
    }

    @Override public void startPlaceNear(String item, int radius, int timeoutTicks) { startPlaceNear(item, radius, timeoutTicks, List.of()); }

    /** {@code keepClear}: cells a later step uses; never picked. */
    @Override public void startPlaceNear(String item, int radius, int timeoutTicks, List<int[]> keepClear) {
        String it = id(item);
        if (!begin("place " + item + " near me", timeoutTicks)) return;
        List<BlockPos> keep = keepClear == null ? List.of() : keepClear.stream().map(OwnHand::pos).toList();
        String no = w.notABlock(it);
        if (no == null && w.count(it) < 1) no = "stage items: need 1 " + it.replaceFirst("^minecraft:", "") + ", the bag has 0";
        if (no != null) { finish(HandPart.end(HandPart.Kind.NO_ITEM, no, null)); return; }
        PlaceCells.Pick p = PlaceCells.pick(near.of(it, w.feet(), radius), w.cells(it),
                q -> keep.contains(q) ? "kept clear: a later step of the chain uses this cell" : w.placeNo(q),
                q -> keep.contains(q) ? "kept clear: a later step of the chain uses this cell" : w.breakNo(q));
        if (p.cells().isEmpty()) finish(HandPart.end(HandPart.Kind.NO_CELL, p.why(), null));
        else parts.add(new PlaceWork(w, p.cells(), it));
    }

    private static String id(String item) { return item.contains(":") ? item : "minecraft:" + item; }

    @Override public Car.Status status() {
        if (status == null) return Car.Status.failed("nothing started");
        if (status.state() == Car.State.RUNNING && w.tick() != lastTick) {
            lastTick = w.tick();
            try {
                step();
            } catch (RuntimeException e) {
                letGo("error");
                finish(HandPart.end(HandPart.Kind.CALLED_OFF, "error: " + e + " at " + io.github.mojolowjo.entropybot.Quiet.where(e), null));
            }
        }
        return status;
    }

    private void step() {
        if (!w.present()) { letGo("the world is gone"); finish(HandPart.end(HandPart.Kind.CALLED_OFF, "the world is gone", null)); return; }
        String by = w.held();
        if (by != null) {
            if (held++ == 0) letGo(by);
            status = Car.Status.running("waiting: " + by);
            if (held > w.ticks((int) JobHands.waitTicks())) {
                status = Car.Status.lost(by + " for " + HandPart.s(held) + " (" + name + ")");
                w.say(name + ": lost: " + status.why());
            }
            return;
        }
        held = 0;
        clock++;
        HandPart p = parts.peek();
        if (p == null) { finish(end != null ? end : HandPart.end(HandPart.Kind.DONE, "nothing to do", null)); return; }
        HandPart.End e = p.tick(clock);
        if (e == null) {
            if (limit >= 0 && clock > w.ticks((int) limit)) {
                letGo("out of time");
                finish(HandPart.end(HandPart.Kind.TIME, "timeout after " + HandPart.s(clock) + " (" + p.doing + ")", null));
            } else status = Car.Status.running(p.doing);
            return;
        }
        end = e;
        p.letGo("over");
        if (e.ok()) parts.poll();
        if (!e.ok() || parts.isEmpty()) finish(e);
        else status = Car.Status.running(e.why());
    }

    private void finish(HandPart.End e) {
        end = e;
        status = e.ok() ? Car.Status.done(e.why(), cell(e.cell())) : Car.Status.failed(e.why(), cell(e.cell()));
        parts.clear();
        w.say(name + ": " + (e.ok() ? "" : e.kind().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + ": ") + e.why() + " (" + clock + " ticks)");
        // the bot's own station that no way leads to is the next plan's fact, whatever the words are
        FactChange.Fact f = UseEnds.fact(cell(useCell), useOwn, e.kind() == HandPart.Kind.NO_WAY, e.why());
        if (f != null) FactChange.set(f);
    }

    /** The kind of the last end, or null while it runs. */
    HandPart.Kind kind() { return end == null || status.state() == Car.State.RUNNING ? null : end.kind(); }

    private void letGo(String why) {
        HandPart p = parts.peek();
        if (p != null) p.letGo(why);
        w.touch(null, false);
    }

    @Override public boolean reflexActive() { return w.present() && w.held() != null; }

    @Override public void cancel(String why) {
        letGo(why);
        parts.clear();
        status = null;
    }

    @Override public String verdict(String action, int[] c) {
        if (c == null || !w.present()) return "";
        BlockPos p = pos(c);
        String no = action.equals("break") ? w.breakNo(p) : w.placeNo(p);
        return "; guard (" + action + ") on " + w.name(p) + " at " + HandPart.at(p) + ": " + (no == null ? "allowed" : no);
    }

    /** A job's own look; never over a running piece of hand work, which has the head. */
    @Override public void look(double x, double y, double z) { if (status == null || status.state() != Car.State.RUNNING) looker.accept(new double[]{x, y, z}); }
}
