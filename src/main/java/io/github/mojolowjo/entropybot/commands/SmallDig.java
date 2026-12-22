package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.clear.ClearBox;
import io.github.mojolowjo.entropybot.clear.ClearJob;
import io.github.mojolowjo.entropybot.clear.DigMask;
import io.github.mojolowjo.entropybot.clear.DigReport;
import io.github.mojolowjo.entropybot.clear.LeaseSet;
import io.github.mojolowjo.entropybot.guard.AreaType;
import io.github.mojolowjo.entropybot.guard.BreakPolicy;
import io.github.mojolowjo.entropybot.guard.GuardCore;
import io.github.mojolowjo.entropybot.guard.PolicyRuntime;
import io.github.mojolowjo.entropybot.take.TakePlan;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Off-baritone step 4: {@code dig} of a box or a list of cells (at most dig.maxCells): {@link DigMask} says which cells may go,
 * {@link TakeBlocks} breaks them, the top ones first, and picks up what falls; {@link DigReport} says how it ended, from the box
 * as it is then. One {@code Seq} step of the "clear" type. Game thread only. Loader notes: vanilla client reads through
 * {@code Clearing.LiveWorld}.
 */
final class SmallDig {
    private static final Logger LOG = LogUtils.getLogger();

    /** The step kind (a "clear" step that Clearing.step hands here). */
    static final String KIND = "smalldig";

    private static final int BEAT_TICKS = 20;                                  // structural: the break lease is renewed once a second

    private SmallDig() {}

    static final class State {
        ClearJob job;
        DigMask mask;
        final Clearing.LiveWorld world = new Clearing.LiveWorld();
        LeaseSet leases;
        /** the cells the mask allowed at the start, top first */
        List<int[]> cells = List.of();
        TakeBlocks take;
        long lastBeat;
        boolean done;
    }

    /** DigCommands, after its checks (areas, size, force): the lease now (a refusal is the reply), then the job. */
    static String start(Commands c, LocalPlayer p, ClearJob.Options o) {
        State s = new State();
        String err = prepare(s, p, o, c);
        if (err != null) return err;
        Seq.Step st = new Seq.Step("clear");
        st.kind = KIND;
        st.clear = o;
        st.state = s;
        Seq seq = new Seq(c.jobs, c.storage, s.job.label, List.of(st), "always");
        c.jobs.startSeq(seq, "always");
        c.jobs.job.holdOnFight = true;
        seq.setStatus(s.job.label + ": starting");
        return "started: " + s.job.label + " (" + s.cells.size() + " to break)";
    }

    /** The job, the mask, the cells and the break lease. Null or the error. */
    private static String prepare(State s, LocalPlayer p, ClearJob.Options o, Commands c) {
        s.world.set(p);
        s.job = ClearJob.start(o, null, null);
        s.job.standOk = Clearing.standCheck(c);
        ClearBox box = s.job.box;
        String dim = Storage.dim();
        boolean denied = GuardCore.DENIED_DIMS.contains(dim);
        Set<Long> fenced = new HashSet<>();
        try {
            var pol = Core.INSTANCE.guard.core.policy();
            for (int x = box.x1(); x <= box.x2(); x++) for (int y = box.y1(); y <= box.y2(); y++) for (int z = box.z1(); z <= box.z2(); z++)
                if (denied || pol.protectAt(dim, x, y, z) != null || pol.typeAt(dim, x, y, z) == AreaType.NO_BREAK) fenced.add(DigMask.packed(x, y, z));
        } catch (RuntimeException e) {
            return "error: couldn't read the guard's protect boxes: " + e;
        }
        s.mask = new DigMask(box, s.job.force, s.job.keepOres, (x, y, z) -> fenced.contains(DigMask.packed(x, y, z)) ? "protect box or safe area" : null, DigMask.onlyCells(o.only));
        s.cells = s.mask.digCells(s.world);
        s.leases = Clearing.newLeases();
        String le = s.leases.take(s.job.label, s.job.breakLeaseBox(), false, s.job.force);
        if (le != null) {
            s.leases.releaseAll();
            return le;
        }
        LOG.info("[entropybot] dig: {} - {} cells to break, {} fenced", box, s.cells.size(), fenced.size());
        return null;
    }

