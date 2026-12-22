package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.clear.Pos;
import io.github.mojolowjo.entropybot.guard.BreakPolicy;
import io.github.mojolowjo.entropybot.guard.PolicyRuntime;
import io.github.mojolowjo.entropybot.take.TakePlan;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One ore vein taken whole: the caving's and the tunnel's seen ore, an explore's gather, the per-ore {@code Step.MineAt} and
 * the mine verb's ore. The cells are the caller's; {@link TakeBlocks} breaks them and picks up what falls. Done when none of
 * the cells holds the block it held at the start; else it says why, and what is left. Client thread only. Loader notes:
 * vanilla block registry.
 */
final class VeinMine {
    private static final Logger LOG = LogUtils.getLogger();
    /** The vein being mined now (one at a time); the job's end stops it. */
    private static VeinMine active;

    private final List<int[]> cells = new ArrayList<>();
    private final Map<int[], String> was = new LinkedHashMap<>();
    private final Map<String, Integer> mined = new LinkedHashMap<>();
    private final String label;
    /** 0.39.z76 send-back 3 (rule 22): the walks may place (pillar, bridge); false inside an explore's gather. */
    private boolean allowPlace = true;
    private TakeBlocks take;
    private int broken;

    VeinMine(List<Pos> vein, String label) {
        for (Pos p : vein) cells.add(new int[]{p.x(), p.y(), p.z()});
        this.label = label;
    }

    boolean started() { return take != null; }

    int broken() { return broken; }

    int left() { return cells.size() - broken; }

    Map<String, Integer> mined() { return mined; }

    /** Null when it runs, else why it could not start. */
    String begin(LocalPlayer p) {
        Level level = p.level();
        Set<Block> kinds = new HashSet<>();
        for (int[] c : cells) {
            BlockPos q = new BlockPos(c[0], c[1], c[2]);
            if (!level.isLoaded(q) || level.getBlockState(q).isAir()) continue;
            was.put(c, id(level, q));
            kinds.add(level.getBlockState(q).getBlock());
        }
        if (was.isEmpty()) return "no block of the vein is there to mine (" + label + ")";
        PolicyRuntime.INSTANCE.setIntent(BreakPolicy.Intent.MINE, "vein");
        take = TakeBlocks.start(p, new TakeBlocks.Job(TakePlan.Mode.CELLS, List.copyOf(was.keySet()), st -> kinds.contains(st.getBlock()), null, 0, null, true, allowPlace, label),
                TakeBlocks.allowed(Core.INSTANCE.commands, level));
        active = this;
        return null;
    }

    private static String id(Level level, BlockPos q) { return BuiltInRegistries.BLOCK.getKey(level.getBlockState(q).getBlock()).toString(); }

    /** RUNNING while cells remain; DONE when none holds its block any more; FAILED with the take's own end. */
    Car.Status poll(LocalPlayer p) {
        Car.Status s = take.poll(p);
        count(p.level());
        if (s.state() == Car.State.RUNNING) return s;
        stop();
        if (broken >= was.size()) return Car.Status.done("ok: " + label + ": " + broken + " block" + (broken == 1 ? "" : "s") + " mined");
        return Car.Status.failed(s.why() + " (" + (was.size() - broken) + " of " + was.size() + " vein blocks left)");
    }

    /** The cells that hold another block now, by what they held. */
    private void count(Level level) {
        broken = 0;
        mined.clear();
        for (var e : was.entrySet()) {
            BlockPos q = new BlockPos(e.getKey()[0], e.getKey()[1], e.getKey()[2]);
            if (!level.isLoaded(q) || id(level, q).equals(e.getValue())) continue;
            broken++;
            mined.merge(e.getValue(), 1, Integer::sum);
        }
    }

    /** Ends the take; the policy intent goes back to travel. */
    void stop() {
        if (take != null) take.stop("the vein's end");
        PolicyRuntime.INSTANCE.setIntent(BreakPolicy.Intent.TRAVEL, "vein end");
        if (active == this) active = null;
    }

    /** A job ended or was stopped: a vein still mining stops (never silently: the log says so). */
    static void cancelActive(String why) {
        VeinMine v = active;
        if (v == null) return;
        LOG.info("[entropybot] vein: {} stopped: {}", v.label, why);
        v.stop();
    }

    // ---- the Seq glue: a vein step spliced into a mine or explore job ----

    static Seq.Step seqStep(List<Pos> vein, String label) { return seqStep(vein, label, true); }

    /** 0.39.z76 send-back 3 (rule 22: "no placing or running away inside an explore"): {@code allowPlace} false for an explore's gather. */
    static Seq.Step seqStep(List<Pos> vein, String label, boolean allowPlace) {
        Seq.Step s = new Seq.Step("veinmine");
        VeinMine v = new VeinMine(vein, label);
        v.allowPlace = allowPlace;
        s.state = v;
        return s;
    }

    static String step(Seq seq, Seq.Step st, LocalPlayer p) {
        if (!(st.state instanceof VeinMine v)) return "the vein step was not set up";
        if (!v.started()) {
            String bad = v.begin(p);
            if (bad != null) {
                st.cleared = new Clearing.Outcome(false, 0, v.cells.size(), Map.of(), List.of(), bad);
                return bad;
            }
            seq.setStatus(v.label);
            return "wait";
        }
        Car.Status s = v.poll(p);
        switch (s.state()) {
            case RUNNING -> { return "wait"; }
            case DONE -> {
                st.cleared = new Clearing.Outcome(true, v.broken(), 0, new LinkedHashMap<>(v.mined()), List.of(), s.why());
                return "next";
            }
            default -> {
                st.cleared = new Clearing.Outcome(false, v.broken(), v.left(), new LinkedHashMap<>(v.mined()), List.of(), s.why());
                return s.why();
            }
        }
    }
}
