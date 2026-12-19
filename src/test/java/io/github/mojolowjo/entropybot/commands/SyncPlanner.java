package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.NeedChain;
import io.github.mojolowjo.entropybot.aa.PlanNodes;
import io.github.mojolowjo.entropybot.aa.Playbook;
import io.github.mojolowjo.entropybot.aa.brain.BatchWay;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * job-own-aside-worker (worlds run 4: OwnAskAsideTest never ran through the worker and the simulator priced every chain on
 * the tick, so neither saw the held -d amount the worker counted twice): the planner worker's path, synchronously, for the
 * simulators (SimGame, OrderLineSim). Each ask is resolved as the game resolves it - a PlannerSnapshot of the live World,
 * PlannerWorker.resolve on it (offThread: the frozen facts, the start bag), PlannerPort.check against the live World - and
 * asked again with the facts it read until the check holds (the port's fetch rounds), at most PlannerPort.ROUNDS rounds.
 * A check that finds a fact or the bag changed although nothing moved in between (the sim's world stands still while it
 * thinks) is a planner fault: said through {@code said} and kept in {@link #drops}, and that answer is taken (the game
 * takes it after planner.dropsBeforeTake rounds). A resolve that throws is said and resolved on the tick (the port's rule 7).
 */
public final class SyncPlanner implements BatchWay.Planner {
    private final Consumer<String> said;
    private final Map<String, Set<PlanNodes.Fact>> keys = new HashMap<>();
    private long version;
    /** Every drop the live check found (a planner fault in a world that stands still). */
    public final List<String> drops = new ArrayList<>();

    public SyncPlanner(Consumer<String> said) { this.said = said == null ? s -> { } : said; }

    /**
     * todo 5 (design 05: "the sim cannot show this bug" - the game's planner thinks for a moment while the bot walks, then
     * checks its answer against the world NOW; the sim answers at once on a world that stands still): with a delay, each
     * key's answer is kept and checked again, with PlannerPort.check, against the live World at the first ask of that key
     * at least {@code delayMs} later - what the game would have dropped after the bot moved. Said and kept in
     * {@link #lateDrops}, counted by field in {@link #lateFields}; the sim goes on with the fresh answer as before.
     */
    public SyncPlanner delay(java.util.function.LongSupplier msClock, long delayMs) {
        this.msClock = msClock;
        this.delayMs = delayMs;
        return this;
    }

    private java.util.function.LongSupplier msClock;
    private long delayMs;
    private record Held(PlannerWorker.Done done, long atMs) {}
    private final Map<String, Held> late = new HashMap<>();
    /** todo 5: the answers a late check found changed (the game's "re-planned while thinking"). */
    public final List<String> lateDrops = new ArrayList<>();
    /** todo 5: the late checks made, and the drops by changed fact's field. */
    public int lateChecks;
    public final Map<String, Integer> lateFields = new java.util.TreeMap<>();

    /** todo 5: a delay is set (the sim's tick asks before it reads the world for the late check). */
    public boolean delayed() { return msClock != null && delayMs > 0; }

    /** todo 5: the sim's tick - every kept answer at least the delay old is checked against the World now (the game's landing). */
    public void lateTick(NeedChain.World w) {
        if (msClock == null || delayMs <= 0) return;
        for (String key : new ArrayList<>(late.keySet())) lateCheck(key, w);
    }

    private void lateCheck(String key, NeedChain.World w) {
        if (msClock == null || delayMs <= 0) return;
        Held h = late.get(key);
        if (h == null || msClock.getAsLong() - h.atMs() < delayMs) return;
        late.remove(key);
        lateChecks++;
        List<String> changed = PlannerPort.check(h.done(), w, new HashMap<>());
        List<String> real = new ArrayList<>();
        for (String c : changed) if (!c.startsWith(PlannerPort.MISS)) real.add(c);
        if (real.isEmpty()) return;
        String field = PlannerPort.reason(real.get(0)).split(" ")[0];
        lateFields.merge(field, 1, Integer::sum);
        String line = "planner (sync, late check): " + key + ": dropped after " + (msClock.getAsLong() - h.atMs()) + " ms: " + real.get(0) + (real.size() > 1 ? " (+" + (real.size() - 1) + " more)" : "");
        lateDrops.add(line);
        said.accept(line);
    }

    @Override
    public NeedChain.Legs legs(String key, Playbook pb, Set<String> keptFuel, NeedChain.World w) { return ask(key, pb, keptFuel, null, w); }

    @Override
    public boolean ready(String key) { return false; }                 // never a thinking stand: the answer is there at once

    @Override
    public NeedChain.Chain own(String key, BatchWay.OwnAsk ask, NeedChain.World w) { return ask(key, null, Set.of(), ask, w).chain(); }

    private NeedChain.Legs ask(String key, Playbook pb, Set<String> kept, BatchWay.OwnAsk own, NeedChain.World w) {
        lateCheck(key, w);
        Set<PlanNodes.Fact> k = keys.computeIfAbsent(key, x -> new HashSet<>());
        PlannerWorker.Done d = null;
        boolean held = false;
        for (int round = 0; round < PlannerPort.ROUNDS && !held; round++) {
            Map<PlanNodes.Fact, Object> live = new HashMap<>();
            d = PlannerWorker.resolve(new PlannerWorker.Job(key, ++version, pb, kept == null ? Set.of() : Set.copyOf(kept), PlannerSnapshot.take(w, k, live, version, 0), own));
            if (d.error() != null) {
                said.accept("planner (sync): " + key + " could not be resolved off the tick (" + d.error() + "): resolved on the tick");
                if (own != null) return new NeedChain.Legs(own.resolve(w), Map.of(), -1);
                return NeedChain.keepingFuel(kept, () -> NeedChain.resolvePlaybookLegs(pb, w));
            }
            List<String> changed = PlannerPort.check(d, w, live);
            k.addAll(d.read().facts().keySet());
            held = changed.isEmpty();
            if (held) break;
            List<String> real = new ArrayList<>();
            for (String c : changed) if (!c.startsWith(PlannerPort.MISS)) real.add(c);
            if (!real.isEmpty()) {
                String line = "planner (sync): " + key + ": dropped on facts that did not move: " + real.get(0) + (real.size() > 1 ? " (+" + (real.size() - 1) + " more)" : "") + "; this answer is taken";
                drops.add(line);
                said.accept(line);
                held = true;
            }
        }
        if (!held) {
            String line = "planner (sync): " + key + ": still fetching facts after " + PlannerPort.ROUNDS + " rounds; the last answer is taken";
            drops.add(line);
            said.accept(line);
        }
        if (msClock != null && delayMs > 0 && !late.containsKey(key)) late.put(key, new Held(d, msClock.getAsLong()));
        d.read().runEffects(w.path());
        return d.legs();
    }
}