    static String run(Seq seq, Seq.Step st, LocalPlayer p) {
        if (!(st.state instanceof State s)) return "the dig was not set up";
        if (s.done) return "next";
        s.world.set(p);
        long now = seq.now();
        String le = beat(s, now);
        if (le != null) return end(seq, st, s, p, "the guard: " + le.replaceFirst("^error: ", ""));
        if (s.take == null) {
            if (s.cells.isEmpty()) return end(seq, st, s, p, null);
            PolicyRuntime.INSTANCE.setIntent(BreakPolicy.Intent.BUILD, "dig");
            s.take = TakeBlocks.start(p, new TakeBlocks.Job(TakePlan.Mode.TOP_DOWN, s.cells, b -> !b.isAir(), null, 0, null, true, true, s.job.label),
                    q -> s.mask.allows(s.world, q[0], q[1], q[2]));
        }
        Car.Status now1 = s.take.poll(p);
        if (now1.state() == Car.State.RUNNING) {
            seq.setStatus(s.job.label + ": " + s.take.taken() + " of " + s.cells.size() + " gone");
            return "wait";
        }
        return end(seq, st, s, p, null);
    }

    /** The lease, renewed once a second; a lease that died is taken again, and once more before giving up. Null or the error. */
    private static String beat(State s, long now) {
        if (now - s.lastBeat < BEAT_TICKS) return null;
        s.lastBeat = now;
        s.leases.beat();
        String le = s.leases.ensure();
        return le == null ? null : s.leases.ensure();
    }

    /** The end: the take and the lease let go, the box read again, the report. {@code stop}: an error that ended it, or null. */
    private static String end(Seq seq, Seq.Step st, State s, LocalPlayer p, String stop) {
        letGo(s, "the dig's end");
        int broke = 0;
        DigMask.Leftover left = null;
        try {
            s.world.set(p);
            for (int[] c : s.cells) if (s.world.air(c[0], c[1], c[2]) || s.world.fluid(c[0], c[1], c[2])) broke++;
            left = s.mask.leftover(s.world);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] dig: the box could not be read at the end", e);
            if (stop == null) stop = "couldn't read the box again: " + e;
        }
        TakePlan.End how = s.take == null ? TakePlan.End.DONE : s.take.end();
        String msg;
        if (stop != null) msg = "stopped: " + s.job.label + " - " + stop + " - broke " + broke;
        else if (how == TakePlan.End.NO_TOOL) msg = DigReport.noTool(s.job.label, broke, toolCell(s));
        else msg = DigReport.text(s.job.label, broke, left, how == TakePlan.End.DONE ? null : TakePlan.words(how) + ": " + s.take.why(), s.mask.errors.get());
        s.job.broken = broke;
        if (left != null) s.job.skip.putAll(left.waterCells);
        int leftN = left == null ? 0 : left.counts.values().stream().mapToInt(Integer::intValue).sum();
        st.cleared = new Clearing.Outcome(msg.startsWith("done"), broke, leftN, Map.of(), List.of(), msg);
        LOG.info("[entropybot] dig: {}", msg);
        seq.jobs.finish(msg);
        return "wait";
    }

    /** The name of the block no tool in the bag is for. */
    private static String toolCell(State s) {
        for (TakePlan.Dropped d : s.take.dropped()) if (d.kind() == TakePlan.End.NO_TOOL) return s.world.name(d.cell()[0], d.cell()[1], d.cell()[2]);
        return "a block there";
    }

    /** Clearing.ended: the job ended some other way (stop, death, an error). */
    static void ended(State s) { if (!s.done) letGo(s, "the job ended"); }

    private static void letGo(State s, String why) {
        s.done = true;
        if (s.take != null) {
            s.take.stop(why);
            PolicyRuntime.INSTANCE.setIntent(BreakPolicy.Intent.TRAVEL, "dig end");
        }
        s.leases.releaseAll();
    }
}
