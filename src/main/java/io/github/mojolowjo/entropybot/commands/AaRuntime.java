package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.AaEscape;
import io.github.mojolowjo.entropybot.aa.AaScorer;
import io.github.mojolowjo.entropybot.aa.AaTree;
import io.github.mojolowjo.entropybot.aa.AaLadder;
import io.github.mojolowjo.entropybot.aa.IronOptions;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Inputs;
import io.github.mojolowjo.entropybot.aa.core.JobPort;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.Request;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.core.Tracer;
import io.github.mojolowjo.entropybot.sense.BrainState;
import io.github.mojolowjo.entropybot.sense.Feasibility;
import io.github.mojolowjo.entropybot.engine.Reflexes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.36.0 AA v0 (AA_PLAN 2-6, 8, 11; package P3): the thin game-side adapter of the new brain. Fills the Blackboard
 * from {@code SenseRuntime.sense()} (reused, not copied), implements {@link JobPort} over Chains/Jobs (AA's chain is
 * named {@value #CHAIN}; only AA starts and cancels it), is ticked from {@code Commands.tick} every 5 client ticks
 * (4 Hz; the sense snapshot every 10), writes the snapshot and decision files under {@code entropybot/aa/}, and turns
 * itself off after 10 tick errors in a minute (saying so in {@code aa status} and a whisper).
 *
 * <p>Loader notes: nothing of its own: the client tick through Commands (NeoForge ClientTickEvent.Post via Core;
 * Fabric END_CLIENT_TICK), LocalPlayer getters, our Chains/Jobs. No events, mixins, reflection or Baritone.
 */
public final class AaRuntime implements JobPort {
    private static final Logger LOG = LogUtils.getLogger();
    public static final String CHAIN = "aa";
    static long holdMs() { return Tuning.l("aaRuntime.holdMs"); }
    static int errorsPerMinuteOff() { return Tuning.i("aaRuntime.errorsPerMinuteOff"); }

    private final Commands c;
    final AaTree tree;
    final Blackboard bb;
    private final Tracer tracer = new Tracer();
    // AA round 2 C: the run ledger (runs.csv): one row per run, written when aa turns off or the world unloads
    private long runStartMs = -1, runPicks, runStuckHalts, runDeaths;
    private boolean runDead;
    private io.github.mojolowjo.entropybot.aa.brain.RunLedger.Marks runMarks = new io.github.mojolowjo.entropybot.aa.brain.RunLedger.Marks();
    private long runSwitches0, runPointless0, runPreempts0;
    private BrainState sensed;
    private long sensedTick = -1;
    private long seq, current = -1;
    private String currentChain, lastEnd;
    private long progress;
    /** AA_ROUND3 1: the escape's way-up option that runs (its failure is charged to it), and the Failures view. */
    private io.github.mojolowjo.entropybot.aa.Options.Option escapeOpt;
    private final io.github.mojolowjo.entropybot.aa.Options.OptionMemory wayMem = new io.github.mojolowjo.entropybot.aa.Options.OptionMemory();
    static final String WAYUP = "wayup";
    private int lastRestoreWork = -1;
    private String lastStep, lastJobStatus;
    private int lastBag = -1;
    private int[] lastPos;
    /**
     * 0.36.a6: the escape from under ground inside AA's task (AaEscape): pending (the stuck walk's end is settling), the
     * way that runs ("pillar" job / "climb": the way up's typed steps), the stuck end (the task's failure text if no
     * way out works), escapes in this task; the typed steps to go on with afterwards are {@code escapeResumeSteps}.
     */
    private boolean escapePending;
    private String escapeWay, escapeFail;
    private Object escapeJob;
    private int escapes;
    private long heldUntil, lastSnapshotAt, lastErrorAt, errorsThisMinute, minuteStart, errors;
    private String lastError, offReason;
    private int decisionLines;


    AaRuntime(Commands c) {
        this.c = c;
        this.tree = AaTree.build(new AaScorer());
        this.bb = new Blackboard(io.github.mojolowjo.entropybot.aa.brain.GameClock::ms, this, tracer);
        tracer.sink(this::appendDecision);
        tree.brain.toolHelper = this::newPickaxeHelper;      // judgment step 5: a new pickaxe before the old one breaks
        tree.brain.toolHelperEnded = id -> io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb).removeIf(g -> g.id().equals(id));
        JsonObject d = data();
        var oldKeys = io.github.mojolowjo.entropybot.aa.AaSwitch.dropOldGlobal(d);      // live-facts: the switch moved into the world's part
        if (!oldKeys.isEmpty()) {
            LOG.info("[entropybot] aa: the old bot-wide switch keys {} dropped; on/off is per world now (starts off in each world)", oldKeys);
            c.saved();
        }
        worldLoaded();
        bb.fact(io.github.mojolowjo.entropybot.aa.RungOptions.SURFACE_FACTS, perTick(new io.github.mojolowjo.entropybot.aa.FactsMemo<>(0), timed("surface", this::surfaceFacts)));
        bb.fact(io.github.mojolowjo.entropybot.aa.NeedChain.WORLD_FACT, (java.util.function.Supplier<io.github.mojolowjo.entropybot.aa.NeedChain.World>) this::needWorld);
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.MainChest.FACT, (java.util.function.Supplier<io.github.mojolowjo.entropybot.aa.brain.MainChest.Answer>) AaRuntime::mainChest);   // deposit-goal piece 3
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.MainChestHold.FACT, chestHold);   // review 4 (point 1): full / gone held
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.Goals.NOT_READY_FACT, (java.util.function.Supplier<String>) this::sensesNotReady);   // 0.39.z36
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.WorldFacts.FLUID_FACT, (java.util.function.Function<int[], Boolean>) AaRuntime::fluidAt);   // 0.39.z77 world 3
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.Goals.BLOCK_AT_FACT, (java.util.function.Function<int[], String>) Crafting::blockIdLoaded);   // 0.39.z78 J5: StationHolds' refusals
        // 0.39.z78 dz review (rule 16): a strip from fresh ground never starts in a keep-out / no-break box - the break
        // policy's box answer in the level's dimension (client thread: the planner's live facts; the worker reads copies).
        // Loader notes: vanilla Minecraft#level, Level#dimension (Guard.dimOf)
        io.github.mojolowjo.entropybot.aa.brain.StripAreas.refusal(cell -> {
            var lv = Minecraft.getInstance().level;
            return lv == null ? null : io.github.mojolowjo.entropybot.aa.brain.StripOrder.protectedAt(io.github.mojolowjo.entropybot.guard.Guard.INSTANCE.core.policy(),
                    io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv), cell[0], cell[1], cell[2]);
        });
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.BatchWay.PER_SLAB_FACT, (java.util.function.BiFunction<String, Integer, Double>) this::perSlabAt);   // 0.39.z77 J2
        io.github.mojolowjo.entropybot.aa.brain.BatchWay.clear();     // 0.39.z77 review 5: a new runtime's "b1" never inherits an old b1's verdict
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.BatchWay.PLANNER_FACT, planner);     // 0.39.z78 D6: the trips are resolved off the render thread
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.BatchWay.SURFACE_AT_FACT, (java.util.function.Function<int[], io.github.mojolowjo.entropybot.aa.NeedChain.Surface>) this::surfaceAt);   // D11 fix: the surface over a trip's anchor
        LoadProbe.planner = planner::probe;                                                    // 0.39.z78 D6: its numbers on the load line
        bb.fact(io.github.mojolowjo.entropybot.aa.FoodOptions.FACTS, (java.util.function.Supplier<io.github.mojolowjo.entropybot.aa.FoodOptions.FoodFacts>) this::foodFacts);
        NeedFacts.install(bb, this);          // round 4A N wiring: the station, bed, base and bag facts (O's sets)
        bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.STATS_FACT, tree.brain.stats);
        // AA_ROUND3 2: the sequencer's horizon (aa horizon, saved) and the nearest known coal (torches' site, cached 10 s)
        applyFair(!d.has("fair") || d.get("fair").getAsBoolean());     // AA_ROUND3 3: default on
        if (d.has("horizon")) bb.fact(io.github.mojolowjo.entropybot.aa.brain.Brain.HORIZON_FACT, d.get("horizon").getAsInt());
        bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.THREAT_FACT, (java.util.function.Supplier<io.github.mojolowjo.entropybot.threat.ThreatFacts>) this::threatFacts);     // AA_CLEANUP 4
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.Brain.SURFACE_Y_FACT, (java.util.function.IntBinaryOperator) AaRuntime::surfaceY);        // AA_ROUND4 B1
        loadTuning();                                                                                                                        // AA_ROUND4 B3
        c.chains.onEnd(this::chainEnded);
        slow = new AaSlow(c, this);                                  // AA_STEP3 B: slow mode + the prediction ledger
        c.chains.stepGate(slow::hold);
    }

    // ---- 0.39.z78 D6: the planner off the render thread (PlannerWorker, PlannerPort; docs/designs/D6-planner-incremental.md) ----

    /** The AA tick now (the snapshot's takenAt). */
    private long aaTick;
    private final PlannerWorker plannerWorker = new PlannerWorker();
    private final PlannerPort planner = new PlannerPort(plannerWorker, () -> aaTick, line -> LOG.info("[entropybot] aa: {}", line));
    /** The worker's results seen by the running stand's re-price (pathLandedTick). */
    private long plannerLandedSeen;

    /** 0.39.z78 D6: the planner's probe text (the aatick and load lines). */
    String plannerProbe() { return planner.probe(); }

    // ---- AA_STEP3 B: slow mode (AaSlow) ----

    final AaSlow slow;

    io.github.mojolowjo.entropybot.aa.Options.Option runningOption() { return runningOpt; }

    long taskSeq() { return current; }

    boolean ownChainRunning() { return ownRunning(); }

    /** rm-execution: AA's own task runs: its typed steps, or its chain (an option set not on typed steps yet). */
    private boolean ownRunning() { return runner.ownRunning(typedRun, c.stepRun.running(), chainRunning()); }

    /**
     * Runner ownership (review 2, rule 23 (2)): the steps in the runner are the task's own typed steps (running or ended).
     * typedRun alone stays set after the task's run ended, while the line's deposit or an owner order holds the runner;
     * every reader that acts on c.stepRun.steps for the task (the swim watch, the re-price, the pause, the no-progress
     * watch, the progress counter) asks here.
     */
    private boolean ownTyped() { return typedRun && runner.taskHolds(); }

    /** The way out of a hole is never held by slow mode. */
    boolean slowSkip() { return escapePending || escapeWay != null; }

    void poke() { progress++; }

    String desireId() {
        var rd = tree.brain.runningDesire();
        return rd == null ? "" : rd.id;
    }

    String objective() {
        String ch = bb.task() == null ? "" : bb.task().spec().chain();
        return desireId() + (ch == null || ch.isEmpty() ? "" : ": " + ch);
    }

    io.github.mojolowjo.entropybot.aa.Options.Choice lastChoice() {
        var op = runningOpt == null ? null : pickerOf(runningOpt);
        return op == null ? null : op.last();
    }

    static void background(Runnable r) { WRITER.submit(r); }

    // ---- AA_ROUND3 4: facts timing (the pick's cost lives in its facts supplier) ----

    private final Map<String, Long> slowLogAt = new java.util.HashMap<>();
    /** The last facts breakdown ("ores 1200 us, discovery 300 us"), set by the suppliers that measure their parts. */
    private String factsParts = "";

    /** The game tick (level time), -1 without a level: a facts supplier is read once per tick (the pick, the re-score, the sequencer). */
    private static long gameTick() {
        var lv = Minecraft.getInstance().level;
        return lv == null ? -1 : lv.getGameTime();
    }

    static <T> java.util.function.Supplier<T> perTick(io.github.mojolowjo.entropybot.aa.FactsMemo<T> m, java.util.function.Supplier<T> s) {
        return () -> m.get(gameTick(), io.github.mojolowjo.entropybot.aa.brain.GameClock.ms(), null, s);
    }

    /** A facts supplier that logs a call over 2 ms (with its parts), at most every 10 s per supplier. */
    private <T> java.util.function.Supplier<T> timed(String name, java.util.function.Supplier<T> s) {
        return () -> {
            long t0 = System.nanoTime();
            factsParts = "";
            T v = s.get();
            long us = (System.nanoTime() - t0) / 1000;  // structural: milliseconds per second
            long now = System.currentTimeMillis();
            if (us > Tuning.i("aaRuntime.slowCallUs") && now - slowLogAt.getOrDefault(name, 0L) >= Tuning.i("aaRuntime.slowLogMs")) {
                slowLogAt.put(name, now);
                LOG.info("[entropybot] aa: facts {} took {} us{}", name, us, factsParts.isEmpty() ? "" : " (" + factsParts + ")");
            }
            return v;
        };
    }

    // ---- aa-food: the FOOD rung's facts and the drain sampler ----

    private io.github.mojolowjo.entropybot.aa.FoodOptions.FoodFacts foodCache;
    private long foodCacheAt = -1;
    /** The food facts are read at most this often (the desire's park check asks every tick). */
    static long foodFactsMs() { return Tuning.l("aaRuntime.foodFactsMs"); }
    static int foodR() { return Tuning.i("aaRuntime.foodR"); }
    static int foodDy() { return Tuning.i("aaRuntime.foodDy"); }

    /**
     * aa-food: the FOOD rung's facts (cached {@link #FOOD_FACTS_MS}): the bag, the stock target, a furnace, the animals
     * the hunt may take (Hunting.animalsNear) and the walk to the nearest of them, and one scan of the blocks within
     * {@link #FOOD_R} (y +-{@link #FOOD_DY}): oak/dark-oak logs, ripe berry bushes, mushrooms, water, kelp, a grass patch.
     * Null when nothing can be read; a throw is caught by the picker (logged, counted) and by the desire's park check.
     */
    /**
     * A field spot by the water source at (x, y, z): a neighbour at the water's level that is grass or dirt with air (or a
     * plant) above it, the policy allowing: the bot stands on it (y + 1) and "farm plant wheat here 4" has the water in reach.
     */
    private int[] fieldSpot(net.minecraft.world.level.Level lv, int x, int y, int z, String dim) {
        int[][] side = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] s : side) {
            int nx = x + s[0], nz = z + s[1];
            var g = lv.getBlockState(new net.minecraft.core.BlockPos(nx, y, nz));
            var up = lv.getBlockState(new net.minecraft.core.BlockPos(nx, y + 1, nz));
            boolean soil = g.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || g.is(net.minecraft.world.level.block.Blocks.DIRT);
            if (soil && (up.isAir() || up.canBeReplaced()) && up.getFluidState().isEmpty() && c.workAllowed(dim, nx, nz)) return new int[]{nx, y + 1, nz};
        }
        return null;
    }

    /** AA_ROUND3 5: the herds I have seen in this dimension (Sightings kind ANIMAL), confidence decayed to now (game time). */
    static List<io.github.mojolowjo.entropybot.aa.FoodOptions.Herd> herds(net.minecraft.world.level.Level lv, int[] me) {
        List<io.github.mojolowjo.entropybot.aa.FoodOptions.Herd> out = new ArrayList<>();
        var sg = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.sightings();
        String dim = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.dim();
        if (sg == null || dim == null || lv == null) return out;
        long game = lv.getGameTime() * 50;  // game fact: a game tick is 50 ms
        for (var r : sg.animals(dim, null)) {
            String type = r.id().startsWith("minecraft:") ? r.id().substring(10) : r.id();
            out.add(new io.github.mojolowjo.entropybot.aa.FoodOptions.Herd(type, r.x(), r.y(), r.z(), r.count(),
                    io.github.mojolowjo.entropybot.sense.Sightings.confidence(r, game), Math.sqrt(Jobs.distSq(me, new int[]{r.x(), r.y(), r.z()}))));
        }
        return out;
    }

    /**
     * AA_ROUND3 5: mob id -> the best herd seen ({x, z, distance, confidence x 100}) for the loot plan's "at" hunt, the
     * types in view now left out (the plain hunt takes them).
     */
    static Map<String, int[]> herdsSeen(net.minecraft.world.level.Level lv, LocalPlayer p) {
        Map<String, int[]> out = new java.util.HashMap<>();
        if (lv == null || p == null) return out;
        java.util.Set<String> inView = new java.util.HashSet<>();
        for (var e : lv.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, p.getBoundingBox().inflate(io.github.mojolowjo.entropybot.commands.StepRun.animalRange())))
            inView.add(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
        int[] me = Jobs.here(p);
        Map<String, Double> score = new java.util.HashMap<>();
        for (var h : herds(lv, me)) {
            String id = h.type().indexOf(':') >= 0 ? h.type() : "minecraft:" + h.type();
            if (inView.contains(id) || h.conf() < io.github.mojolowjo.entropybot.aa.FoodOptions.herdMinConf() || h.dist() > io.github.mojolowjo.entropybot.aa.FoodOptions.herdMax()) continue;
            double s = (2 * h.dist() + Tuning.i("aaRuntime.herdSetupS")) / h.conf();
            if (s < score.getOrDefault(id, Double.MAX_VALUE)) {
                score.put(id, s);
                out.put(id, new int[]{h.x(), h.z(), (int) Math.round(h.dist()), (int) Math.round(h.conf() * 100)});  // structural: percent
            }
        }
        return out;
    }

    io.github.mojolowjo.entropybot.aa.FoodOptions.FoodFacts foodFacts() {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        // review: the cache holds only while the bag, the bar and the furnace are unchanged (a hunt/cook/eat refreshes it)
        if (foodCache != null && now - foodCacheAt < foodFactsMs() && sensed != null && sensed.feas != null
                && foodCache.bag().equals(sensed.feas.bag) && foodCache.food() == bb.in.food
                && foodCache.furnace() == (bb.in.furnaceKnown || bb.in.furnaceInBag)) return foodCache;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || sensed == null || sensed.feas == null) return null;
        var lv = mc.level;
        int[] me = Jobs.here(p);
        Map<String, Integer> bag = sensed.feas.bag;
        Map<String, Integer> animals = c.stepRun.animalsNear(p);
        // owner's rule 2026-10-19: the walk to the animals is priced (FoodOptions.huntRow): the nearest one the hunt may take
        double huntDist = 0;
        double nearest = Double.MAX_VALUE;
        for (var e : lv.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, p.getBoundingBox().inflate(io.github.mojolowjo.entropybot.commands.StepRun.animalRange()))) {
            String type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
            if (!animals.containsKey(type) || e.isBaby() || e.hasCustomName() || io.github.mojolowjo.entropybot.engine.Hostility.protectedMob(e)) continue;
            nearest = Math.min(nearest, p.distanceTo(e));
        }
        if (nearest < Double.MAX_VALUE) huntDist = nearest;
        int[] oak = null, berry = null, red = null, brown = null;
        String oakType = "oak";
        double oakD = Double.MAX_VALUE, berryD = Double.MAX_VALUE, redD = Double.MAX_VALUE, brownD = Double.MAX_VALUE;
        boolean water = false, kelp = false;
        int[] waterSpot = null;
        double waterSpotD = Double.MAX_VALUE;
        String wdim = io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv);
        Map<Long, Integer> grassCells = new java.util.HashMap<>();
        var m = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int x = me[0] - foodR(); x <= me[0] + foodR(); x++)
            for (int z = me[2] - foodR(); z <= me[2] + foodR(); z++)
                for (int y = me[1] - foodDy(); y <= me[1] + foodDy(); y++) {
                    m.set(x, y, z);
                    if (!lv.isLoaded(m)) continue;
                    var st = lv.getBlockState(m);
                    if (st.isAir()) continue;
                    var b = st.getBlock();
                    double d = Math.sqrt(Jobs.distSq(me, new int[]{x, y, z}));
                    if (b == net.minecraft.world.level.block.Blocks.OAK_LOG || b == net.minecraft.world.level.block.Blocks.DARK_OAK_LOG) {
                        if (d < oakD) { oakD = d; oak = new int[]{x, y, z}; oakType = b == net.minecraft.world.level.block.Blocks.OAK_LOG ? "oak" : "dark_oak"; }
                    } else if (b == net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH) {
                        if (st.getValue(net.minecraft.world.level.block.SweetBerryBushBlock.AGE) >= 2 && d < berryD) { berryD = d; berry = new int[]{x, y, z}; }
                    } else if (b == net.minecraft.world.level.block.Blocks.RED_MUSHROOM) {
                        if (d < redD) { redD = d; red = new int[]{x, y, z}; }
                    } else if (b == net.minecraft.world.level.block.Blocks.BROWN_MUSHROOM) {
                        if (d < brownD) { brownD = d; brown = new int[]{x, y, z}; }
                    } else if (b == net.minecraft.world.level.block.Blocks.KELP || b == net.minecraft.world.level.block.Blocks.KELP_PLANT) {
                        kelp = true;
                    } else if (b == net.minecraft.world.level.block.Blocks.SHORT_GRASS || b == net.minecraft.world.level.block.Blocks.TALL_GRASS) {
                        grassCells.merge(((long) (x >> 3) << 32) | ((z >> 3) & 0xffffffffL), 1, Integer::sum);
                    }
                    if (st.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && st.getFluidState().isSource()) {
                        if (d <= Tuning.i("aaRuntime.waterNear")) water = true;
                        // aa383 (a field "no water within 4"): a dry cell beside the water to stand on and plant around
                        if (d < waterSpotD) {
                            int[] s = fieldSpot(lv, x, y, z, wdim);
                            if (s != null) { waterSpotD = d; waterSpot = s; }
                        }
                    }
                }
        // a grass patch: the 8x8 cell with the most grass (10 at least), the policy allowing
        int[] grass = null;
        int bestG = 9;
        String dim = io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv);
        for (var e : grassCells.entrySet()) {
            if (e.getValue() <= bestG) continue;
            long k = e.getKey();
            int cx = ((int) (k >> 32)) << 3, cz = ((int) k) << 3;
            if (!c.workAllowed(dim, cx + 4, cz + 4)) continue;  // structural: centre of an 8x8 cell
            bestG = e.getValue();
            grass = new int[]{cx, cz, cx + 7, cz + 7};  // structural: corner of an 8x8 cell
        }
        boolean farm;
        try { farm = Core.INSTANCE.knowledge.places().get("farm") != null; } catch (RuntimeException e) { farm = false; }
        int stored = 0;
        try {
            Map<String, Integer> stock = c.storage.stock(p).totals();        // the bag included (GoalPlanning subtracts it too)
            for (var e : stock.entrySet()) {
                String path = e.getKey().startsWith("minecraft:") ? e.getKey().substring(10) : e.getKey();
                if (io.github.mojolowjo.entropybot.aa.brain.FoodModel.energyOf(path) > 0) stored += e.getValue() - bag.getOrDefault(path, 0);
            }
        } catch (RuntimeException e) {
            LOG.debug("[entropybot] aa: food facts: no stock view: {}", e.toString());
        }
        foodCache = new io.github.mojolowjo.entropybot.aa.FoodOptions.FoodFacts(bb.in.food, bb.in.saturation, bag,
                io.github.mojolowjo.entropybot.aa.AaDesires.foodTarget(bb), bb.in.furnaceKnown || bb.in.furnaceInBag,
                animals, c.stepRun.ownerOff() ? "hunting is off (the owner's hunting off; hunting on lets me)" : null,
                oak, oakType, oak == null ? -1 : oakD, berry, berry == null ? -1 : berryD, red, brown, grass, water, farm,
                Math.max(0, stored), kelp, me, p.getHealth(), huntDist, waterSpot, herds(lv, me));
        foodCacheAt = now;
        return foodCache;
    }

    private boolean conserving;
    private String conserveWhy;

    /**
     * aa-sprint: conserve hunger while no food source is known and the bag holds less than the predicted need
     * (HungerConserve). Renews the flag the movement package reads; one log line per start and end. Never throws.
     */
    private void conserveTick(long now) {
        boolean on = false;
        String why = null;
        try {
            double bagE = io.github.mojolowjo.entropybot.aa.brain.FoodModel.energy(bb.in.bag);
            double target = io.github.mojolowjo.entropybot.aa.AaDesires.foodTarget(bb);
            // Tester 2 runs 05-07 (2026-11-20, seed entropy-b: the heap from 1.2 to 2.6 GB in 20 s, the game out of memory; five thread
            // samples with the render thread in NeedChain.resolveAny from here): orders only = the food need is off and this answer is
            // a status note, so the food chain is not priced on the client thread 4 times a second; said in the cost note (rule 7)
            if (io.github.mojolowjo.entropybot.aa.brain.Only.orders()) {
                io.github.mojolowjo.entropybot.aa.brain.Costs.note(bb, "sprint", "orders only: the food need is off, no food chain priced -> sprint");
            } else if (bb.in.hungerDrains && !io.github.mojolowjo.entropybot.aa.brain.HungerConserve.covered(bagE, target)) {
                // one-planner: food has a source when the chain for the food need stands without an explore
                var fw = needWorld();
                var fch = fw == null ? null : io.github.mojolowjo.entropybot.aa.NeedChain.resolveAny("food", io.github.mojolowjo.entropybot.aa.brain.ItemWorth.plainFoods(),
                        Tuning.i("needs.foodItems"), fw, io.github.mojolowjo.entropybot.aa.brain.ItemWorth::energy);
                String park = fch != null && fch.ok() && !fch.explore() ? null : io.github.mojolowjo.entropybot.aa.FoodOptions.noSource(foodFacts());
                // aa-costs: sprint's measured hunger cost vs the time it saves, weighted by scarcity
                double hand = io.github.mojolowjo.entropybot.aa.brain.FoodModel.handRate(io.github.mojolowjo.entropybot.aa.core.TaskKind.EXPLORE);
                double scale = tree.brain.stats.drain(io.github.mojolowjo.entropybot.aa.core.TaskKind.EXPLORE.name(), hand) / hand;
                var w = io.github.mojolowjo.entropybot.aa.brain.HungerConserve.weigh(true, park != null, bagE, target, scale);
                on = w.conserve();
                io.github.mojolowjo.entropybot.aa.brain.Costs.note(bb, "sprint", w.terms());
                if (on) why = String.format(java.util.Locale.ROOT, "bag %.0f of %.0f food points, %s; %s", bagE, target, park == null ? "a food source known" : park, w.terms());
            } else io.github.mojolowjo.entropybot.aa.brain.Costs.note(bb, "sprint", "the bag covers the need -> sprint");
        } catch (RuntimeException e) {
            LOG.debug("[entropybot] aa: conserve check: {}", e.toString());
            on = conserving;                      // keep the last answer on a read error
            why = conserveWhy;
        }
        if (on != conserving) {
            LOG.info("[entropybot] aa: conserving hunger {} ({})", on ? "short (sprint costs more than it saves; noted only: Baritone owns sprint)" : "no longer short",
                    on ? why : "a food source is known or the bag covers the need");
            conserving = on;
        }
        conserveWhy = why;
    }

    /** aa-food drain sampler: energy (food + saturation) at the window's start, its start time and kind. */
    private double drainE0 = -1;
    private long drainT0;
    private String drainKind;
    /** A sample closes after this long at most (a long task gives several). */
    static long drainWindowMs() { return Tuning.l("aaRuntime.drainWindowMs"); }

    /**
     * aa-food: one drain sample per stretch of one task kind (FoodModel): closed when the kind changes, the bot ate
     * (the energy rose) or {@link #DRAIN_WINDOW_MS} passed; samples under a minute are dropped (BrainStats.recordDrain).
     */
    private void drainTick(long now) {
        if (!bb.in.hungerDrains) { drainE0 = -1; return; }
        double e = bb.in.food + bb.in.saturation;
        String kind = (bb.task() == null ? io.github.mojolowjo.entropybot.aa.core.TaskKind.NONE : bb.task().kind).name();
        if (drainE0 < 0) { drainE0 = e; drainT0 = now; drainKind = kind; return; }
        boolean ate = e > drainE0 + 0.01;  // structural: epsilon: a food reading rose
        if (ate || !kind.equals(drainKind) || now - drainT0 >= drainWindowMs()) {
            double minutes = (now - drainT0) / 60_000.0;  // structural: milliseconds per minute
            if (!ate && tree.brain.stats.recordDrain(drainKind, drainE0 - e, minutes))
                LOG.info("[entropybot] aa: food drain {}: {} points in {} min", drainKind, String.format(java.util.Locale.ROOT, "%.1f", drainE0 - e), String.format(java.util.Locale.ROOT, "%.1f", minutes));
            drainE0 = e;
            drainT0 = now;
            drainKind = kind;
        }
    }

    /**
     * aa-litter: what the price of a scaffold needs about this spot, read with the iron facts: the distance to the nearest
     * area edge or protect box (the known builds and places), my pickaxe tier, the return leg and the cave sighting's
     * confidence x the ore still known (the revisits), and whether I stand in my own camp (MAIN) box. Never throws.
     */
    io.github.mojolowjo.entropybot.guard.Litter.Site litterSite(String dim, int[] me, int oreCount) {
        try {
            var pol = Core.INSTANCE.guard.core.basePolicy();
            List<io.github.mojolowjo.entropybot.guard.Box> boxes = new ArrayList<>();
            if (pol != null) {
                boxes.addAll(pol.areas);
                boxes.addAll(pol.protect);
            }
            int near = io.github.mojolowjo.entropybot.guard.Litter.nearestBoxGap(boxes, dim, me[0], me[2]);
            boolean own = pol != null && pol.typeAt(dim, me[0], me[1], me[2]) == io.github.mojolowjo.entropybot.guard.AreaType.BASE;
            var sg = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.sightings();
            var cave = sg == null ? null : sg.nearestCave(dim, me[0], me[1], me[2], io.github.mojolowjo.entropybot.aa.brain.Discovery.seenCaveWithin());
            return new io.github.mojolowjo.entropybot.guard.Litter.Site(near, bb.in.pickTier, 3, 0, cave == null ? 0 : 1.0, Math.max(0, oreCount - 1), 0, own);     // 0.39.z78 J6: a known cave counts whole
        } catch (RuntimeException e) {
            LOG.debug("[entropybot] aa: litter site: {}", e.toString());
            return null;
        }
    }

    /** AA_ROUND3 4: the staircase steps down whose cells are read per heading (the pick-time budget). */
    static int stairRead() { return Tuning.i("aaRuntime.stairRead"); }

    private List<io.github.mojolowjo.entropybot.aa.WayUp.Heading> downsCache;
    private final io.github.mojolowjo.entropybot.aa.FactsMemo<int[]> furnaceMemo = new io.github.mojolowjo.entropybot.aa.FactsMemo<>(10_000);
    private String downsKey;
    private long downsAt = -1, downsTtl = 10_000;

    /**
     * AA_ROUND3 4: the staircase down per heading (StairPlan.cells, the 3 cells a step digs): every column checked
     * against the policy (all {@code n} steps: no keep-out / no-break box on the way, place mine marks the bottom), the cells of the
     * first {@link #STAIR_READ} steps read for the policy and hazards (cellAt: about 20 us a cell, so 4 x 16 x 3 keeps the pick under ~8 ms; the rest is priced as plain stone by Discovery). Cached 10 s for the same spot and depth.
     */
    private List<io.github.mojolowjo.entropybot.aa.WayUp.Heading> downHeadings(net.minecraft.world.level.Level lv, int[] me, int n) {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        String key = io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv) + " " + me[0] + " " + me[1] + " " + me[2] + " " + n;
        if (downsCache != null && key.equals(downsKey) && now - downsAt < downsTtl) return downsCache;
        List<io.github.mojolowjo.entropybot.aa.WayUp.Heading> out = new java.util.ArrayList<>();
        for (String d : io.github.mojolowjo.entropybot.aa.WayUp.DIRS) {
            int[] u = io.github.mojolowjo.entropybot.aa.WayUp.dir(d);
            int[] refused = null;
            for (int i = 1; i <= n && refused == null; i++) {
                int x = me[0] + u[0] * i, y = me[1] - i, z = me[2] + u[1] * i;
                if (!Clearing.boxAllowed(io.github.mojolowjo.entropybot.clear.ClearBox.of(x, y, z, x, y + 2, z))) refused = new int[]{x, y, z};
            }
            List<io.github.mojolowjo.entropybot.aa.Replan.Cell> cells = new java.util.ArrayList<>();
            if (refused == null)
                for (int[] c : StairPlan.cells(me[0], me[1], me[2], u[0], u[1], Math.min(n, stairRead()))) {
                    var cell = cellAt(lv, c[0], c[1], c[2]);
                    cells.add(cell);
                    if (Double.isInfinite(cell.mult())) {         // dropped anyway (WayUp.ground): no more reads, say where
                        LOG.debug("[entropybot] aa: stairs down {} stops at {} {} {} (may not be broken or not loaded)", d, c[0], c[1], c[2]);
                        break;
                    }
                }
            out.add(new io.github.mojolowjo.entropybot.aa.WayUp.Heading(d, n, cells, refused));
        }
        // review: a heading stopped by an unbreakable or unloaded cell is kept 2 s only (chunks load, policy edits)
        boolean stopped = false;
        for (var h : out) for (var cl : h.cells()) if (Double.isInfinite(cl.mult())) stopped = true;
        downsCache = out;
        downsTtl = stopped ? 2_000 : 10_000;
        downsKey = key;
        downsAt = now;
        return out;
    }

    private long caveTickAt = -1;

    /** AA_ROUND3 3: minutes of caving (a "mine cave" chain runs) feed Seen's cave yield; new sightings meanwhile count. */
    private void caveTick(long now) {
        var sn = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.seen();
        if (sn == null) return;
        boolean caving = currentChain != null && current >= 0 && currentChain.contains("mine cave");
        if (caving && sn.caving && caveTickAt >= 0) sn.caveTime((now - caveTickAt) / 60_000.0);  // structural: milliseconds per minute
        sn.caving = caving;
        caveTickAt = now;
    }

    /**
     * chop B4: the owner's fair switch. Baritone's own legitMine (+ legitMineIncludeDiagonals) is the miner's half: its
     * mine and chop processes target only blocks in view (and their diagonal neighbours). The mod keeps only what legitMine
     * does not cover: the planner's half (sense.Seen: which indexed ore cells count as a known source before the bot goes
     * there). Nothing in the mod filtered Baritone's targets, so no mod rule was a copy of legitMine.
     */
    static void applyFair(boolean on) {
        io.github.mojolowjo.entropybot.sense.Seen.fair(on);
        try {
            var s = baritone.api.BaritoneAPI.getSettings();
            s.legitMine.value = on;
            s.legitMineIncludeDiagonals.value = on;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("[entropybot] aa: fair {}: Baritone's legitMine not set: {}", on ? "on" : "off", e.toString());
        }
    }

    /** aa fair on|off (saved): seen ore only (default) or today's behaviour (the whole chunk index). */
    String fair(String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(java.util.Locale.ROOT);
        var sn = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.seen();
        String state = "fair " + (io.github.mojolowjo.entropybot.sense.Seen.fair() ? "on" : "off") + " - " + io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.seenStatus()
                + (sn == null ? "" : "; " + sn.caveText()) + "; " + io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.sightingsText();
        if (a.isEmpty()) return state;
        if (!a.equals("on") && !a.equals("off")) return "usage: aa fair on|off (" + state + ")";
        applyFair(a.equals("on"));
        data().addProperty("fair", a.equals("on"));
        knownDue = true;                  // review: the goals' known counts and discovery refresh at once
        c.saved();
        LOG.info("[entropybot] aa: fair {}", a);
        return "ok: aa fair " + a + (a.equals("on") ? " - I go only for ore I have seen (24 blocks, an open face, in view); else I cave or strip mine"
                : " - every ore the chunk index knows counts again (today's behaviour)");
    }

    /**
     * S2 (MINING_PLAN 11): the SURFACE rung's facts, read once per pick: depth (or the hole's way out), the open shaft,
     * throwaway blocks, placing allowed, a pickaxe, the nearest
     * standable open-sky cell within {@link #SKY_R} (heightmap scan of loaded columns), and whether the next rung is the
     * table/furnace one. Null when nothing can be read; a throw is caught by the picker (logged, counted).
     */
    io.github.mojolowjo.entropybot.aa.RungOptions.SurfaceFacts surfaceFacts() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || sensed == null) return null;
        net.minecraft.world.level.Level lv = mc.level;
        int[] me = Jobs.here(p);
        int depth = Jobs.rockOverHead(lv, me[0], me[1], me[2]);
        if (depth == 0) depth = Math.max(0, stepOutLevels(lv, me));
        boolean shaft = depth > 0;
        for (int y = me[1] + 2; shaft && y <= me[1] + depth; y++) if (!openCell(lv, me[0], y, me[2])) shaft = false;
        Map<String, Integer> bag = sensed.feas != null ? sensed.feas.bag : Map.of();
        long t0 = System.nanoTime();
        double[] bestOut = {Double.MAX_VALUE};
        int[] sky = skyCell(lv, me, bestOut);
        double best = bestOut[0];
        factsParts = "sky scan " + (System.nanoTime() - t0) / 1000 + " us";  // structural: milliseconds per second
        boolean tf = !(bb.in.tableKnown || bb.in.tableInBag) || !(bb.in.furnaceKnown || bb.in.furnaceInBag);
        return new io.github.mojolowjo.entropybot.aa.RungOptions.SurfaceFacts(depth, me, shaft, AaEscape.throwaway(bag),
                io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.travelMayPlace(), bb.in.pickaxes > 0,
                sky, sky == null ? -1 : best, tf, io.github.mojolowjo.entropybot.aa.brain.ToolWear.kit(bb.in),
                depth > 0 ? column(lv, me, depth) : null, depth > 0 ? headings(lv, me, depth) : null);
    }

    /** The open-sky cell search radius (columns), S2. */
    static int skyR() { return Tuning.i("aaRuntime.skyR"); }

    /**
     * S2: the nearest open-sky standing cell within {@link #skyR} columns of {@code me} (loaded columns only): the leaf-free
     * surface's air cell with sky over it, two cells of room and a solid, dry block under it; {@code best[0]}: its straight
     * metres. Null: none in the loaded columns. Loader notes: vanilla Level#getHeight (MOTION_BLOCKING, through Jobs.surfaceNoLeaves: the client has no NO_LEAVES map), canSeeSky.
     */
    private static int[] skyCell(net.minecraft.world.level.Level lv, int[] me, double[] best) {
        net.minecraft.core.BlockPos.MutableBlockPos m = new net.minecraft.core.BlockPos.MutableBlockPos();
        List<int[]> cells = new ArrayList<>();
        for (int x = me[0] - skyR(); x <= me[0] + skyR(); x++)
            for (int z = me[2] - skyR(); z <= me[2] + skyR(); z++) {
                m.set(x, 0, z);
                if (!lv.isLoaded(m)) continue;
                int y = Jobs.ground(lv, x, z);       // 0.39.z76 send-back 2: the client has no MOTION_BLOCKING_NO_LEAVES (read -64); job-hold-sight review 3: the one column reader of the surface fact
                if (!io.github.mojolowjo.entropybot.world.SurfaceHeight.known(y)) continue;     // z76 surface: not known is no cell (rule 15)
                m.set(x, y, z);
                if (!lv.canSeeSky(m) || !openCell(lv, x, y, z) || !openCell(lv, x, y + 1, z)) continue;     // review: no roof (the Nether)
                m.set(x, y - 1, z);
                var below = lv.getBlockState(m);
                if (below.getCollisionShape(lv, m).isEmpty() || !below.getFluidState().isEmpty()) continue;
                cells.add(new int[]{x, y, z});
            }
        // job-hold-sight (worlds run 4 w027): the nearest cell that is the surface by the one reader - nothing below the
        // ground round it (Jobs.belowSurface: a sky-lit shaft bottom, a notch dug beside it too, is no surface); tested
        // nearest first, so the ring read is made for the few cells that come before the answer
        cells.sort(java.util.Comparator.comparingLong(c -> Jobs.distSq(me, c)));
        for (int[] c : cells) {
            if (Jobs.belowSurface(lv, c[0], c[1], c[2]) > 0) continue;
            best[0] = Math.sqrt(Jobs.distSq(me, c));
            return c;
        }
        return null;
    }

    /**
     * Run EM: the column's top is a fluid - the leaf-free surface's cell or the block under it holds water or lava (the
     * heightmap counts a fluid as ground); not loaded or not known: false (the ring's own test says not known).
     */
    private static boolean fluidTop(net.minecraft.world.level.Level lv, int x, int z) {
        int y = Jobs.ground(lv, x, z);                  // job-hold-sight review 3: the one column reader (Jobs.ground)
        if (!io.github.mojolowjo.entropybot.world.SurfaceHeight.known(y)) return false;
        var m = new net.minecraft.core.BlockPos.MutableBlockPos(x, y, z);
        if (!lv.isLoaded(m)) return false;
        if (!lv.getFluidState(m).isEmpty()) return true;
        m.set(x, y - 1, z);
        return !lv.getFluidState(m).isEmpty();
    }

    /** Run EI: a cell a player stands in under open sky (feet and head open, solid ground under, the sky seen). */
    private static boolean standableSky(net.minecraft.world.level.Level lv, int x, int y, int z) {
        var m = new net.minecraft.core.BlockPos.MutableBlockPos(x, y, z);
        if (!lv.isLoaded(m) || !lv.canSeeSky(m) || !openCell(lv, x, y, z) || !openCell(lv, x, y + 1, z)) return false;
        m.set(x, y - 1, z);
        var below = lv.getBlockState(m);
        return !below.getCollisionShape(lv, m).isEmpty() && below.getFluidState().isEmpty();
    }

    /**
     * 0.39.z68: the surface over the bot for the explore leaf (NeedChain.Surface): the depth below the surface (Jobs.belowSurface,
     * the one rule), then the nearest open-sky standing cell ({@link #skyCell}), else the column's leaf-free top. Null: no
     * player or the feet's chunk is not loaded (rule 15: not known, never "on the surface"). Run EP (the manager's rule 17
     * ruling): with the feet column's floor - its top block under any fluid over it, read through the open water cells
     * only (NeedChain.floorIn); no block under it is read.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Surface surfaceOver() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p == null ? null : surfaceAt(Jobs.here(p));
    }

    /**
     * D11 fix (run FF: a waiting trip's "surface" fact was the live one over the feet and changed every block): the same reader
     * run at the cell {@code me} - the surface over a trip's ANCHOR (BatchWay.SURFACE_AT_FACT), read once per anchor. Null: no
     * level or the cell's chunk is not loaded (rule 15).
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Surface surfaceAt(int[] me) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || me == null || me.length < 3) return null;     // structural: x y z
        var s = surfaceAt0(mc.level, me);
        if (s == null) return null;
        var lv = mc.level;
        int top = Jobs.ground(lv, me[0], me[2]);       // job-hold-sight review 3: the one column reader
        if (!io.github.mojolowjo.entropybot.world.SurfaceHeight.known(top)) return s;
        var m = new net.minecraft.core.BlockPos.MutableBlockPos();
        int floor = io.github.mojolowjo.entropybot.aa.NeedChain.floorIn(y -> {
            m.set(me[0], y, me[2]);
            return lv.isLoaded(m) && !lv.getFluidState(m).isEmpty();
        }, top - 1);
        return s.withFloor(floor);
    }

    private io.github.mojolowjo.entropybot.aa.NeedChain.Surface surfaceAt0(net.minecraft.client.multiplayer.ClientLevel lv, int[] me) {
        if (!lv.hasChunkAt(new net.minecraft.core.BlockPos(me[0], me[1], me[2]))) return null;
        // run EH (rule 23): the one "below the surface" reader - rock over the head or the hole round the feet
        int rock = Jobs.rockOverHead(lv, me[0], me[1], me[2]), hole = Jobs.holeDepth(lv, me[0], me[1], me[2]);
        var feet = io.github.mojolowjo.entropybot.aa.NeedChain.Surface.atFeet(me, rock, hole);     // merge review 11/16: one build of the fact
        int depth = feet.depth();
        boolean inHole = feet.hole();
        // run EI (the manager's fix): no rock over the head - the surface leg's target is the ring's highest standable
        // surface cell, nearest (SurfaceHeight.ringTarget): on flat ground the feet's own cell (no leg), in a pit the rim
        if (rock == 0) {
            java.util.function.IntBinaryOperator ground = (x, z) -> Jobs.ground(lv, x, z);     // job-hold-sight review 3 (rule 23 (2)): the hole's own column reader
            int[] t = io.github.mojolowjo.entropybot.world.SurfaceHeight.ringTarget(me, ground, (x, y, z) -> standableSky(lv, x, y, z));
            // 857599bc review: a leg only where a no-break walk cannot go (the ring's top more than 1 over the feet's surface)
            // run EM: a column whose top is a fluid is no step (the no-break walk cannot climb out of water onto the rim)
            io.github.mojolowjo.entropybot.world.SurfaceHeight.Column2 fluid = (x, z) -> fluidTop(lv, x, z);
            if (t != null && !io.github.mojolowjo.entropybot.world.SurfaceHeight.legNeeded(me, ground, t, fluid))     // the feet: no leg; the top kept for a boxed-in way out (run EM)
                return io.github.mojolowjo.entropybot.aa.NeedChain.Surface.noLeg(depth, me, inHole, t, Math.sqrt(Jobs.distSq(me, t)));
            if (t == null) return depth == 0 ? new io.github.mojolowjo.entropybot.aa.NeedChain.Surface(0, me[0], me[1], me[2], 0) : null;
            return new io.github.mojolowjo.entropybot.aa.NeedChain.Surface(depth, t[0], t[1], t[2], Math.sqrt(Jobs.distSq(me, t)), inHole);
        }
        double[] best = {Double.MAX_VALUE};
        int[] sky = skyCell(lv, me, best);
        if (sky != null) return new io.github.mojolowjo.entropybot.aa.NeedChain.Surface(depth, sky[0], sky[1], sky[2], best[0], inHole);
        // 0.39.z76 send-back 2 (runs AK, AL, AO: every "surface at x -64 z: unreachable" - the walk up aimed at the bottom of the
        // world, so no surface explore ever walked up first): the client keeps only MOTION_BLOCKING / WORLD_SURFACE (Jobs.surfaceNoLeaves)
        int top = Jobs.ground(lv, me[0], me[2]);       // job-hold-sight review 3: the one column reader
        if (!io.github.mojolowjo.entropybot.world.SurfaceHeight.known(top)) return null;     // z76 surface (rule 15): not known, never y -64
        return new io.github.mojolowjo.entropybot.aa.NeedChain.Surface(depth, me[0], top, me[2], Math.abs(top - me[1]), inHole);
    }

    /**
     * 0.39.z74 item 4: this dimension's base block - the noise settings its generator names (the jars' dimension / world
     * preset files, else the settings of the dimension's own id), their default block and deepslate rule. Null: no level,
     * the world-gen read not done, or no settings known for this dimension (rule 15: not known, no way offered). Loader
     * notes: vanilla ClientLevel#dimension; the data's JSON format (NoiseGeneratorSettings, its codec).
     */
    static io.github.mojolowjo.entropybot.aa.brain.GenWhere.Base baseHere() {
        Minecraft mc = Minecraft.getInstance();
        var ores = io.github.mojolowjo.entropybot.guard.WorldGenReader.ores();
        if (mc.level == null || ores == null) return null;
        return ores.baseOf(mc.level.dimension().location().toString());
    }

    /**
     * 0.39.z68: where a need word's blocks generate (GenWhere over the jars' placers, rule 19; the blocks: sourceBlocksOf,
     * the loot data and the own block). The read not done or failed: NOT_LOADED with that reason (rule 15).
     */
    public io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact whereOf(String word) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return io.github.mojolowjo.entropybot.aa.brain.GenWhere.notLoaded("no level");
        var ores = io.github.mojolowjo.entropybot.guard.WorldGenReader.ores();
        if (ores == null) {
            String f = io.github.mojolowjo.entropybot.guard.WorldGenReader.failed();
            return io.github.mojolowjo.entropybot.aa.brain.GenWhere.notLoaded(f != null ? "the world-gen read failed (" + f + ")" : "the world-gen read is not done");
        }
        // 0.39.z69 fix 2: only the placers this dimension's biomes list (run AA: the nether's blackstone_blobs made stone "both ways")
        var seen = biomesHere();
        if (seen == null) return io.github.mojolowjo.entropybot.aa.brain.GenWhere.notLoaded("this dimension's biomes are not known yet (the feet's chunk is not loaded)");
        // 0.39.z77 freeze (run BD 07:53:24): the placers and each word's fact kept while the dimension, its seen biomes and the
        // world-gen read are the same (was: the placer filter and the fact computed again for every word asked); freeze review 3:
        // this very level too (a rejoin to another world of the same dimension and biome count is new facts)
        var book = currentLootBook();      // the words' blocks come from the loot data: a new or newly ready book is a new key
        String key = levelId(mc.level) + " " + mc.level.dimension().location() + " " + seen.size() + " " + System.identityHashCode(ores) + " " + System.identityHashCode(book) + " " + (book != null && book.ready());
        if (!key.equals(whereKey)) {
            wherePlacers = io.github.mojolowjo.entropybot.guard.WorldGenFiles.placersIn(ores, seen.keySet(), namedBy(seen.values()));
            whereFacts.clear();
            whereKey = key;
        }
        var placers = wherePlacers;
        var f = whereFacts.computeIfAbsent(word, k -> {
            java.util.Set<String> blocks = new java.util.TreeSet<>();
            for (String part : k.split("\\|")) if (!part.isEmpty()) blocks.addAll(sourceBlocksOf(io.github.mojolowjo.entropybot.aa.NeedChain.word(part)));
            return io.github.mojolowjo.entropybot.aa.brain.GenWhere.of(blocks, placers, mc.level.getMinBuildHeight(), mc.level.getMaxBuildHeight());
        });
        return mc.player == null ? f : f.withFeet(Jobs.here(mc.player)[1]);     // 0.39.z69 fix 3: the peaks said from the feet
    }

    /** 0.39.z77 freeze: whereOf's kept placers and facts, and the key they were made for. */
    private String whereKey;
    private java.util.Collection<io.github.mojolowjo.entropybot.aa.brain.GenWhere.Placer> wherePlacers;
    private final Map<String, io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact> whereFacts = new java.util.HashMap<>();

    /**
     * one-planner: what the chain starts from: the bag, a table and a furnace known, the nearest known block of any item
     * ({@link #nearestSource}), the animals of a kind known ({@link #animalsKnown}), the loot data, and where the blocks
     * that drop an item generate ({@link #band}). Null while the senses are not ready.
     */
    /**
     * 0.39.z36 (rule 15): why {@link #needWorld} is null now, as one line: the senses run in aa's tick, which runs only while
     * aa is on; the time is the player's own tick count in this world (the game's, since the join or the last respawn).
     */
    String sensesNotReady() {
        LocalPlayer p = Minecraft.getInstance().player;
        long upS = p == null ? -1 : p.tickCount / 20;     // game fact: 20 ticks a second
        if (p == null) return io.github.mojolowjo.entropybot.aa.brain.Goals.notReadyLine("no player in a world", -1, "join a world, then try again");
        if (sensed == null && !on()) return io.github.mojolowjo.entropybot.aa.brain.Goals.notReadyLine("aa is off and the senses run only while it is on (none read yet)", upS, "aa on, then try again");
        if (sensed == null) return io.github.mojolowjo.entropybot.aa.brain.Goals.notReadyLine("the senses have not run yet (aa's tick has not read them)", upS, "try again");
        return io.github.mojolowjo.entropybot.aa.brain.Goals.notReadyLine("the senses ran but gave no bag facts", upS, "try again");
    }

    io.github.mojolowjo.entropybot.aa.NeedChain.World needWorld() {
        if (sensed == null || sensed.feas == null) return null;
        var in = bb.in;
        return new io.github.mojolowjo.entropybot.aa.NeedChain.World(in.bag, in.tableKnown, in.furnaceKnown,
                // 0.39.z77 stone (run CF 16:55:38): the lookup passes over the order's held spots (NeedChain.Lookup), the next nearest counts
                // review of w058-2: the lookup also says when no block could be a source by the owner's logs kind (Lookup#refused)
                ((io.github.mojolowjo.entropybot.aa.NeedChain.Lookup) (item, skip) -> { var s = nearestSource(item, skip); return s == null ? List.of() : List.of(s); })
                        .refusing(item -> c.cutFacts.noSource(io.github.mojolowjo.entropybot.aa.NeedChain.word(item))),
                this::animalsKnown, currentLootBook(), this::band, 0, LivePathPrice.INSTANCE, this::stationAt).withUses(AaRuntime::usesLeft).withStrip(io.github.mojolowjo.entropybot.aa.brain.StripWays.gate(this::strip)).withCave(this::caveWay)
                .withRooms(rooms(in.pos))
                // forecast (owner 2026-11-08): the orders' reserves the forecast bag may not place on a way back up (run JBJ-T2).
                // reserves-once (run 3 w070): computed now from the one store (Goals.orderReserves, as the lease's), never the
                // pushed ledger; an order's chain world replaces them with Goals.plannerReserves (its bag has the kept amounts off)
                .withReserves(orderReserves(false))
                .withWhere(new io.github.mojolowjo.entropybot.aa.NeedChain.WhereFacts(this::whereOf, once(this::surfaceOver), AaRuntime::feetNow, AaRuntime::baseHere))   // 0.39.z68; z69: the feet; z74: the base block
                // 0.39.z75 take 2 (run AJ 20:23:41 / 20:24:55): a station take short twice at one cell is out for every order
                .withoutSources(io.github.mojolowjo.entropybot.aa.moves.TakeHolds.INSTANCE.held(feetNow(), AaRuntime::stationStands,
                        io.github.mojolowjo.entropybot.aa.brain.Failures.movedV()));
    }

    /**
     * take 2: the station item's block stands at x y z now (null: the chunk is not loaded - not known, rule 15). Loader
     * notes: vanilla Level#isLoaded / getBlockState, BuiltInRegistries.
     */
    private static Boolean stationStands(int x, int y, int z, String item) {
        var lv = Minecraft.getInstance().level;
        if (lv == null) return null;
        var pos = new net.minecraft.core.BlockPos(x, y, z);
        if (!lv.isLoaded(pos)) return null;
        String id = item.contains(":") ? item : "minecraft:" + item;
        return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(pos).getBlock()).toString().equals(id);
    }

    /**
     * 0.39.z69 item 1: the feet cell now for the explore leaf's band walk (null: no player). 0.39.z78 J6b queue item 14 (run
     * ER: the floorless edge cell -10 61 69): the cell Baritone's searches start from (StepHands.searchStart: the fork's
     * pathStart, the supporting block off an edge) - the column the band leg is priced and walked from, as the step walks it.
     * Loader notes: vanilla LocalPlayer#blockPosition (Jobs.here); Baritone's impl PathingBehavior#pathStart.
     */
    private static int[] feetNow() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p == null ? null : StepHands.searchStart(Jobs.baritone(), p).cell();
    }

    /** 0.39.z68: a supplier read once per world snapshot (the sky scan runs only when an explore leaf asks). */
    private static <T> java.util.function.Supplier<T> once(java.util.function.Supplier<T> s) {
        Object[] box = {null};
        boolean[] done = {false};
        return () -> {
            if (!done[0]) { box[0] = s.get(); done[0] = true; }
            @SuppressWarnings("unchecked") T t = (T) box[0];
            return t;
        };
    }

    /** 0.39.z67 item 1: the solid-ground cells the bot stood on (newest first), kept per world and dimension. */
    private final io.github.mojolowjo.entropybot.aa.RoomCells roomCells = new io.github.mojolowjo.entropybot.aa.RoomCells();
    private String roomDim;

    /**
     * 0.39.z67 item 1 (run Y 09:26:14 / 09:31:16): the feet this tick as a cell with room when the bot stands on solid
     * ground - on the ground, out of water, a block with a sturdy top under the feet. Loader notes: vanilla Entity#onGround,
     * Entity#isInWater, Level#dimension, BlockState#isFaceSturdy(BlockGetter, BlockPos, Direction.UP).
     */
    private void stoodTick(LocalPlayer p, Minecraft mc) {
        String dim = mc.level.dimension().location().toString();
        if (!dim.equals(roomDim)) { roomCells.clear(); roomDim = dim; }
        int[] at = Jobs.here(p);
        var below = new net.minecraft.core.BlockPos(at[0], at[1] - 1, at[2]);
        boolean solid = p.onGround() && !p.isInWater()
                && mc.level.getBlockState(below).isFaceSturdy(mc.level, below, net.minecraft.core.Direction.UP);
        roomCells.stood(at, solid);
    }

    /**
     * 0.39.z67 item 1: the cells with room the chain may place near when placing near me failed where the bot stands: the
     * solid ground stood on (RoomCells) and the known stations (a station stands on ground the bot reached), from {@code me}.
     */
    private List<io.github.mojolowjo.entropybot.aa.NeedChain.Spot> rooms(int[] me) {
        List<io.github.mojolowjo.entropybot.aa.NeedChain.Spot> out = new ArrayList<>(roomCells.spots(me));
        for (String kind : List.of(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.CRAFT, io.github.mojolowjo.entropybot.aa.brain.ItemWorth.SMELT)) {
            var s = stationAt(kind);
            if (s != null && !s.unloaded()) out.add(new io.github.mojolowjo.entropybot.aa.NeedChain.Spot(s.x(), s.y(), s.z(), s.dist(), null));
        }
        // D14 (the owner 2026-10-28: "prefer not placing one that gets buried"; run EU: the furnace at the bottom of the spawn
        // shaft): below the surface, the surface cell over the bot (the one SurfaceHeight reader's) is a cell with room too -
        // when the fork finds no cell with room here (LegRules.noRoomEnd -> the place fact), the chain walks up and places there
        var over = surfaceOver();
        if (over != null && (over.depth() > 0 || over.hole()) && over.dist() >= 1)
            out.add(new io.github.mojolowjo.entropybot.aa.NeedChain.Spot(over.x(), over.y(), over.z(), over.dist(), null));
        return out;
    }

    /**
     * 0.39.z77 J2: a need word's ore a chunk slab at {@code y} (OreBand.perSlab over the feet column's features of the blocks
     * that drop it, the same read as {@link #strip}) - the playbook's one descent Y for several ores. NaN: no player, the
     * column's features not read, or none of the blocks placed here (rule 15: not known, never 0).
     */
    double perSlabAt(String word, Integer y) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || y == null) return Double.NaN;
        int[] at = Jobs.here(p);
        String key = mc.level.dimension().location() + " " + (at[0] >> 4) + " " + (at[2] >> 4) + " " + System.identityHashCode(io.github.mojolowjo.entropybot.guard.WorldGenReader.ores());
        if (!key.equals(columnKey) || columnCache == null) { columnCache = columnFeatures(mc, at); columnKey = columnCache == null ? null : key; }
        var here = columnCache;
        if (here == null) return Double.NaN;
        List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature> fs = new ArrayList<>();
        for (String b : new java.util.TreeSet<>(sourceBlocksOf(io.github.mojolowjo.entropybot.aa.NeedChain.word(word)))) {
            var l = here.get(b);
            if (l != null) fs.addAll(l);
        }
        return fs.isEmpty() ? Double.NaN : io.github.mojolowjo.entropybot.aa.brain.OreBand.perSlab(fs, y);
    }

    /**
     * 0.39.z43: the strip facts of a need word (NeedChain.StripBand): the blocks that drop it (sourceBlocksOf: the loot data
     * and its own block) that have a height-placed world-gen feature in this dimension ({@link #ORE_FEATURES}, read with the
     * catalog), the band's best layer at or below the feet (OreBand.bestY; z75: the feet's own Y counts under ground), its expected ore per chunk, where the bot stands
     * and faces, and the block the world has at that Y under the bot (loaded: its break is priced; else none, the ore's own).
     * Null: no world-gen placement read (multiplayer), no player, or none of the blocks is placed at or below the feet.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.StripBand strip(String word) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return null;
        int[] at = Jobs.here(p);
        String key = mc.level.dimension().location() + " " + (at[0] >> 4) + " " + (at[2] >> 4) + " " + System.identityHashCode(io.github.mojolowjo.entropybot.guard.WorldGenReader.ores());
        if (!key.equals(columnKey) || columnCache == null) { columnCache = columnFeatures(mc, at); columnKey = columnCache == null ? null : key; }
        var here = columnCache;
        if (here == null) return null;
        List<String> ores = new ArrayList<>();
        List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature> fs = new ArrayList<>();
        for (String b : new java.util.TreeSet<>(sourceBlocksOf(io.github.mojolowjo.entropybot.aa.NeedChain.word(word)))) {
            var l = here.get(b);
            if (l == null || l.isEmpty()) continue;
            ores.add(b);
            fs.addAll(l);
        }
        if (ores.isEmpty()) return null;
        int[] me = Jobs.here(p);
        // 0.39.z75 item 2c (run AF 18:22: under ground in coal's band, no coal way): the feet in the rock (no sky over the head,
        // as SenseRuntime's skyAbove) make the feet's own Y a strip Y. Loader notes: vanilla Level#canSeeSky(BlockPos)
        boolean inRock = !mc.level.canSeeSky(new net.minecraft.core.BlockPos(me[0], me[1] + 1, me[2]));
        Integer y = io.github.mojolowjo.entropybot.aa.brain.OreBand.bestY(fs, me[1], inRock);
        if (y == null) return null;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (var ft : fs) { lo = Math.min(lo, ft.lo()); hi = Math.max(hi, ft.hi()); }
        String host = null;
        var pos = new net.minecraft.core.BlockPos(me[0], y, me[2]);
        // 0.39.z55 item 3 (run N: 25 of 75 "no progress" answers were walks to y 96 straight above the bot - OreBand.bestY's
        // lowest peak above the feet, coal's; the price searched a pillar into open air for a strip with no rock): a band Y
        // at or above the ground's top in this loaded column is no strip here, said once per column and Y, never searched
        // z55 review 1 (rule 15), the guard's two branches: a band Y at or below the feet is the old path (the priced path
        // down tells, the fork answers "chunks not loaded" itself); a band Y above the feet is asked of the column: its
        // chunk not loaded here = "not loaded", said with that reason and nothing priced (no pillar search into the unknown)
        if (y > me[1] && !mc.level.hasChunkAt(pos)) {
            String said = "unloaded " + (me[0] >> 4) + "," + (me[2] >> 4) + "," + y;
            if (stripAirSaid.add(said)) LOG.info("[entropybot] aa: strip at y {} for {}: not loaded - the column's chunk is not loaded, so whether rock is there is not known (no walk priced; asked again later)", y, word);
            return null;
        }
        if (y > me[1]) {
            // loader note: vanilla Level#getHeight with a heightmap the client keeps (MOTION_BLOCKING; leaves count as ground: a
            // tree only keeps the strip)
            int top = io.github.mojolowjo.entropybot.world.SurfaceHeightLive.top(mc.level, me[0], me[2]);   // z76 surface 2: the one heightmap reader
            if (!io.github.mojolowjo.entropybot.world.SurfaceHeight.known(top)) {         // rule 15: no data in the column - not known, no strip priced
                String said = "unknown " + (me[0] >> 4) + "," + (me[2] >> 4) + "," + y;
                if (stripAirSaid.add(said)) LOG.info("[entropybot] aa: strip at y {} for {}: not known - the column's ground height is not known (no heightmap data; no walk priced, asked again later)", y, word);
                return null;
            }
            if (y >= top) {
                String said = (me[0] >> 4) + "," + (me[2] >> 4) + "," + y;
                if (stripAirSaid.add(said)) LOG.info("[entropybot] aa: strip at y {} for {}: no rock there - the ground here ends at y {} (the band's peak lies in the open air above this column; no walk priced)", y, word, top - 1);
                return null;
            }
        }
        if (mc.level.hasChunkAt(pos)) {
            var st = mc.level.getBlockState(pos);
            if (!st.isAir()) host = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString();
        }
        // 0.39.z62 item 1b (run S 04:57:22-30: the re-price after crafting at the new table faced the table, so the strip's
        // heading - the facing - turned east, straight into it): the headings in the order tried - a tunnel of these ores at
        // this Y already started (its saved progress: resume it), then the facing, then clockwise - less one whose start
        // cells Baritone will not break (only read when the strip starts at the feet; deeper, the start is dug down to)
        List<String> order = io.github.mojolowjo.entropybot.aa.brain.StripOrder.headingOrder(
                StripStep.startedHeading(ores, y), p.getDirection().getName());
        List<String> open = new ArrayList<>();
        List<String> shut = new ArrayList<>();
        for (String h : order) {
            String why = y == me[1] ? startBlocked(mc.level, me, h) : null;
            if (why == null) open.add(h);
            else shut.add(h + " (" + why + ")");
        }
        // 0.39.z78 dz: the band's other levels from this cell (a slab apart, at or below the feet), for a start whose every
        // heading is held or blocked (NeedChain.shutAlts)
        var otherYs = io.github.mojolowjo.entropybot.aa.brain.OreBand.otherYs(fs, y, inRock ? me[1] : Math.min(me[1], y));
        if (open.isEmpty()) {
            String said = "shut " + me[0] + "," + me[1] + "," + me[2];
            if (stripAirSaid.add(said)) LOG.info("[entropybot] aa: strip at y {} for {}: every heading is blocked at its start here: {} - the strip way prices fresh ground and the band's other levels", y, word, String.join(", ", shut));
            StripStep.areasLoaded();
            // 0.39.z78 dz (rule 1): a start blocked in every heading is a fact about this cell - the band stays, shut
            return new io.github.mojolowjo.entropybot.aa.NeedChain.StripBand(ores, lo, hi, y,
                    io.github.mojolowjo.entropybot.aa.brain.OreBand.perSlab(fs, y), me[0], me[2], me[1], order.get(0), host, order, 0, otherYs, shut);
        }
        if (!shut.isEmpty()) {
            String said = "shut " + me[0] + "," + me[1] + "," + me[2] + " " + shut;
            if (stripAirSaid.add(said)) LOG.info("[entropybot] aa: strip at y {} for {}: heading left out, blocked at its start: {}", y, word, String.join(", ", shut));
        }
        StripStep.areasLoaded();                         // 0.39.z64 item 4: this world's seen strip areas price the way
        return new io.github.mojolowjo.entropybot.aa.NeedChain.StripBand(ores, lo, hi, y,
                io.github.mojolowjo.entropybot.aa.brain.OreBand.perSlab(fs, y), me[0], me[2], me[1], open.get(0), host, open, 0, otherYs, null);
    }

    /**
     * 0.39.z62 item 1b: why a strip from the feet {@code me} in heading {@code h} is blocked at its first cell (feet and head
     * height): a block inside a keep-out / no-break box (first, whatever its structure fact), a block on Baritone's
     * blocksToAvoidBreaking (a station by default) that BreakPolicy.structure refuses (0.39.z78 J5 1b: one break authority -
     * the bot's own table in its own area is no longer a block "Baritone will not break") or one no tool breaks (destroy speed below 0); null: open (an unloaded cell is not known to be
     * blocked: open, the strip says more). Loader notes: vanilla Level#getBlockState / BlockState#getDestroySpeed, Baritone's
     * Settings; the structure fact via PolicyRuntime.structureFacts (client level).
     */
    private static String startBlocked(net.minecraft.world.level.Level lv, int[] me, String h) {
        var avoid = baritone.api.BaritoneAPI.getSettings().blocksToAvoidBreaking.value;
        String gdim = io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv);
        return io.github.mojolowjo.entropybot.aa.brain.StripOrder.startBlocked(me, h, c -> {      // z62 review 4: the pure walk, tested
            var q = new net.minecraft.core.BlockPos(c[0], c[1], c[2]);
            if (!lv.isLoaded(q)) return null;
            var st = lv.getBlockState(q);
            String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString().replaceFirst("^minecraft:", "");
            if (!st.isAir()) {
                // j5s1 re-review (rule 16): keep-out / no-break first, whatever the structure fact; then the structure rule
                // for a blocksToAvoidBreaking block (StripOrder.breakRefused)
                boolean avoided = avoid.contains(st.getBlock());
                var f = avoided ? io.github.mojolowjo.entropybot.guard.PolicyRuntime.structureFacts(lv, gdim, q) : null;
                String refused = io.github.mojolowjo.entropybot.aa.brain.StripOrder.breakRefused(id, c, io.github.mojolowjo.entropybot.guard.Guard.INSTANCE.core.policy(),
                        gdim, avoided, f == null ? null : f.structure(), f != null && f.placedByMe());
                if (refused != null) return refused;
            }
            if (!st.isAir() && st.getDestroySpeed(lv, q) < 0) return id + " at " + c[0] + " " + c[1] + " " + c[2] + " cannot be broken";
            return null;
        });
    }

    /**
     * 0.39.z44: the cave way's facts for a need word (NeedChain.CaveWay): the nearest known cave mouth (Sightings, seen:
     * CAVE_DETECTION option 1), the first block that drops the word and the game tags as an ore (c:ores), and Seen's cave
     * world-gen estimate for its family (information; 0.39.z78 J6d: the price is the walks - to the lip, then to the record's
     * unseen cell nearest the entry). Null: no world, no mouth known,
     * or no ore block gives the word.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.CaveWay caveWay(String word) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        var pass = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE;
        var sg = pass.sightings();
        String dim = pass.dim();
        if (p == null || sg == null || dim == null) return null;
        String ore = null;
        for (String b : new java.util.TreeSet<>(sourceBlocksOf(io.github.mojolowjo.entropybot.aa.NeedChain.word(word))))
            if (io.github.mojolowjo.entropybot.aa.brain.ItemWorth.hasTag(b, "c:ores")) { ore = b; break; }
        if (ore == null) return null;
        int[] me = Jobs.here(p);
        // 0.39.z78 J6 (the owner's ruling 2026-10-27 late): the cave way stands on a KNOWN cave (the rays credited its index
        // volume, Sightings.KnownCave), the one the caving step enters: its entry cell, its size for the minutes it holds
        var known = sg.knownCaves(dim, me[0], me[1], me[2], io.github.mojolowjo.entropybot.aa.brain.GameClock.ms());
        String fam = io.github.mojolowjo.entropybot.cave.OreSpec.family(ore);
        // 0.39.z78 J6b (D12): the planner reads the cave RECORD (the one store): the nearest known cave offered for the family
        // (not done, or done with its ore seen and left), whose depth band holds where the ore generates; its unseen cells'
        // minutes, the ore seen there and left, the yield measured there once walked (the prior before)
        var where = whereOf(ore);
        // 0.39.z78 J6c (owner: "take in account for modded as well"): the yield's placements are every one that places a block
        // giving the need (the loot data's blocks, vanilla and modded), not the one ore block named here
        var gen = whereOf(word);
        boolean bandKnown = where != null && where.kind() != io.github.mojolowjo.entropybot.aa.brain.GenWhere.Kind.NOT_LOADED && where.band();
        // run EM (rule 23 (1); run EM 04:01:48-04:06:24: the loop returned the nearest cave alone - a SMALL one the planner
        // dropped - and the LARGE 183 65 49 was never asked): EVERY known cave offered for the family, nearest first; the
        // planner ranks them, drops one that holds under the need with its reason and asks the next (NeedChain.caveAlts)
        List<io.github.mojolowjo.entropybot.aa.NeedChain.CaveWay> ways = new ArrayList<>();
        var idx = pass.caveIndex();
        int feetRoot = idx.volumeAt(me[0], me[1], me[2]);
        // run EY review (cost): the lip test is asked for the openings of the nearest pathCost.pricedTop caves only - the ones
        // the planner prices walks to (rule 18 as amended: the rest are ranked, never walked); a farther cave's openings are
        // not judged (kept, not known) until it is among the nearest. known is nearest first (Sightings.knownCaves).
        int judged = 0, judgeTop = (int) Math.max(1, Tuning.get("pathCost.pricedTop"));
        for (var k : known) {
            boolean judgeLips = judged++ < judgeTop;
            var f = sg.caveFacts(dim, k.x(), k.y(), k.z());
            // run EO (rule 7): a cave left out is said with its reason (NeedChain.caveAlts), never dropped silently
            String out = null;
            if (f != null && f.stuck()) out = "its last walk gained nothing and nothing new is known of it since (stuck)";
            else if (f != null && !f.offeredFor(fam)) out = "explored to its end with no " + fam + " seen and left (done)";
            else if (bandKnown && !k.depth().overlaps(where.lo(), where.hi())) out = "its depth " + k.depth() + " is off where " + ore + " generates (" + where.lo() + ".." + where.hi() + ")";
            // 0.39.z78 J6c (the owner's rulings 2026-10-28): the world-gen estimate - the cave's air-exposed blocks by Y x the
            // share every jar's placements give the need's ore there, less the air-exposure discard (CaveYield). J6d: shown
            // (aa why, aa cave list) and the share's count, never the price (the price is the walks); the one data fact kept:
            // an ore that generates nowhere in the cave's Y range makes it no source (said); not known yet: no out (rule 15)
            var ex = sg.caveExposure(dim, k.x(), k.y(), k.z());
            var pr = io.github.mojolowjo.entropybot.aa.brain.CaveYield.of(word, gen, ex == null ? null : ex.byY(), ex == null ? 0 : ex.blocks(),
                    ex != null && ex.open(), ex != null && ex.done(), f == null ? 0 : f.cellCount(), io.github.mojolowjo.entropybot.aa.brain.Unit.walkBps(),
                    ex == null ? -1 : ex.looked());   // count-so-far: the estimate on the part counted while the count runs
            if (out == null && pr.noData()) out = pr.why() + ": the cave way is not priced for it";
            else if (out == null) out = io.github.mojolowjo.entropybot.aa.brain.CaveYield.noSource(pr, word, f == null ? 0 : f.left(fam));
            double unseenShare = f != null && f.cellCount() > 0 ? f.unseen() / (double) f.cellCount() : 1;   // structural: nothing seen yet - all of it
            double expected = pr.known() ? pr.expected() * unseenShare : Double.NaN;
            double explored = f != null && f.cellCount() > 0 ? f.explored() : Double.NaN;
            // run EM: the minutes it holds from its fed cells - the record's unseen part once fed; while it is being fed,
            // the index's volume now (O(1)) less what is seen; the size bucket only when nothing of it is fed (rule 15)
            long cells = -1;
            if (f != null && f.loaded()) cells = f.unseen();
            else if (f != null && f.cellCount() > 0) {
                int root = idx.volumeAt(k.x(), k.y(), k.z());
                var v = root < 0 ? null : idx.volume(root);
                cells = v == null ? f.unseen() : Math.max(0, v.cells() - (f.cellCount() - f.unseen()));
            }
            // job-handover (run JBB 08:37:57: a tunnel broke into a 29228-cell cave, its record had nothing fed yet, unseenMinutes
            // -1 and expected NaN): a record with nothing measured takes the index volume's cells (all unseen)
            var passages = sg.cavePassageList(dim, k.x(), k.y(), k.z());
            boolean unmeasured = passages == null && cells < 0;
            if (unmeasured) {
                int root = idx.volumeAt(k.x(), k.y(), k.z());
                var v = root < 0 ? null : idx.volume(root);
                if (v != null && v.cells() > 0) cells = v.cells();
                else unmeasured = false;
            }
            var dens = caveDensity(List.of(dim, k.x(), k.y(), k.z(), fam), gen, pr, ex, f, fam);
            if (unmeasured && gen != null) {
                // the band model's density at its Y (the placements' share per cave-wall block, game data) x its cells
                dens = io.github.mojolowjo.entropybot.cave.CaveWalk.Density.sampled(y -> gen.curve(y, true) / io.github.mojolowjo.entropybot.aa.brain.CaveYield.LAYER_BLOCKS,
                        io.github.mojolowjo.entropybot.aa.NeedChain.UNMEASURED + k.y());
                if (Double.isNaN(expected)) expected = cells * dens.at(k.y());
            }
            double unseen = cells < 0 ? -1
                    : cells / (double) io.github.mojolowjo.entropybot.sense.CaveIndex.CROSS_SECTION / io.github.mojolowjo.entropybot.aa.brain.Unit.walkBps() / 60.0;   // structural: seconds a minute
            // run EO (rule 23 (1)): the bot stands inside this cave's volume - its branches are the way from here, ranked first
            // run ES (rule 23 (2); 08:49:56 / 08:52:37: the feet in a mined ore cell beside the cave - the index never takes in a dug
            // cell - priced a lip walk from deep inside): also the record's own reader of "in the cave", the stand's
            // (CaveRecord.cellInReach: a cave cell within the eyes' reach of the feet)
            // review of 2394a868: the record alone (in reach AND in sight, as GoalReachBlock), the index's volume only while unfed
            boolean inside = sg.caveHolds(dim, k.x(), k.y(), k.z(), me[0], me[1], me[2], c -> StepHands.seesCell(p, me[0], me[1], me[2], c),
                    () -> feetRoot >= 0 && feetRoot == idx.volumeAt(k.x(), k.y(), k.z()));
            // run EY (rule 23 (2)): the openings judged by the lip step's own test (LipGoals) before any walk is priced: one
            // with no standable cell within reach and sight (its cells loaded) is left out with its reason; one whose cube is
            // not loaded is not known and stays (rule 15); every opening out = the cave is out, said (rule 7)
            var lp = judgeLips ? io.github.mojolowjo.entropybot.cave.ExploreRules.lipsWithStand(lips(pass, k, me), o -> LipGoals.lipOf(p, o))
                    : new io.github.mojolowjo.entropybot.cave.ExploreRules.Lips(lips(pass, k, me), java.util.Map.of());
            if (out == null && !inside && lp.kept().isEmpty() && !lp.out().isEmpty())
                out = "no standable cell within reach and sight of any of its " + lp.out().size() + " known opening(s) (the lip test)";
            ways.add(new io.github.mojolowjo.entropybot.aa.NeedChain.CaveWay(k.x(), k.y(), k.z(), Math.sqrt(Jobs.distSq(me, new int[]{k.x(), k.y(), k.z()})),
                    ore, fam, expected, explored, k.size(), unseen, leftKeys(sg.caveLeft(dim, k.x(), k.y(), k.z(), fam)), lp.kept())
                    .withOut(out).withInside(inside).withBasis(pr.why()).withLipOut(lp.out())
                    .withSpace(f == null ? null : f.x() + "," + f.y() + "," + f.z())   // job-planner-stick: its record (a merged entry reads the kept record): the space a failed caving holds
                    .withPassages(passages)
                    .withDensity(dens));   // job-price: the passages' ore by the record's game data; D15 pass two: the walk inside is priced on the record's passages (held while a caving step runs)
        }
        if (ways.isEmpty()) return null;
        ways.sort(java.util.Comparator.comparing((io.github.mojolowjo.entropybot.aa.NeedChain.CaveWay w) -> !w.inside()));   // stable: the inside cave first, then nearest
        return ways.get(0).withMore(ways.subList(1, ways.size()));
    }

    /**
     * Job-price (run JAO): the order's ore per unseen cell of one cave - game data when the placement fact and the record's
     * air-exposed count are known (CaveYield's share per block at a Y x the record's blocks per cell), else the record's
     * seen rate of the family, else the fallback (CaveWalk.Density#of says which).
     */
    /** job-tick: the per-record Density, sampled once and kept until the record's counts or placement fact change. */
    static final io.github.mojolowjo.entropybot.cave.CaveWalk.Density.Cache DENSITIES = new io.github.mojolowjo.entropybot.cave.CaveWalk.Density.Cache();

    private static io.github.mojolowjo.entropybot.cave.CaveWalk.Density caveDensity(Object record, io.github.mojolowjo.entropybot.aa.brain.GenWhere.Fact gen,
            io.github.mojolowjo.entropybot.aa.brain.CaveYield.Prior pr, io.github.mojolowjo.entropybot.sense.CaveRecord.Exposure ex,
            io.github.mojolowjo.entropybot.sense.CaveRecord.Facts f, String fam) {
        java.util.function.IntToDoubleFunction perBlock = pr.known() && gen != null
                ? y -> gen.curve(y, true) / io.github.mojolowjo.entropybot.aa.brain.CaveYield.LAYER_BLOCKS : null;
        int[] v = f == null ? null : f.ores().get(fam);
        int seen = v == null ? 0 : v[0] + v[1];
        long seenCells = f == null ? 0 : Math.max(0, f.cellCount() - f.unseen());
        // count-so-far: while the count runs the blocks counted are those round the cells LOOKED round - their ratio, not the
        // blocks so far over every cell fed
        long cells = pr.soFar() && ex != null ? ex.looked() : f == null ? 0 : f.cellCount();
        return DENSITIES.get(record, gen, perBlock, ex == null ? 0 : ex.blocks(), cells, seen, seenCells);
    }

    /** J6b run EF (3): the cave's entry first, then up to 3 other openings of its volume (the next lips to try). */
    private static List<int[]> lips(io.github.mojolowjo.entropybot.sense.ChunkPass pass, io.github.mojolowjo.entropybot.sense.Sightings.KnownCave k, int[] me) {
        List<int[]> out = new ArrayList<>();
        out.add(new int[]{k.x(), k.y(), k.z()});
        out.addAll(pass.caveIndex().otherOpenings(k.x(), k.y(), k.z(), me[0], me[1], me[2], 3));   // structural: a few other openings, nearest first
        return out;
    }

    /** J6b review 6: the record's left ore cells as the planner's spot keys ("x,y,z", NeedChain.Spot.key: what a collect way takes). */
    private static List<String> leftKeys(List<int[]> cells) {
        List<String> out = new ArrayList<>();
        for (int[] c : cells) out.add(c[0] + "," + c[1] + "," + c[2]);
        return out;
    }

    /** 0.39.z78 J6: aa status: "caves: N known by rays (M volumes credited, K chunks indexed)". */
    String cavesLine() {
        var pass = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE;
        var sg = pass.sightings();
        String dim = pass.dim();
        if (sg == null || dim == null) return "caves: no world";
        return "caves: " + sg.allKnownCaves(dim).size() + " known by rays (" + pass.caveIndex().credited().size() + " volumes credited, " + pass.caveIndex().chunks() + " chunks indexed)";
    }

    /** 0.39.z78 J6: aa debug: the known caves nearest first, then the credited volumes (aa cave list's text). */
    String cavesDebug() {
        var pass = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE;
        var sg = pass.sightings();
        String dim = pass.dim();
        LocalPlayer p = Minecraft.getInstance().player;
        if (sg == null || dim == null || p == null) return cavesLine();
        return cavesLine() + "\n" + io.github.mojolowjo.entropybot.sense.CaveList.text(sg.allKnownCaves(dim), c -> sg.caveFacts(dim, c.x(), c.y(), c.z()), pass.caveIndex().credited(),
                pass.caveIndex().truth(p.getBlockX(), p.getBlockY(), p.getBlockZ(), (int) Math.floor(io.github.mojolowjo.entropybot.aa.brain.Tuning.get("cave.exploreTowardM"))),
                (int) Math.floor(io.github.mojolowjo.entropybot.aa.brain.Tuning.get("cave.exploreTowardM")), pass.caveIndex().counts(), pass.caveRaysStatus(), p.getX(), p.getY(), p.getZ());   // run EE: the index's truth (a debug read)
    }

    /**
     * 0.39.z33: the uses left of the bag's best stack of {@code id}, from the item's data components (MAX_DAMAGE, DAMAGE;
     * {@link io.github.mojolowjo.entropybot.aa.brain.ToolUses}); no such stack: unlimited (it breaks nothing in a chain).
     */
    static Integer usesLeft(String id) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return io.github.mojolowjo.entropybot.aa.brain.ToolUses.UNKNOWN;
        int best = Integer.MIN_VALUE;
        for (net.minecraft.world.item.ItemStack st : p.getInventory().items) {
            if (st.isEmpty() || !net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString().equals(id)) continue;
            boolean mod = false;
            for (var tc : st.getComponents()) {
                var key = net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(tc.type());
                if (key != null && !"minecraft".equals(key.getNamespace())) { mod = true; break; }
            }
            boolean tool = st.has(net.minecraft.core.component.DataComponents.TOOL) || st.is(net.minecraft.tags.ItemTags.PICKAXES);
            Integer dmg = st.get(net.minecraft.core.component.DataComponents.DAMAGE);
            int u = io.github.mojolowjo.entropybot.aa.brain.ToolUses.of(st.get(net.minecraft.core.component.DataComponents.MAX_DAMAGE), dmg == null ? 0 : dmg, tool, mod);
            best = Math.max(best, u);
        }
        return best == Integer.MIN_VALUE ? io.github.mojolowjo.entropybot.aa.brain.ToolUses.UNLIMITED : best;
    }

    /** station-memory (0.39.z14): where the known station of the recipe kind stands (the craft step's own lookup); null: none. */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot stationAt(String kind) {
        // rule 15: only a known station is a spot; not loaded means no item data, so the chain has no recipes to plan a
        // craft from (ItemWorth empty); none is none
        if (!(c.crafting.knownStation(kind) instanceof io.github.mojolowjo.entropybot.aa.StationFact.Known k)) return null;
        var at = io.github.mojolowjo.entropybot.aa.Nearby.byPath(k.spots(), LivePathPrice.INSTANCE);   // 0.39.z42 (rule 18): by the complete path
        // 0.39.z30, rule 15: a remembered station whose chunk is not loaded is "not loaded", not "known": priced as remembered, marked unverified
        var lv = Minecraft.getInstance().level;
        return lv != null && !lv.isLoaded(new net.minecraft.core.BlockPos(at.x(), at.y(), at.z())) ? at.notLoaded() : at;
    }

    /** one-planner: the chain for an "I need N of X" step as it starts (the facts of that moment); no chain: why. */
    io.github.mojolowjo.entropybot.aa.moves.Steps.Routine obtainSteps(io.github.mojolowjo.entropybot.aa.moves.Step.Obtain o) {
        var w = needWorld();
        if (w == null) return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(null, "no facts for the chain yet (the senses are not ready)");
        var ch = io.github.mojolowjo.entropybot.aa.NeedChain.of(o, w);
        LOG.info("[entropybot] aa: {}: {}", o.text(), ch.why());
        if (!ch.ok()) return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(null, ch.why());
        return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(ch.steps(), null, ch.uses());   // 0.39.z61: with its counts
    }

    /**
     * D1 ledger (job-d1): the chain for an Obtain on the bag less what the later steps of the run reserve
     * ({@link io.github.mojolowjo.entropybot.aa.moves.Reservations#free}): a need that would take a reserved count is planned
     * as obtaining the shortfall. The held counts are said in the plan's line.
     */
    io.github.mojolowjo.entropybot.aa.moves.Steps.Routine obtainSteps(io.github.mojolowjo.entropybot.aa.moves.Step.Obtain o, io.github.mojolowjo.entropybot.aa.moves.Reservations later) {
        var rs = later == null ? List.<baritone.api.process.Reserves.Reserve<String>>of() : later.chain();
        if (rs.isEmpty()) return obtainSteps(o);
        var w = needWorld();
        if (w == null) return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(null, "no facts for the chain yet (the senses are not ready)");
        var held = io.github.mojolowjo.entropybot.aa.moves.Reservations.held(rs, w.bag());
        var ch = io.github.mojolowjo.entropybot.aa.NeedChain.of(o, w.withBag(io.github.mojolowjo.entropybot.aa.moves.Reservations.free(rs, w.bag())));
        LOG.info("[entropybot] aa: {}: {} (planned around {}; held from the bag: {})", o.text(), ch.why(), later.ledgerText(), held.isEmpty() ? "nothing" : held);
        if (!ch.ok()) return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(null, ch.why());
        return new io.github.mojolowjo.entropybot.aa.moves.Steps.Routine(ch.steps(), null, ch.uses());
    }

    /**
     * 0.39.z61 (D1 J2; owner's ruling 1, option c): the orders' ORDER reserves for the run's lease - the running order's target
     * (the typed task's re-plan names its desire, "goal.&lt;key&gt;") and every finished order's items (Goals.orderReserves,
     * each lowered to what the bag still holds), and what the bag holds for the -d orders' deposits (Goals.kept).
     */
    java.util.List<baritone.api.process.Reserves.Reserve<String>> orderReserves() { return orderReserves(true); }

    /**
     * {@code prune} false (reserves-once review: the planner's world read): the same reserves over copies of the finished
     * list, so a read never lowers or drops a finished entry; only the lease's push prunes the store (as before).
     */
    private java.util.List<baritone.api.process.Reserves.Reserve<String>> orderReserves(boolean prune) {
        io.github.mojolowjo.entropybot.aa.brain.Goals.Goal running = null;
        var rp = taskReplan;
        if (typedRun && rp != null) for (var g : io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb)) if (g.id().equals(rp.desire())) running = g;
        // deposit-kept, placing (owner's yes 2026-11-16): the -d amounts in the bag too, whichever order runs
        var finished = io.github.mojolowjo.entropybot.aa.brain.Goals.finished(bb);
        if (!prune) finished = io.github.mojolowjo.entropybot.aa.brain.Goals.copies(finished);
        return io.github.mojolowjo.entropybot.aa.brain.Goals.orderReserves(running, finished, bb.in.bag,
                io.github.mojolowjo.entropybot.aa.brain.Goals.keptPer(bb));
    }

    /**
     * deposit-kept, steps: what the run on the runner may not use up from the bag (Goals.keptForRun; empty: nothing).
     *
     * <p>Merge review 2026-11-23 (typedRun stays set after the task's run ended, so the line's deposit run that followed was
     * read as "an order's run" and its own amounts were taken off its free bag; the same stale answer was the protective
     * one for an owner one-shot): asked by whose run it is, not by the flag alone - the brain's task (the deposit goal's
     * included since deposit-goal stage 4: Goals.keptForRun leaves it its owed amounts to put away): an order's as before (its goal left: a carried run, every
     * kept amount), a task that is no order's: the bag as it is, as before; any other run (an owner one-shot, a job):
     * every kept amount.
     */
    java.util.Map<String, Integer> keptFromOthers() { return kept(false); }

    /**
     * reserves-once (b): the same reader asked what the run may not USE UP (a craft's or a smelt's input, the smelt's fuel):
     * every kept -d amount, the running order's own included (Goals.keptForRun with consume). The crafts' plan bag reads this.
     */
    java.util.Map<String, Integer> keptFromUse() { return kept(true); }

    private java.util.Map<String, Integer> kept(boolean consume) {
        var rp = taskReplan;
        boolean task = taskStarting || (typedRun && runner.taskHolds());
        if (!task) return io.github.mojolowjo.entropybot.aa.brain.Goals.keptForRun(bb, null, true, consume);
        return io.github.mojolowjo.entropybot.aa.brain.Goals.keptForRun(bb, rp == null ? null : rp.desire(), rp != null, consume,
                typedStartMs >= 0 ? typedStartBag : null);      // job-review-leftovers (4): the one start-bag store
    }

    /** The task's run is being started on the runner: its first step runs before the runner is marked as the task's (runTyped). */
    private boolean taskStarting;

    /**
     * 0.39.z61 (D1 3.7): aa why / aa status's reserve line: "reserved: stone_crafting_materials 8 (craft furnace), ... | spare to
     * place: 92 (cobblestone 92)" - the run's table, the last dry-run shortage, and the fork's lease's spare throwaway.
     */
    String reserveLine() {
        LocalPlayer p = Minecraft.getInstance().player;
        return "reserved: " + c.stepRun.steps.reservesText() + " | spare to place: " + (p == null ? "unknown (not in a world)" : io.github.mojolowjo.entropybot.engine.RunThrowaway.spareLine(p));
    }

    /**
     * one-planner: the animals of a kind known now: those in view within the hunt's reach, then the herds seen earlier (the
     * sightings, confidence and distance within the food set's limits), nearest first. Never throws (empty on a failure, logged).
     */
    List<io.github.mojolowjo.entropybot.aa.NeedChain.Mob> animalsKnown(String type) {
        List<io.github.mojolowjo.entropybot.aa.NeedChain.Mob> out = new ArrayList<>();
        try {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            if (p == null || mc.level == null) return out;
            int[] me = Jobs.here(p);
            for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, p.getBoundingBox().inflate(io.github.mojolowjo.entropybot.commands.StepRun.animalRange()))) {
                if (!e.isAlive() || !net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString().equals(type)) continue;
                out.add(new io.github.mojolowjo.entropybot.aa.NeedChain.Mob(type, e.getBlockX(), e.getBlockY(), e.getBlockZ(), p.distanceTo(e)));
            }
            for (var h : herds(mc.level, me)) {
                String id = h.type().indexOf(':') >= 0 ? h.type() : "minecraft:" + h.type();
                if (!id.equals(type) || h.conf() < io.github.mojolowjo.entropybot.aa.FoodOptions.herdMinConf() || h.dist() > io.github.mojolowjo.entropybot.aa.FoodOptions.herdMax()) continue;
                out.add(new io.github.mojolowjo.entropybot.aa.NeedChain.Mob(type, h.x(), h.y(), h.z(), h.dist()));
            }
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: animals known of {}: {}", type, e.toString());
        }
        out.sort(java.util.Comparator.comparingDouble(io.github.mojolowjo.entropybot.aa.NeedChain.Mob::dist));
        return out;
    }

    /**
     * one-planner: {minY, maxY} where the blocks that drop the item generate (the loot data's blocks and the item's own
     * block, the worldgen read at load); null: none of them generates, or no worldgen was read (multiplayer).
     */
    int[] band(String item) {
        // 0.39.z69 fix 2 (run AA: #stone_tool_materials got the nether's blackstone band 5..31 in the overworld - the catalog's
        // Y ranges merge every dimension): the ore features of the biomes this dimension has shown (WorldGenFiles.placedIn)
        var here = dimFeatures();
        if (here == null) return null;
        return io.github.mojolowjo.entropybot.guard.WorldGenFiles.band(here, sourceBlocksOf(item));
    }

    /** 0.39.z69 fix 2: dimension -> the biomes its chunks showed the bot (id -> holder, for the biome modifiers' synced tags). */
    private final Map<String, Map<String, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>>> dimBiomes = new java.util.HashMap<>();

    /** 0.39.z77 price review 4: the level the biome and where caches were made in (weak: never kept alive) and its number. */
    private java.lang.ref.WeakReference<net.minecraft.world.level.Level> cacheLevel = new java.lang.ref.WeakReference<>(null);
    private int levelSerial;

    /** 0.39.z77 price review 4: this level's number - a new level (a rejoin, another world) clears the seen biomes and counts on (no identity hash, no collision). */
    private int levelId(net.minecraft.world.level.Level lv) {
        if (cacheLevel.get() != lv) {
            cacheLevel = new java.lang.ref.WeakReference<>(lv);
            levelSerial++;
            dimBiomes.clear();
        }
        return levelSerial;
    }
    private String dimFeaturesKey;
    private Map<String, List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature>> dimFeaturesCache;

    /**
     * 0.39.z69 fix 2: the biomes of the bot's dimension seen so far, with the feet column's added now (the client's biome
     * cells, sent by the server with the chunks: QuartPos cells). Null: no level or player, or the feet's chunk is not
     * loaded and none seen yet (rule 15). Loader notes: vanilla Level#getBiome, Holder#unwrapKey, Level#dimension.
     */
    private Map<String, net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> biomesHere() {
        Minecraft mc = Minecraft.getInstance();
        var lv = mc.level;
        if (lv == null || mc.player == null) return null;
        var seen = dimBiomes.computeIfAbsent(levelId(lv) + " " + lv.dimension().location(), k -> new java.util.TreeMap<>());     // freeze review 3 / price review 4: per level
        int[] at = Jobs.here(mc.player);
        // 0.39.z77 freeze (run BD 07:53:24: this column scan ran once per world fact asked, thousands of times a tick): the
        // feet column is read once while the bot stays in it (its chunk loaded)
        String column = levelId(lv) + " " + lv.dimension().location() + " " + at[0] + " " + at[2];     // freeze review 3: this level (a rejoin is another)
        if (column.equals(biomeColumn) && !seen.isEmpty()) return seen;
        if (lv.hasChunkAt(new net.minecraft.core.BlockPos(at[0], at[1], at[2]))) {
            biomeColumn = column;
            for (int y = lv.getMinBuildHeight(); y < lv.getMaxBuildHeight(); y += BIOME_CELL) {
                var h = lv.getBiome(new net.minecraft.core.BlockPos(at[0], y, at[2]));
                h.unwrapKey().ifPresent(k -> seen.putIfAbsent(k.location().toString(), h));
            }
        }
        return seen.isEmpty() ? null : seen;
    }

    /** 0.39.z77 freeze: the column the biomes were last read in ("dim x z"), null: none yet. */
    private String biomeColumn;

    /** 0.39.z69 fix 2: a biome entry of a biome modifier (an id or a #tag) names one of {@code hs} (the game's synced biome tags). */
    private static java.util.function.Predicate<String> namedBy(java.util.Collection<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> hs) {
        return spec -> {
            boolean tag = spec.startsWith("#");
            var rl = net.minecraft.resources.ResourceLocation.tryParse(tag ? spec.substring(1) : spec);
            if (rl == null) return false;
            for (var h : hs) if (tag ? h.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BIOME, rl)) : h.is(rl)) return true;
            return false;
        };
    }

    /** 0.39.z69 fix 2: block -> its height-placed features in the bot's dimension (the biomes seen there); null: not loaded. */
    private Map<String, List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature>> dimFeatures() {
        var ores = io.github.mojolowjo.entropybot.guard.WorldGenReader.ores();
        var seen = biomesHere();
        Minecraft mc = Minecraft.getInstance();
        if (ores == null || seen == null || mc.level == null) return null;
        String key = mc.level.dimension().location() + " " + seen.size() + " " + System.identityHashCode(ores);
        if (!key.equals(dimFeaturesKey) || dimFeaturesCache == null) {
            dimFeaturesCache = io.github.mojolowjo.entropybot.guard.WorldGenFiles.features(ores, seen.keySet(), namedBy(seen.values()),
                    mc.level.getMinBuildHeight(), mc.level.getMaxBuildHeight(), null);
            dimFeaturesKey = key;
        }
        return dimFeaturesCache;
    }

    /** The item's own block id (the block it places), null when it places none. */
    static String ownBlock(String item) {
        var it = net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(net.minecraft.resources.ResourceLocation.tryParse(item)).orElse(null);
        if (it == null) return null;
        var b = net.minecraft.world.level.block.Block.byItem(it);
        return b == net.minecraft.world.level.block.Blocks.AIR ? null : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).toString();
    }

    /**
     * live-facts: the nearest source of an item: the blocks the loot book says drop it plus its own block
     * (Nearby.sourceBlocks, the collect step's pairing), then the one Nearby fact (Baritone's scan; a log only as a tree, an ore
     * only under the fair-play rule, the policy allowing); the fallback is AA's sightings: the trees for a log, the ore index else.
     * Null: no block gives it, or none is known.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot nearestSource(String item) {
        return nearestSource(item, null);
    }

    /**
     * 0.39.z77 stone: {@link #nearestSource(String)} passing over the spots {@code skip} refuses (need word, spot as the chain
     * keys it: a tag need's spot with the member it gives), so a held spot leaves the next nearest, never none.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot nearestSource(String item, java.util.function.BiPredicate<String, io.github.mojolowjo.entropybot.aa.NeedChain.Spot> skip) {
        String word = io.github.mojolowjo.entropybot.aa.NeedChain.word(item);
        java.util.Set<String> blocks = sourceBlocksOf(word);
        if (blocks.isEmpty()) return null;
        boolean logs = false;
        for (String b : blocks)
            logs |= net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.ResourceLocation.tryParse(b))
                    .map(x -> x.defaultBlockState().is(net.minecraft.tags.BlockTags.LOGS)).orElse(false);
        final boolean tree = logs;
        java.util.function.Predicate<io.github.mojolowjo.entropybot.aa.NeedChain.Spot> pass = skip == null ? null : sp -> skip.test(word, givingOf(sp, word));
        // review of w058-2 (rule 23 (2): "kinds logs exclude" was the hand's fact only, so an excluded tree was planned and
        // priced and its cut refused): the scan passes over a log the cut leaves out (Nearby.Scan#cutLeftOut, CutFacts, said
        // in the source line and once in the log) and the sighted trees serve only the logs the cut keeps
        java.util.Set<String> cut = new java.util.LinkedHashSet<>();
        if (tree) for (String b : blocks) if (!CutFacts.isLog(b) || c.cutFacts.leftOut(b) == null) cut.add(b);
        // no block of the need left to cut: no sighted tree serves it (the explore leaf then refuses with the kind's reason)
        var s = c.nearby.nearest(blocks, () -> !tree ? indexedSighting(blocks) : cut.isEmpty() ? null : treeSighting(cut), pass);
        return s == null ? null : givingOf(s, word);
    }

    /** TAG_NEEDS: a tag need's spot says which member it gives (its loot drop in the tag, else its own item); a plain need's as it is. */
    private io.github.mojolowjo.entropybot.aa.NeedChain.Spot givingOf(io.github.mojolowjo.entropybot.aa.NeedChain.Spot s, String word) {
        if (s == null || io.github.mojolowjo.entropybot.aa.NeedChain.plain(word)) return s;
        String gives = io.github.mojolowjo.entropybot.aa.Nearby.gives(s.block(), word, currentLootBook(), AaRuntime::ownItem);
        return gives == null ? s : s.giving(gives);
    }

    /** TAG_NEEDS: the blocks that give any item of a need word (an item, a tag, several): the loot data, then the blocks whose own item it is. */
    java.util.Set<String> sourceBlocksOf(String word) {
        return io.github.mojolowjo.entropybot.aa.Nearby.sourceBlocksOf(word, currentLootBook(), AaRuntime::ownBlock, AaRuntime::tagBlocks);
    }

    /** TAG_NEEDS: the blocks whose own item is in the item tag (the game's tag index), for a tag need's source set. */
    private static java.util.Set<String> tagBlocks(String tag) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        for (var b : net.minecraft.core.registries.BuiltInRegistries.BLOCK) {
            var it = b.asItem();
            if (it == net.minecraft.world.item.Items.AIR) continue;
            if (io.github.mojolowjo.entropybot.aa.brain.ItemWorth.isIn(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it).toString(), tag))
                out.add(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).toString());
        }
        return out;
    }

    /** The item a block places back as (its own item), null: none. */
    private static String ownItem(String block) {
        var b = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.ResourceLocation.tryParse(block)).orElse(null);
        if (b == null || b.asItem() == net.minecraft.world.item.Items.AIR) return null;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(b.asItem()).toString();
    }

    /**
     * one-planner: a known source of an item for the chain's explore to end on: a block that gives it (nearestSource), else an
     * animal of a kind whose loot drops it (animalsKnown, the loot data's mob drops). TAG_NEEDS: a tag word's ("#logs") source is
     * any member's. Null: none known.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot knownSource(String item) {
        String id = io.github.mojolowjo.entropybot.aa.NeedChain.word(item);
        var s = nearestSource(id);
        if (s != null || id == null) return s;
        var book = currentLootBook();
        if (book == null) return null;
        var from = io.github.mojolowjo.entropybot.aa.NeedChain.plain(id) ? book.sources(id) : book.sourcesMatching(i -> io.github.mojolowjo.entropybot.aa.NeedChain.gives(id, i));
        for (var src : from) {
            if (src.kind() != io.github.mojolowjo.entropybot.aa.brain.LootBook.Kind.MOB) continue;
            var known = animalsKnown(src.from());
            if (!known.isEmpty()) {
                var a = known.get(0);
                return new io.github.mojolowjo.entropybot.aa.NeedChain.Spot(a.x(), a.y(), a.z(), a.dist(), src.from());
            }
        }
        return null;
    }

    /**
     * 0.39.z47: the reason an open order dropped this source (z33's Goal.sources, by the chain's source key), null when no
     * order dropped it. The chain's explore does not end on a dropped source (ExploreRules.untilFound).
     */
    /**
     * 0.39.z77 world 3 (review 1): a world fact's cause re-read (WorldFacts.FLUID_FACT) - is the cell {x, y, z} fluid (water,
     * lava; vanilla ClientLevel#getFluidState), null when it is not loaded (ClientLevel#isLoaded) or farther from the eyes
     * than seen.range (the fair-play sight distance, sense/Seen): no answer, the fact holds (rule 15). Client thread.
     */
    static Boolean fluidAt(int[] c) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || c == null || c.length < 3) return null;     // structural: x y z
        if (!io.github.mojolowjo.entropybot.sense.Seen.inRange(p.getX(), p.getEyeY(), p.getZ(), c[0], c[1], c[2])) return null;
        net.minecraft.core.BlockPos at = new net.minecraft.core.BlockPos(c[0], c[1], c[2]);
        if (!mc.level.isLoaded(at)) return null;
        return !mc.level.getFluidState(at).isEmpty();
    }

    String droppedByOrder(String part, io.github.mojolowjo.entropybot.aa.NeedChain.Spot sp) {
        if (bb == null || sp == null) return null;
        String key = io.github.mojolowjo.entropybot.aa.NeedChain.sourceKey(part, sp), spot = io.github.mojolowjo.entropybot.aa.NeedChain.spotKey(part, sp);
        for (var g : io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb)) {
            var dropped = io.github.mojolowjo.entropybot.aa.brain.Goals.droppedSources(g);
            String why = dropped.get(key);
            if (why == null) why = dropped.get(spot);           // 0.39.z69 fix 1: this one spot dropped
            if (why != null) return why;
        }
        // 0.39.z77 world: a source another order dropped here (a world fact) ends no explore either, its order met or not
        var world = io.github.mojolowjo.entropybot.aa.brain.WorldFacts.of(bb).heldAt(bb);
        String why = world.get(key);
        if (why == null) why = world.get(spot);
        if (why != null) return why;
        // 0.39.z78 J5: a held station (StationHolds, the one station store) ends no explore either
        return io.github.mojolowjo.entropybot.aa.brain.StationHolds.INSTANCE.held(sp.x(), sp.y(), sp.z(), feetNow(), Crafting::blockIdLoaded);
    }

    /**
     * 0.39.z77 cave (run BW 14:24:10): the confirmed cave the planner offers for an explore's until word (Goals.caveFor: the
     * planner's own cave test on the orders' worlds), null: none, dropped, or no world facts yet. The chain's explore ends on it.
     */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot knownCave(String part) {
        return bb == null ? null : io.github.mojolowjo.entropybot.aa.brain.Goals.caveFor(bb, part);
    }

    /** The nearest tree AA's sightings know that I may cut (the tree fact's fallback). */
    private io.github.mojolowjo.entropybot.aa.NeedChain.Spot treeSighting() { return treeSighting(null); }

    /**
     * 0.39.z77 planks (run DH 04:38:13: an acacia tree offered for dark_oak_planks): the nearest such tree that serves a need for
     * these log blocks ({@code blocks}; null: any log) - one whose lowest log, read where its chunk is loaded, is one of them
     * (Nearby.treeServes); the next tree when it is not. FV fix (runs FU 23:29:29 / FV 23:44:37: a tree whose chunk was away
     * served every kind, the planner named oak or birch planks, the cut gave acacia, the craft was refused twice, the order
     * parked): while the chunk is away the wood the tree was SEEN with (Sightings.treeWood) is read instead; a tree with no wood
     * read serves any kind as before (rule 15). The spot names its log block when it is known (the planner's yield and planks by it).
     */
    private io.github.mojolowjo.entropybot.aa.NeedChain.Spot treeSighting(java.util.Set<String> blocks) {
        var trees = woodFacts();
        if (trees == null) return null;
        var lv = Minecraft.getInstance().level;
        for (var t : trees.trees()) {
            if (t.deny() != null) continue;
            String base = t.log();                           // the wood seen with it (null: not read)
            net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(t.x(), t.y(), t.z());
            if (lv != null && lv.isLoaded(q)) base = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(q).getBlock()).toString();
            if (io.github.mojolowjo.entropybot.aa.Nearby.treeServes(blocks, base)) return new io.github.mojolowjo.entropybot.aa.NeedChain.Spot(t.x(), t.y(), t.z(), t.dist(), base);
        }
        return null;
    }

    /** The nearest cell of the blocks the ore index knows (the policy and aa fair allowing). */
    private io.github.mojolowjo.entropybot.aa.NeedChain.Spot indexedSighting(java.util.Set<String> blocks) {
        var h = Mining.get().nearestIndexed(Minecraft.getInstance().player, blocks);
        return h == null ? null : new io.github.mojolowjo.entropybot.aa.NeedChain.Spot(h.x(), h.y(), h.z(), Math.sqrt(h.d2()), h.id());
    }

    /** simple-tools: the one "tree nearby" fact: Baritone's scan first, AA's sightings (the policy allowing) as the fallback. */
    io.github.mojolowjo.entropybot.aa.NeedChain.Spot nearbyLog() {
        return c.nearby.log(this::treeSighting);
    }

    /** The nearest known iron positions the scorer weighs. */
    static int ironOres() { return Tuning.i("aaRuntime.ironOres"); }

    /** The IRON rung's options line ("aa why"), or null. */
    String ironOptions() {
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) if (r.kind == TaskKind.IRON) return r.options();
        return null;
    }

    // ---- S0: options lines, counters and the owner's manual driving (AaManual) ----

    /** One "options <rung>: <line>" per rung with a picker (aa why). */
    List<String> optionLines() {
        List<String> out = new ArrayList<>();
        if (tree.brain.planText() != null) out.add(tree.brain.planText());          // AA_ROUND3 2: the sequencer's plan
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) out.add(r.id.substring(6) + " options: " + r.options() + priced(r));      // round 4A N: every need as rows with prices
        out.addAll(io.github.mojolowjo.entropybot.aa.brain.Costs.lines(bb));      // aa-costs: the cost terms
        out.addAll(tree.brain.heldLines(bb.clock.now()));                          // AA_ROUND2 3: the failure holds
        // 0.39.z78 J5: the held stations, from the one station store, each with its order and reason (rule 7)
        out.addAll(io.github.mojolowjo.entropybot.aa.brain.StationHolds.INSTANCE.lines(feetNow(), Crafting::blockIdLoaded));
        return out;
    }

    /** Round 4A N: the need's live price for aa why (" = 42 s"), "" while unknown. */
    private String priced(io.github.mojolowjo.entropybot.aa.Need r) {
        double c = r.liveCostS(bb);
        return Double.isNaN(c) ? "" : " = " + Math.round(c) + " s" + (r.wantsSurface() && bb.in.underDepth >= io.github.mojolowjo.entropybot.aa.AaLadder.surfaceDepth() ? " (the climb priced in)" : "");
    }

    /** Per-rung picker counters and the manual state (aa status); "!!" first when a facts supplier failed in the last minute. */
    String optionStatus() {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        StringBuilder b = new StringBuilder();
        boolean red = false;
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) {
            if (r.picker() == null) continue;
            red |= r.picker().factsFailedSince(now - 60_000);  // structural: per minute window
            String k = r.picker().counters(now);
            if (k != null) b.append('\n').append(r.id.substring(6)).append(": ").append(k);
        }
        // 0.39.z70 (D2 3.1): per order, how often its plan switched and how much each switch changed
        if (bb.fact(io.github.mojolowjo.entropybot.aa.brain.Goals.FACT) instanceof List<?>)
            for (var g : io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb)) b.append('\n').append("order ").append(io.github.mojolowjo.entropybot.aa.brain.Goals.stabilityLine(g));
        return (red ? "!! a facts supplier failed in the last minute (see the log: aa: <RUNG> facts:)\n" : "") + io.github.mojolowjo.entropybot.aa.AaManual.of(bb).describe(now) + b
                + "\n" + replanLog.text(replanOn()) + (runningOpt == null ? "" : "; running " + runningOpt.id() + (runningOpt.ret().leg() == io.github.mojolowjo.entropybot.aa.Replan.Leg.NONE ? "" : ", " + runningOpt.ret().text()));
    }

    /** The rung AA works on now (the ladder's running rung), else the one that picked last; null none. */
    private String currentRung() {
        Node n = tree.slot.runningChild();
        if (n == tree.brain && tree.brain.runningChild() instanceof io.github.mojolowjo.entropybot.aa.Need rr) return rr.id;
        // review: the last picker only while it still runs (a stale one would preempt an unrelated task)
        Object o = bb.fact(io.github.mojolowjo.entropybot.aa.Need.CURRENT);
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) if (r.id.equals(o) && r.last() == Status.RUNNING) return r.id;
        return null;
    }

    /** AA's own needs/idle task running now (not the owner's, not the AI's), null: none (aa do/use stop it; aa debug says it). */
    private Node ownTask() {
        Node n = tree.slot.runningChild();
        return n == null || n.id.equals("owner") || n.id.equals("ai") ? null : n;
    }

    /** AA's own needs/idle task (not the owner's, not the AI's) is halted so the ladder chooses again now. */
    private boolean preemptOwnTask(String why) {
        if (ownTask() == null) return false;
        tree.slot.preempt(why);
        LOG.info("[entropybot] aa: {}", why);
        return true;
    }

    /** aa ask on|off | pick n | do need | skip need|none | use option. */
    String manual(String verb, String arg) {
        var man = io.github.mojolowjo.entropybot.aa.AaManual.of(bb);
        String a = arg == null ? "" : arg.trim();
        switch (verb) {
            case "ask" -> {
                if (!a.equals("on") && !a.equals("off")) return "usage: aa ask on|off (now " + (man.ask ? "on" : "off") + ")";
                man.ask = a.equals("on");
                if (!man.ask) man.pending = null;
                LOG.info("[entropybot] aa: ask {}", a);
                return "ok: aa ask " + a + (man.ask ? " - before each task I show my options and wait " + io.github.mojolowjo.entropybot.aa.AaManual.askMs() / 1000 + " s for aa pick <n>, then take my first" : "");  // structural: milliseconds per second
            }
            case "pick" -> {
                if (man.pending == null && wantAskOpen != null) {       // item-name matcher: an aa want asked which item
                    int k;
                    try { k = Integer.parseInt(a); } catch (NumberFormatException e) { k = -1; }
                    return pickWant(k);
                }
                if (man.pending == null && partsAsk != null) {          // brain plan 6 step 1: a parts order asked which way
                    int k;
                    try { k = Integer.parseInt(a); } catch (NumberFormatException e) { k = -1; }
                    if (k < 1) return "usage: aa pick <n> (the way the parts order listed)";
                    return pickParts(k);
                }
                if (man.pending == null) return "nothing to pick: no rung is asking now (aa ask on makes them ask)";
                int n;
                try { n = Integer.parseInt(a); } catch (NumberFormatException e) { n = -1; }
                if (n < 1 || n > man.pending.rows().size()) return "usage: aa pick 1.." + man.pending.rows().size() + " - " + io.github.mojolowjo.entropybot.aa.AaManual.rowsText(man.pending.rows());
                man.pick = n;
                return "ok: " + man.pending.rung() + " runs " + n + ") " + man.pending.rows().get(n - 1).label();
            }
            case "do" -> {
                if (a.equals("none")) { man.doRung = null; return "ok: aa do cleared"; }
                String id = io.github.mojolowjo.entropybot.aa.AaManual.rungId(a);
                if (id == null) return doUsage();
                man.doRung = id;
                man.doSince = bb.clock.now();
                man.skipped.remove(id);
                boolean pre = preemptOwnTask("aa do " + a + ": my task stops, " + id + " runs now");
                return "ok: " + id + " runs now" + (pre ? " (my task stopped)" : "") + "; the other rungs wait until it ends";
            }
            case "skip" -> {
                if (a.equals("none") || a.isEmpty()) {
                    String was = String.join(", ", man.skipped);
                    man.skipped.clear();
                    return a.isEmpty() && !was.isEmpty() ? "skipped this run: " + was + " (aa skip none clears)" : "ok: nothing skipped" + (was.isEmpty() ? "" : " (was: " + was + ")");
                }
                String id = io.github.mojolowjo.entropybot.aa.AaManual.rungId(a);
                if (id == null) return "usage: aa skip <need>|none - needs: " + String.join(", ", io.github.mojolowjo.entropybot.aa.AaManual.NEEDS);
                man.skipped.add(id);
                if (id.equals(man.doRung)) man.doRung = null;
                boolean pre = id.equals(currentRung()) && preemptOwnTask("aa skip " + a + ": its task stops");
                return "ok: " + id + " left out this run" + (pre ? " (its task stopped)" : "") + "; aa skip none brings it back";
            }
            case "use" -> {
                if (a.isEmpty()) return useUsage();
                String rung = currentRung();
                man.use = a.toLowerCase(java.util.Locale.ROOT);
                man.useRung = rung;
                io.github.mojolowjo.entropybot.aa.Need r = null;
                for (var x : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) if (x.id.equals(rung)) r = x;
                if (r != null && r.picker() == null) {
                    man.use = null;
                    man.useRung = null;
                    return oneOption(rung);
                }
                boolean pre = rung != null && preemptOwnTask("aa use " + a + ": " + rung + " picks again");
                return "ok: " + (rung == null ? "the next rung that picks" : rung) + " runs \"" + a + "\" if it is a ranked option" + (pre ? " (its task stopped, picking again)" : "")
                        + (r != null ? "; options now: " + r.options() : "");
            }
            default -> { return AaCommands.help(); }
        }
    }

    // ---- the switch: the world's (AaSwitch: on, since, heldUntil, shelterBuilt, only); brainData "aa": the bot-wide settings ----

    JsonObject data() {
        JsonObject root = c.brainData();
        if (!root.has("aa") || !root.get("aa").isJsonObject()) root.add("aa", new JsonObject());
        return root.getAsJsonObject("aa");
    }

    /** live-facts: this world's switch (commands.json's world part). */
    private JsonObject sw() { return io.github.mojolowjo.entropybot.aa.AaSwitch.of(c.brainData()); }

    public boolean on() { return io.github.mojolowjo.entropybot.aa.AaSwitch.on(sw()); }

    /**
     * live-facts: the world's part was (re)loaded: the hold, the shelter latch and {@code aa only} come from this world's switch;
     * AA off here gives Baritone's look settings back. A line for the world log.
     */
    String worldLoaded() {
        JsonObject s = sw();
        heldUntil = io.github.mojolowjo.entropybot.aa.AaSwitch.heldUntil(s);
        bb.fact(AaLadder.SHELTER_FACT, io.github.mojolowjo.entropybot.aa.AaSwitch.shelterBuilt(s) ? Boolean.TRUE : null);
        io.github.mojolowjo.entropybot.aa.brain.Only.set(io.github.mojolowjo.entropybot.aa.AaSwitch.mode(s));     // orders-tier: no saved choice = orders only
        offReason = null;
        if (!on()) lookRestore();
        // 0.39.z78 strip-off (owner 2026-10-27): this world's strip way switch, no saved answer = off
        io.github.mojolowjo.entropybot.aa.brain.StripWays.set(s.has(WAYS_STRIP) && s.get(WAYS_STRIP).getAsBoolean());
        return "aa " + (on() ? "on" : "off") + " in this world, " + io.github.mojolowjo.entropybot.aa.brain.Only.modeText()
                + ", strip way " + (io.github.mojolowjo.entropybot.aa.brain.StripWays.on() ? "on" : "off");
    }

    /** 0.39.z78 strip-off: the world switch's key of the strip way (aa ways strip on|off). */
    private static final String WAYS_STRIP = "waysStrip";

    /**
     * 0.39.z78 strip-off (owner 2026-10-27): aa ways strip on|off - whether the planner may offer a strip way (saved in this
     * world's switch, as aa only; no saved answer: off). Off: no strip way, the batch derives without the strip leg, said once
     * per order. The owner's own strip order (aa want strip ...) is not gated.
     */
    String ways(String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
        String state = "strip way " + (io.github.mojolowjo.entropybot.aa.brain.StripWays.on() ? "on" : "off");
        if (a.isEmpty() || a.equals("strip")) return state;
        if (!a.equals("strip on") && !a.equals("strip off")) return "usage: aa ways strip on|off (" + state + ")";
        boolean v = a.endsWith("on");
        io.github.mojolowjo.entropybot.aa.brain.StripWays.set(v);
        sw().addProperty(WAYS_STRIP, v);
        c.saved();
        knownDue = true;                  // the orders are priced again with the switch
        LOG.info("[entropybot] aa: ways strip {}", v ? "on" : "off");
        return "ok: aa ways strip " + (v ? "on - the planner may strip mine again" : "off - " + io.github.mojolowjo.entropybot.aa.brain.StripWays.OFF);
    }

    /** aa only <need>|off: the watched need, saved in this world's switch (off: the full set of needs). */
    String only(String arg) {
        if (arg == null || arg.isEmpty()) return io.github.mojolowjo.entropybot.aa.brain.Only.statusText() == null ? null : io.github.mojolowjo.entropybot.aa.brain.Only.need();
        String set = io.github.mojolowjo.entropybot.aa.brain.Only.set(arg);
        io.github.mojolowjo.entropybot.aa.AaSwitch.only(sw(), set == null ? io.github.mojolowjo.entropybot.aa.brain.Only.NEEDS : set);
        c.saved();
        return set;
    }

    /** orders-tier (0.39.z9): aa needs on|off: the full set of needs, wants and night desires, or orders only; saved per world. */
    String needs(String arg) {
        String a = arg == null ? "" : arg.trim().toLowerCase(java.util.Locale.ROOT);
        String v = switch (a) {
            case "on" -> io.github.mojolowjo.entropybot.aa.brain.Only.NEEDS;
            case "off" -> io.github.mojolowjo.entropybot.aa.brain.Only.ORDERS;
            default -> null;
        };
        if (v == null) return "aa needs: " + io.github.mojolowjo.entropybot.aa.brain.Only.modeText() + " (usage: aa needs on|off)";
        io.github.mojolowjo.entropybot.aa.brain.Only.set(v);
        io.github.mojolowjo.entropybot.aa.AaSwitch.only(sw(), v);
        c.saved();
        LOG.info("[entropybot] aa: needs {} ({})", a, io.github.mojolowjo.entropybot.aa.brain.Only.modeText());
        return a.equals("on") ? "ok: needs on - food, torches, tools, bed, base, stock-ups, wants and the night run again (saved for this world; aa needs off for orders only)"
                : "ok: orders only - every need, want and night desire is silent; danger, reflexes and your orders stay (saved for this world)";
    }

    String turnOn() {
        String driving = io.github.mojolowjo.entropybot.screen.DriveRuntime.INSTANCE.aaOnRefusal();     // 0.39.z24 I drive
        if (driving != null) return driving;
        JsonObject s0 = sw();
        if (!io.github.mojolowjo.entropybot.aa.AaSwitch.hasMode(s0)) io.github.mojolowjo.entropybot.aa.AaSwitch.only(s0, io.github.mojolowjo.entropybot.aa.brain.Only.ORDERS);     // orders-tier: the default
        io.github.mojolowjo.entropybot.aa.brain.Only.set(io.github.mojolowjo.entropybot.aa.AaSwitch.mode(s0));
        io.github.mojolowjo.entropybot.aa.AaSwitch.turnOn(s0, System.currentTimeMillis());
        offReason = null;
        heldUntil = 0;
        c.saved();
        String ended = "";
        int queued = c.vocab.queued.size();
        if (queued > 0) ended += "; " + queued + " queued task(s) run as your orders when my slot is free";
        ended += "; rules and routines are suspended while aa runs (only aa, your orders and true reflexes start jobs)";     // AA_CLEANUP 2
        runStartMs = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        runPicks = runStuckHalts = runDeaths = 0;
        runDead = false;
        runMarks = new io.github.mojolowjo.entropybot.aa.brain.RunLedger.Marks();
        runSwitches0 = tracer.counts.switches;
        runPointless0 = tracer.counts.pointless;
        runPreempts0 = tracer.counts.preempts;
        io.github.mojolowjo.entropybot.clear.OreDetour.valuer = this::oreBlockValue;     // small-3: the ore detour is valued while AA runs
        LOG.info("[entropybot] aa: on{}", ended);
        LOG.info("[entropybot] aa: ready ({} desires)", tree.brain.lastScored().size());
        String mode = io.github.mojolowjo.entropybot.aa.brain.Only.modeText();
        return "ok: aa on, " + mode + (io.github.mojolowjo.entropybot.aa.brain.Only.orders()
                ? " - danger > your orders (aa want, aa go, aa do); with no order I stand still; aa needs on for the needs" + ended
                : " - danger > your orders > basic needs > idle; one task at a time; aa status says who drives" + ended);
    }

    /** small-3: seconds of value in one mined block of this ore (OreValue), from the tech tree and the open goals. */
    private double oreBlockValue(String oreId) {
        java.util.Map<String, Integer> goals = new java.util.HashMap<>();
        for (var g : io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb)) for (String k : g.r.counts()) goals.merge(k, g.n, Math::max);
        var tree = bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.TECH_FACT) instanceof io.github.mojolowjo.entropybot.aa.brain.TechTree tt ? tt : null;
        var have = bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.HAVE_FACT) instanceof java.util.Set<?> s ? (java.util.Set<String>) s : java.util.Set.<String>of();
        return io.github.mojolowjo.entropybot.aa.brain.OreValue.perBlock(oreId, tree, have, goals, bb.in.bag == null ? java.util.Map.of() : bb.in.bag);
    }

    // aa-look: Baritone's freeLook (default true) turns the head server-side only, so the camera looked away from the walk
    private Boolean savedFreeLook;
    private Double savedRandomLooking, savedRandomLooking113;
    private Boolean savedSmoothLook;
    private Integer savedSmoothTicks;

    /** While AA drives the camera faces where the bot walks and mines (freeLook false); the old value is kept for lookRestore. */
    void lookApply() {
        try {
            var fl = baritone.api.BaritoneAPI.getSettings().freeLook;
            if (savedFreeLook == null) {
                savedFreeLook = fl.value;
                LOG.info("[entropybot] aa: camera follows the walk (freeLook {} -> false)", savedFreeLook);
            }
            if (fl.value) fl.value = false;
            // smooth: no per-tick aim jitter, head eases toward the target instead of snapping (smoothLookTicks stays default)
            var st = baritone.api.BaritoneAPI.getSettings();
            if (savedRandomLooking == null) {
                savedRandomLooking = st.randomLooking.value;
                savedRandomLooking113 = st.randomLooking113.value;
                savedSmoothLook = st.smoothLook.value;
                LOG.info("[entropybot] aa: smooth camera (randomLooking {} -> 0, randomLooking113 {} -> 0, smoothLook {} -> true)",
                        savedRandomLooking, savedRandomLooking113, savedSmoothLook);
            }
            if (st.randomLooking.value != 0d) st.randomLooking.value = 0d;
            if (st.randomLooking113.value != 0d) st.randomLooking113.value = 0d;
            if (!st.smoothLook.value) st.smoothLook.value = true;
            if (savedSmoothTicks == null) savedSmoothTicks = st.smoothLookTicks.value;
            int lt = data().has("lookTicks") ? data().get("lookTicks").getAsInt() : lookTicksDefault();
            if (st.smoothLookTicks.value != lt) st.smoothLookTicks.value = lt;
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("[entropybot] aa: freeLook not set: {}", e.toString());
        }
    }

    /** Puts freeLook back to the value from before AA (aa off, world left). */
    String lookRestore() {
        if (savedFreeLook == null) return null;
        String problem = null;
        try {
            var st = baritone.api.BaritoneAPI.getSettings();
            st.freeLook.value = savedFreeLook;
            if (savedRandomLooking != null) {
                st.randomLooking.value = savedRandomLooking;
                st.randomLooking113.value = savedRandomLooking113;
                st.smoothLook.value = savedSmoothLook;
                if (savedSmoothTicks != null) st.smoothLookTicks.value = savedSmoothTicks;
            }
            LOG.info("[entropybot] aa: freeLook restored to {}, randomLooking {}/{} smoothLook {}", savedFreeLook, savedRandomLooking, savedRandomLooking113, savedSmoothLook);
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("[entropybot] aa: freeLook not restored: {}", e.toString());
            problem = "Baritone's look settings (freeLook, smoothLook, randomLooking) not restored: " + e;
        }
        savedFreeLook = null;
        savedRandomLooking = null;
        savedRandomLooking113 = null;
        savedSmoothLook = null;
        savedSmoothTicks = null;
        return problem;
    }

    String turnOff(String why) {
        lookRestore();
        slow.reset();                        // AA_STEP3 B
        io.github.mojolowjo.entropybot.clear.OreDetour.valuer = null;
        appendRun();
        io.github.mojolowjo.entropybot.aa.AaSwitch.turnOff(sw());
        c.saved();
        String stopped = null;
        if (bb.task() != null) {
            stopped = bb.task().spec().chain();
        }
        tree.root.halt("aa off: " + why);
        if (chainRunning()) c.chains.clear();
        // runner ownership: aa off stops AA's own run; another's run in the runner (an owner order, the line's deposit) runs on
        if (typedRun && c.stepRun.running() && !runner.taskHolds()) {
            String line = runner.cancelLeft("aa off");
            if (line != null) LOG.info("[entropybot] aa: {}", line);
        } else if (typedRun) c.stepRun.stop("aa off");
        runner.taskOver();
        typedRun = false;
        // 0.36.5 (review 6): nothing of this run carries into the next aa on (the last task's state)
        bb.fact(io.github.mojolowjo.entropybot.aa.AaManual.FACT, null);     // S0: ask/do/skip/use are per run
        clearEscape();
        current = -1;
        lastEnd = null;
        progress = 0;
        lastBag = -1;
        LOG.info("[entropybot] aa: off ({})", why);
        return "ok: aa off" + (stopped != null ? " - stopped my task " + stopped : "") + "; your jobs run on";
    }



    /** AA's chain runs (the climb's own chain). */
    boolean chainRunning() { return c.chains.running() && CHAIN.equals(c.chains.name()); }
    /** The owner's order while AA's needs/idle task runs: the task is preempted (logged), the order runs (AA_PLAN 4). */
    void yieldToOwner(String verb) {
        if (!on() || !(chainRunning() || ownRunning())) return;       // review 2: the one answer (a deposit in the runner is not AA's task)
        if (tree.preemptForOwner(bb, verb)) {
            heldUntil = 0;
            LOG.info("[entropybot] aa: steps aside for the owner's {}", verb);
        }
    }



    // ---- the tick ----

    /** run HV: the bag lease's own tick count (the client tick here is 2 mod 5). */
    private int bagTicks;

    /** Every 5 client ticks from Commands.tick, in a world. Never throws. */
    void tick(long tick) {
        if (!on()) return;
        aaTick = tick;
        lookApply();
        long t0 = System.nanoTime();
        // 0.39.z62 item 4 (run S 04:57:07-12, D3a 3.1): the AA tick's sections while debug.loadProbe is on (one field read off)
        var laps = io.github.mojolowjo.entropybot.aa.core.TickLaps.AA;
        laps.begin(LoadProbe.active);
        try {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            if (p == null || mc.level == null) {
                planner.forget();           // 0.39.z78 D6: the trips' requests belong to that world
                io.github.mojolowjo.entropybot.aa.brain.StationHolds.INSTANCE.reset();   // 0.39.z78 J5: the held stations belong to that world
                roomCells.clear();          // 0.39.z67 item 1: the cells with room belong to that world
                roomDim = null;
                appendRun();                // the world unloaded: the run ends here
                slow.reset();               // AA_STEP3 B: slow mode, the drawn route and Baritone's render settings do not outlive the world
                return;
            }
            long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
            if (p.isDeadOrDying()) {
                if (!runDead) {
                    runDead = true;
                    runDeaths++;
                    io.github.mojolowjo.entropybot.aa.brain.Kit.died(bb, bb.clock.now());     // aa-kit: bb.in still holds the last live pos and bag
                }
                if (bb.task() != null) {
                    tree.root.halt("died");
                    c.chains.clear();
                    c.stepRun.stop("died");
                }
                return;
            }
            worldFacts(mc);                 // live-facts: the loot book is read once per world when AA starts ticking in it
            laps.lap("worldFacts");
            if (sensedTick < 0 || tick - sensedTick >= 10) {  // structural: periodic cadence in ticks (20 ticks = 1 s)
                sensed = c.senses.sense();      // AA_CLEANUP 3: was BrainRuntime.sense()
                sensedTick = tick;
            }
            laps.lap("senses");
            escapeTick(p, mc);
            // run HV: the bag's junk blocks are throwaway for every walk; its own count (structural cadence: every 4th AA tick, once a
            // second) - this tick runs on client ticks 2 mod 5 (Commands.tick), so runs HW / HX: "tick % 20 == 3 / == 0" never fired
            if (bagTicks++ % 4 == 0) io.github.mojolowjo.entropybot.engine.RunThrowaway.holdBag(p);    // structural: every 4th AA tick (4 Hz) = once a second
            laps.lap("escape");
            fill(bb.in, sensed, p, mc);
            stoodTick(p, mc);
            laps.lap("fill");
            runDead = false;
            if (runStartMs >= 0) runMarks.tick(now - runStartMs, bb.in.pickTier, bb.in.tableKnown || bb.in.tableInBag, bb.in.furnaceKnown || bb.in.furnaceInBag, bb.in.food);
            drainTick(now);
            conserveTick(now);
            laps.lap("drain+conserve");
            progressTick(p);
            laps.lap("progress");
            brainFacts(mc, now);
            laps.lap("brainFacts");
            if (itemDataPending(now)) {     // job-tick2 (rule 22): no tech tree yet, built off the tick: stand, said once
                tracer.beginTick();
                snapshot(now, "item data");
                return;
            }
            goalsTick(p, tick);
            laps.lap("goals");
            caveTick(now);
            laps.lap("cave");
            if (now < heldUntil) {
                if (bb.in.otherJob == null) {
                    tracer.beginTick();
                    snapshot(now, "held");
                    return;
                }
                heldUntil = 0;        // the owner's order lifts the hold
            }
            // 0.36.1 (review 1): the owner's queue ("queue <task>") is an owner order: the next queued line starts
            // when the slot is free and is adopted as the owner's job on the next tick
            if (bb.in.otherJob == null && bb.task() == null && !c.vocab.queued.isEmpty() && (tick % 20) == 2) {  // structural: periodic cadence in ticks (20 ticks = 1 s)
                c.vocab.tick();
                return;
            }
            bb.fact(io.github.mojolowjo.entropybot.aa.brain.BatchWay.RUN_FACT, tripRun());     // 0.39.z77 trip: the running step, for the trip's hold
            Status s = tree.tick(bb);
            laps.lap("tree");
            swimTick(p, now);
            laps.lap("swim");
            replanTick(p, now);
            laps.lap("replan");
            pathLandedTick();
            seenTick(p);
            runningWalkTick();
            laps.lap("pathLanded+runningWalk");
            slow.tick(p, now);               // AA_STEP3 B: the ledger rows and the slow-mode hold
            laps.lap("slow");
            if (tree.ladder.last() == Status.SUCCESS && !io.github.mojolowjo.entropybot.aa.AaSwitch.shelterBuilt(sw()) && bb.flag(AaLadder.SHELTER_FACT)) {
                io.github.mojolowjo.entropybot.aa.AaSwitch.shelterBuilt(sw(), true);
                c.saved();
            }
            if (s == Status.FAILURE && tracer.counts.ticks % 240 == 1) LOG.info("[entropybot] aa: nothing to do: {}", tree.root.reason());  // structural: periodic cadence in ticks (20 ticks = 1 s)
            snapshot(now, tree.driver());
            laps.lap("snapshot");
        } catch (Throwable e) {
            tickFailed(e);
        } finally {
            tracer.counts.tickUs = (System.nanoTime() - t0) / 1000;  // structural: milliseconds per second
            aaTickLine(tick);
        }
    }

    /**
     * 0.39.z62 item 4: the "probe aatick:" line for an AA tick over debug.aaTickMs while the load probe is on (TickLaps; an
     * early return names only the sections it reached). Never throws into the tick.
     */
    private void aaTickLine(long tick) {
        var laps = io.github.mojolowjo.entropybot.aa.core.TickLaps.AA;
        if (!laps.on()) return;
        try {
            String l = laps.line(tick, Tuning.get("debug.aaTickMs"));
            if (l != null && laps.planned()) l += " | " + planner.probe();      // 0.39.z78 D6: the planner's numbers when a trip was asked
            if (l != null) LOG.info("[entropybot] probe aatick: {}", l);
        } catch (RuntimeException e) {
            io.github.mojolowjo.entropybot.Quiet.warn("AaRuntime.aaTickLine: the aatick line could not be written", e);
        }
    }

    private void tickFailed(Throwable e) {
        long now = System.currentTimeMillis();
        errors++;
        lastError = e.toString();
        if (now - minuteStart > 60_000) {  // structural: per minute window
            minuteStart = now;
            errorsThisMinute = 0;
        }
        errorsThisMinute++;
        if (errors <= Tuning.i("aaRuntime.errorsLogged") || now - lastErrorAt > Tuning.i("aaRuntime.errorWindowMs")) {
            lastErrorAt = now;
            LOG.warn("[entropybot] aa: tick failed: {}", errors <= Tuning.i("aaRuntime.errorsLogged") ? stack(e) : e.toString());
        }
        if (errorsThisMinute >= errorsPerMinuteOff()) {
            offReason = "turned itself off after " + errorsThisMinute + " tick errors in a minute: " + e;
            turnOff(offReason);
            c.whisper(c.owner(), "aa: " + offReason);
        }
    }

    private static String stack(Throwable e) {
        StringBuilder b = new StringBuilder(e.toString());
        int n = 0;
        for (StackTraceElement s : e.getStackTrace()) {
            if (n++ >= 6) break;  // structural: display: how many items a text lists
            b.append("\n    at ").append(s);
        }
        return b.toString();
    }

    /** The fixed inputs (AA_PLAN 7) from the sense snapshot plus a few direct reads. */
    private boolean sheepLatch;
    private final io.github.mojolowjo.entropybot.aa.brain.Costs.ToolSmoother toolSmoother = new io.github.mojolowjo.entropybot.aa.brain.Costs.ToolSmoother();

    private void fill(Inputs in, BrainState s, LocalPlayer p, Minecraft mc) {
        in.inWorld = s.inWorld;
        in.health = p.getHealth();
        in.maxHealth = p.getMaxHealth();
        in.food = p.getFoodData().getFoodLevel();
        in.saturation = p.getFoodData().getSaturationLevel();
        in.hurtRecently = p.hurtTime > 0;
        Reflexes.Reflex r = Core.INSTANCE.reflexes.reflex();
        // AA_CLEANUP 4: AA's own danger moves (RETREATING) and its own attack (a forced fight) are not a danger pause;
        // an asked-for meal is (m0j 2026-11-28: the reflexes are gone, nothing else starts on its own)
        boolean dangerJob = tree.brain.runningDesire() != null && io.github.mojolowjo.entropybot.aa.AaDesires.DANGER_ID.equals(tree.brain.runningDesire().id);
        // 0.38.b9: a hit response while AA's own danger job runs is part of that job (no pause of the danger chain)
        boolean aaOwn = r == Reflexes.Reflex.RETREATING || (r == Reflexes.Reflex.FIGHTING && (Core.INSTANCE.reflexes.forcing() || dangerJob));
        bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.MOVE_FACT, Core.INSTANCE.reflexes.moves.active());
        // backbone step 2: a failed danger move fails the danger job's chain (taken once; dropped when no danger job runs)
        String moveFailed = Core.INSTANCE.reflexes.moves.takeFailure();
        if (moveFailed != null && dangerJob) bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.MOVE_FAILED_FACT, moveFailed);
        in.danger = !aaOwn && (r == Reflexes.Reflex.FIGHTING || r == Reflexes.Reflex.FLEEING) ? 2 : !aaOwn && Core.INSTANCE.reflexes.hold() ? 1 : 0;
        in.dangerWhy = in.danger > 0 ? r.name().toLowerCase() : "";
        in.air = p.getAirSupply();
        in.inLavaOrFire = p.isInLava() || p.isOnFire();
        if (io.github.mojolowjo.entropybot.aa.brain.Brain.stackOn()) {      // judgment step 4: the death line's facts and, when it fires, the way out
            var body = DeathLineLive.body(p);
            bb.fact(io.github.mojolowjo.entropybot.aa.brain.Brain.BODY_FACT, body);
            var v = io.github.mojolowjo.entropybot.aa.judge.DeathLine.at(body);
            bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.SAFE_WAY_FACT, v.fires() ? DeathLineLive.way(p, v) : null);
        }
        in.freeSlots = s.freeSlots;
        in.foodItems = s.foodItems;
        in.torches = s.torches;
        in.wood = s.woodItems;
        in.coal = s.coal;
        Map<String, Integer> bag = s.feas.bag;
        // one-planner: the counters are bag lookups by the game's tags, never names
        in.cobble = io.github.mojolowjo.entropybot.aa.core.Inputs.tagged(bag, "minecraft:stone_tool_materials");
        in.ironIngots = io.github.mojolowjo.entropybot.aa.core.Inputs.tagged(bag, "c:ingots/iron");
        in.wool = io.github.mojolowjo.entropybot.aa.core.Inputs.tagged(bag, "minecraft:wool");
        in.string = io.github.mojolowjo.entropybot.aa.core.Inputs.tagged(bag, "c:strings");
        in.bag = bag;
        if (mc.level != null) in.dimension = mc.level.dimension().location().toString();
        if (!sheepLatch && mc.level != null && !mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.Sheep.class, p.getBoundingBox().inflate(48)).isEmpty()) sheepLatch = true;
        if (!sheepLatch && mc.level != null) {           // AA_ROUND3 5: a sheep herd remembered (Sightings) is a wool source too
            var sg = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.sightings();
            String sd = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.dim();
            if (sg != null && sd != null && !sg.animals(sd, "minecraft:sheep").isEmpty()) sheepLatch = true;
        }
        in.sheepSeen = sheepLatch;
        // aa-costs: the tier smoothed (a drop counts after 4 s held) in place of the tools score's old cap at 74
        in.pickTier = toolSmoother.update(s.feas.known ? s.feas.pickTier : (s.pickaxes > 0 ? 1 : 0), io.github.mojolowjo.entropybot.aa.brain.GameClock.ms());
        in.pickPct = s.pickaxes == 0 ? 0 : s.pickPct;
        in.pickaxes = s.pickaxes;
        in.pickSpeed = s.pickSpeed;
        in.pickLeft = s.pickDurability;
        in.digStoneS = s.digStoneS;          // aa-times: the game's seconds per stone block (ToolWear's kit)
        in.handStoneS = s.handStoneS;
        in.bedKnown = s.bedNear;
        in.bedInBag = s.bedInBag;
        // 0.39.z78 J5 slice 1 (rule 23; audit D6, B3): the camp latch (a table / furnace seen at the camp counted wherever the
        // bot was) is deleted - "a table near" is the one station fact: the lookup less the held ones (stationFactsNow)
        stationFactsNow(in);
        in.tableInBag = io.github.mojolowjo.entropybot.aa.core.Inputs.has(bag, io.github.mojolowjo.entropybot.aa.brain.ItemWorth.stationOf(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.CRAFT));
        in.planks = io.github.mojolowjo.entropybot.aa.core.Inputs.tagged(bag, "minecraft:planks");
        in.furnaceInBag = io.github.mojolowjo.entropybot.aa.core.Inputs.has(bag, io.github.mojolowjo.entropybot.aa.brain.ItemWorth.stationOf(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.SMELT));
        in.baseChests = s.feas.baseChests;
        in.baseKnown = s.basePos != null;
        in.basePos = s.basePos;
        io.github.mojolowjo.entropybot.aa.moves.StationPlace.base = s.basePos;     // D14: the place step's centre reads the same base spot
        in.campPos = s.campPos;
        in.shelterBuilt = bb.flag(AaLadder.SHELTER_FACT);
        in.basePlace = null;
        for (String n : c.areaNames()) {
            JsonObject a = c.policyArea(n);
            if (a == null) continue;
            var t = PolicyCommands.typeOf(a);
            if (t != io.github.mojolowjo.entropybot.guard.AreaType.BASE && t != io.github.mojolowjo.entropybot.guard.AreaType.WORK) continue;
            if (houseFits(a) && (in.basePlace == null || t == io.github.mojolowjo.entropybot.guard.AreaType.BASE)) in.basePlace = n;    // the base place first
        }
        in.dayTime = s.dayTime;
        in.night = s.night;
        in.thunder = s.thundering;
        in.underGround = !s.skyAbove;
        double[] cg = io.github.mojolowjo.entropybot.aa.brain.Goals.coalGoal(bb);
        in.coalGoalScore = cg[0];
        in.coalGoalN = (int) cg[1];
        if (in.coalGoalN > 0) io.github.mojolowjo.entropybot.aa.brain.Costs.note(bb, "coal", in.torchCoalTerms());
        in.difficulty = mc.level.getDifficulty().getId();
        in.light = mc.level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, p.blockPosition());
        in.lit = litShare(mc.level, p.blockPosition());
        in.torchesNear = torchesNear(mc.level, p.blockPosition());      // AA_ROUND4 B2
        // aa-night3 (normal2: 4 of 7 deaths shot by skeletons): a ranged mob hits from range, so it counts twice in the danger
        in.hostilesNear = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class, p.getBoundingBox().inflate(24)).size()
                + mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.AbstractSkeleton.class, p.getBoundingBox().inflate(24)).size();
        in.sheltered = ShelterJob.waitingAt(mc.player == null ? null : Jobs.here(mc.player));
        in.armed = io.github.mojolowjo.entropybot.engine.Hostility.weaponHit(p) >= io.github.mojolowjo.entropybot.threat.ThreatFacts.armed();
        // aa-night2 P0 2: a zombie seen once stays seen (sticky while the game runs)
        if (!in.zombieSeen) in.zombieSeen = !mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Zombie.class, p.getBoundingBox().inflate(24)).isEmpty();
        in.armorPoints = mc.player == null ? 0 : mc.player.getArmorValue();
        int[] me = Jobs.here(p);
        in.underDepth = Jobs.belowSurface(mc.level, me[0], me[1], me[2]);   // 0.39.z78 J6b EH review (rule 23): the one "below the surface" reader
        in.pos = me;
        // job-hold-sight (worlds run 4 w044): when the known sources were read over what is loaded - the nearby scan's oldest
        // answer in use and the chunk pass's last moment with no arrived chunk unread (Goals.stillChanges reads it)
        long nowMs = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        in.sightAtMs = io.github.mojolowjo.entropybot.aa.core.Inputs.sightAt(c.nearby.readSince(nowMs), io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.arrivalsReadAt());
        // AA_STEP3 A1: the world spawn for the death cost's walk back (client Level.getSharedSpawnPos, the level data)
        var sp = mc.level.getSharedSpawnPos();
        in.spawnPos = sp == null ? null : new int[]{sp.getX(), sp.getY(), sp.getZ()};
        areaFacts(in, me);                                      // AREAS: the labelled places as facts (the same tick as in.pos)
        in.ownerOnline = s.ownerOnline;
        in.hungerDrains = mc.level.getDifficulty() != net.minecraft.world.Difficulty.PEACEFUL;
        in.menuOpen = mc.screen != null && !chainRunning() && !c.stepRun.running() && !c.jobs.running();
        in.parked = s.parked;
        in.otherJob = otherJob();
        in.ownerOrderPending = in.otherJob != null;
        fillOwner(in, s, p, mc);
    }

    /**
     * B6 (2.11): the owner as the help desire sees them. Position: their player entity when loaded (same dimension), else
     * the companion's position; activity and last placed block from the companion report (fresh, same name and dimension).
     * Loader notes: vanilla client classes only (level players/entities, raw brightness).
     */
    private void fillOwner(Inputs in, BrainState s, LocalPlayer p, Minecraft mc) {
        in.ownerDist = -1;
        in.ownerHostiles = 0;
        in.ownerAct = null;
        in.ownerPlaced = null;
        in.ownerDark = false;
        if (mc.level == null) return;
        try {
            String owner = c.owner();
            net.minecraft.world.phys.Vec3 at = null;
            for (net.minecraft.world.entity.player.Player pl : mc.level.players())
                if (pl != p && owner != null && pl.getGameProfile().getName().equalsIgnoreCase(owner)) at = pl.position();
            if (at == null && s.ownerKnown()) at = new net.minecraft.world.phys.Vec3(s.ownerPos[0] + 0.5, s.ownerPos[1], s.ownerPos[2] + 0.5);
            if (at == null) return;
            in.ownerDist = (int) Math.round(Math.hypot(at.x - p.getX(), at.z - p.getZ()));
            net.minecraft.core.BlockPos bp = net.minecraft.core.BlockPos.containing(at);
            if (mc.level.isLoaded(bp)) {
                in.ownerDark = mc.level.getMaxLocalRawBrightness(bp) < 8;  // game fact: hostile mobs spawn in light level 7 or less; the dark check is under 8
                in.ownerHostiles = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Monster.class,
                        new net.minecraft.world.phys.AABB(bp).inflate(12), net.minecraft.world.entity.LivingEntity::isAlive).size();
            }
            io.github.mojolowjo.entropybot.assist.AssistRules.Report r = c.ownerReport.report();
            long now = System.currentTimeMillis();
            if (r != null && owner != null && r.name().equalsIgnoreCase(owner) && now - r.received() <= io.github.mojolowjo.entropybot.assist.AssistRules.freshMs()
                    && r.dim().equals(mc.level.dimension().location().toString())) {
                in.ownerAct = io.github.mojolowjo.entropybot.assist.AssistRules.guess(r, now).word();
                in.ownerPlaced = r.placed() == null || now - r.placed().at() > io.github.mojolowjo.entropybot.assist.AssistRules.recentMs() ? null : r.placed().id();
            }
        } catch (RuntimeException e) {
            if (!ownerReadWarned) LOG.warn("[entropybot] aa help: owner read failed (help stays off; said once): {}", e.toString());
            ownerReadWarned = true;
        }
    }

    private boolean ownerReadWarned;

    /**
     * AREAS (0.39.2, AreaFacts): the meanings at the bot's cell, the nearest base area and its distance, the owner's
     * near-me circle (a soft preference in companion mode, never a permission), the owner's note - as inputs and as
     * blackboard facts (area.here, area.nearestBase, area.nearOwner, area.note) for the scorer and the operator model.
     */
    private void areaFacts(io.github.mojolowjo.entropybot.aa.core.Inputs in, int[] me) {
        String dim = Storage.dim();
        io.github.mojolowjo.entropybot.guard.Policy pol = Core.INSTANCE.guard == null ? null : Core.INSTANCE.guard.core.policy();
        in.areasHere = io.github.mojolowjo.entropybot.aa.core.AreaFacts.here(pol, dim, me[0], me[1], me[2]);
        in.nearestBase = io.github.mojolowjo.entropybot.aa.core.AreaFacts.nearestBase(pol, dim, me[0], me[2]);
        in.baseDist = io.github.mojolowjo.entropybot.aa.core.AreaFacts.baseDist(in.nearestBase, me[0], me[2]);
        in.areaNote = io.github.mojolowjo.entropybot.aa.core.AreaFacts.note(pol, dim, me[0], me[1], me[2]);
        io.github.mojolowjo.entropybot.guard.Box near = Core.INSTANCE.guard == null ? null : Core.INSTANCE.guard.core.near.box();
        in.nearOwner = near != null && near.contains(dim, me[0], me[1], me[2]);
        bb.fact(io.github.mojolowjo.entropybot.aa.core.AreaFacts.HERE, in.areasHere.isEmpty() ? null : in.areasHere);
        bb.fact(io.github.mojolowjo.entropybot.aa.core.AreaFacts.NEAREST_BASE, in.nearestBase);
        bb.fact(io.github.mojolowjo.entropybot.aa.core.AreaFacts.NEAR_OWNER, in.nearOwner ? Boolean.TRUE : null);
        bb.fact(io.github.mojolowjo.entropybot.aa.core.AreaFacts.NOTE, in.areaNote);
    }

    /** AA_ROUND4A O: the centre of area {@code name} at my feet's height (for the house row's site), null none or unreadable. */
    int[] areaCell(String name) {
        if (name == null || bb.in.pos == null) return null;
        try {
            JsonObject a = c.policyArea(name);
            if (a == null || !a.has("x1")) return null;
            return new int[]{(int) ((PolicyCommands.n(a, "x1") + PolicyCommands.n(a, "x2")) / 2), bb.in.pos[1], (int) ((PolicyCommands.n(a, "z1") + PolicyCommands.n(a, "z2")) / 2)};
        } catch (RuntimeException e) {
            LOG.debug("[entropybot] aa: area cell {}: {}", name, e.toString());
            return null;
        }
    }

    /** {@code house} takes a box of 7x7 up to 4096 blocks (CampCommands.house); a round area or a bigger box does not fit. */
    private static boolean houseFits(JsonObject a) {
        try {
            if (a.has("round")) return false;
            long w = Math.abs(PolicyCommands.n(a, "x2") - PolicyCommands.n(a, "x1")) + 1, d = Math.abs(PolicyCommands.n(a, "z2") - PolicyCommands.n(a, "z1")) + 1;
            return w >= Tuning.i("aaRuntime.minSide") && d >= Tuning.i("aaRuntime.minSide") && w * d <= Tuning.i("aaRuntime.maxArea");
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Something that is not AA's runs: the owner's chain, a job, a gather, a hunt, a carry, a request; else null. */
    private String otherJob() {
        if (escapePending || escapeWay != null) return null;       // 0.36.a6: AA's own way out (pillar job / climb chain)
        if (c.chains.running()) return chainRunning() ? null : "chain " + c.chains.name();
        // runner ownership (w053-200-2: the line's deposit in the runner counted as AA's own run, so the order's task kept it)
        if (c.stepRun.running()) return typedRun && current >= 0 && runner.taskHolds() ? null : "steps " + c.stepRun.status();
        if (restoreInSlot()) return null;          // AA_STEP2 3: putting back blocks is AA's own work, never the owner's job
        if (c.jobs.running()) return c.jobs.job.type + " (" + c.jobs.job.status + ")";
        if (c.requests.busy()) return "a request";
        return null;
    }

    /**
     * The activity counter (0.36.1, review 7: task-specific first): a chain step done, the job's status text changing
     * (it carries "N broken", "picking up"...), items gained, a walk's distance to its goal shrinking; the position only
     * as a fallback, and then only a move of 8+ blocks from the last counted spot (standing and shuffling is no progress).
     */
    private void progressTick(LocalPlayer p) {
        String step = ownTyped() ? c.stepRun.steps.stepText() : !typedRun && chainRunning() ? c.chains.stepText() : null;
        if (step != null && !step.equals(lastStep)) progress++;
        lastStep = step;
        String js = c.jobs.running() ? c.jobs.job.status : null;
        if (js != null && !js.equals(lastJobStatus)) progress++;
        lastJobStatus = js;
        // AA_ROUND3 1 finding 4: putting back blocks stands still; each placement (or try) counts as progress
        RestoreRun rr = c.jobs.running() ? c.jobs.job.restoreRun : null;
        int rw = rr == null ? -1 : rr.placed;      // review: only placements (a retried block is no progress)
        progress = io.github.mojolowjo.entropybot.aa.core.RestoreProgress.tick(progress, lastRestoreWork, rw);
        lastRestoreWork = rw;
        // 0.39.z48 (run I 03:18:04: "stuck 40 s" while Baritone's chop broke a 7-block iron cluster): a block being broken is
        // progress. Read from the game's own break state that Baritone's break helper drives for its chop / mine process
        // (MultiPlayerGameMode#getDestroyStage, 0-9 per block): each new stage counts. 0.39.z76 send-back 4: read through
        // StepSignalsLive.destroyStage (Baritone clears isDestroying after each break tick, so the old gate read -1 always)
        int ds = StepSignalsLive.destroyStage(p);
        if (io.github.mojolowjo.entropybot.aa.core.BreakProgress.counts(lastDestroyStage, ds)) progress++;     // sb4 review: a -1 <-> stale flip is none
        lastDestroyStage = ds;
        int bagTotal = 0;
        for (int i = 0; i < 36; i++) bagTotal += p.getInventory().getItem(i).getCount();  // game fact: the player inventory has 36 slots (hotbar is slots 0-8)
        if (lastBag >= 0 && bagTotal > lastBag) progress++;          // gained (a deposit's drop is no progress by itself)
        // aa-night2 P0 3 (normal run: BASE_BED "stuck 40 s, no move, no bag change" while placing): a build's placed
        // blocks leave the bag, and that is its progress
        else if (lastBag >= 0 && bagTotal < lastBag && io.github.mojolowjo.entropybot.aa.core.BuildProgress.counts(startedKind)) progress++;
        lastBag = bagTotal;
        int[] pos = Jobs.here(p);
        int[] dest = c.jobs.running() ? Jobs.travelDest(c.jobs.job) : null;
        if (dest != null) {
            double d = Math.abs(dest[0] - pos[0]) + Math.abs(dest[1] - pos[1]) + Math.abs(dest[2] - pos[2]);
            if (lastGoalDist >= 0 && d < lastGoalDist - 1) progress++;
            lastGoalDist = d;
        } else lastGoalDist = -1;
        if (lastPos == null || Math.abs(pos[0] - lastPos[0]) + Math.abs(pos[1] - lastPos[1]) + Math.abs(pos[2] - lastPos[2]) >= Tuning.i("aaRuntime.movedBlocks")) {
            if (lastPos != null) progress++;
            lastPos = pos;
        }
    }

    private double lastGoalDist = -1;
    /** 0.39.z48: the break stage seen last tick (-1: not breaking). */
    private int lastDestroyStage = -1;
    /** The kind of the task AA started last (its progress rules differ: a build spends blocks). */
    private TaskKind startedKind;

    // ---- JobPort ----

    private String refusal;

    @Override public long start(TaskSpec t) {
        refusal = null;
        if (c.chains.running()) { refusal = "busy: " + c.chains.chainStatus(); return -1; }
        if (c.stepRun.running()) { refusal = "busy: " + c.stepRun.status(); return -1; }
        if (io.github.mojolowjo.entropybot.aa.door.Door.aaSlot(false, c.jobs.running(), restoreInSlot()) == io.github.mojolowjo.entropybot.aa.door.Door.Slot.HALT_RESTORE) {
            // AA_STEP2 3: the restore is AA's own, below every desire: halted, its blocks wait in the ledger
            String was = c.jobs.job.status;
            log("restore halted for " + t.kind() + " \"" + t.chain() + "\" (" + was + "; " + RestoreLive.INSTANCE.pendingCount() + " wait in the ledger)");
            c.jobs.finish("stopped: aa needs the slot (the restore waits)");
            if (c.jobs.running()) { refusal = "busy: the restore did not stop (" + c.jobs.job.status + ")"; return -1; }
        }
        if (c.jobs.running()) { refusal = "busy: " + c.jobs.job.status; return -1; }      // 0.36.1: any job, as otherJob() sees it
        if (c.requests.busy()) { refusal = "busy: a request is open"; return -1; }
        lastEnd = null;
        typedRun = false;
        pendingReturnSteps = null;
        escapeResumeSteps = null;
        startedKind = t.kind();
        clearEscape();
        escapes = 0;
        runningOpt = null;
        returnDone = null;
        taskReplan = t.replan();
        io.github.mojolowjo.entropybot.aa.Options.Option opt = optionFor(t.chain());
        // rm-execution2: every AA task runs on its typed steps (aa/moves/Steps over StepRun): Steps.run(option.steps)
        if (t.typed()) {
            List<io.github.mojolowjo.entropybot.aa.moves.Step> run = opt != null && opt.typed() ? stepsFrom(opt, 0) : t.steps();
            String r;
            // review 3 (fault 1): the first step runs inside runTyped, before this task's id is given - a put it starts waits for it
            newTaskStarting = true;
            put.startBegins();          // review 8: a put started twice in this one start is the same put
            try {
                r = runTyped(opt == null ? t.kind() + " " + t.source() : opt.memoryKey(), run, t.kind() + " " + (opt == null ? t.source() : opt.id()),
                        run == t.steps() ? t.uses() : null);      // 0.39.z61: the chain's counts go with its own steps only
            } finally {
                newTaskStarting = false;
            }
            if (r != null) {
                putSaid(put.startRefused(r));
                refusal = r;
                runningOpt = null;
                pendingReturnSteps = null;
                return -1;
            }
            current = ++seq;
            put.taskStarted(current);
            currentChain = t.chain();
            return current;
        }
        runningOpt = null;
        refusal = "error: no typed steps for " + t.kind() + " \"" + t.chain() + "\" (AA runs typed steps only)";
        return -1;
    }

    // ---- aa-replan: the stored return leg and the rolling re-score (aa/Replan) ----

    /** The option AA's task runs (null: not an option's chain), the step its chain started at, the stored way back. */
    private io.github.mojolowjo.entropybot.aa.Options.Option runningOpt;
    private int stepOffset;
    /** Where the option's chain started (the walk-back estimate at the ore step's end). */
    private int[] startPos;
    /** The ore step's end, held while the return leg runs; null: no return leg running. */
    private String returnDone;
    private final io.github.mojolowjo.entropybot.aa.Replan.Timer replanTimer = new io.github.mojolowjo.entropybot.aa.Replan.Timer();
    final io.github.mojolowjo.entropybot.aa.Replan.Log replanLog = new io.github.mojolowjo.entropybot.aa.Replan.Log();
    private long lastSwitchAt = -1, lastWanderAt = -1;
    /** aa-water (1f): the swim watch; a re-score forced on entering the water. */
    private final io.github.mojolowjo.entropybot.aa.SwimWatch swimWatch = new io.github.mojolowjo.entropybot.aa.SwimWatch();
    private boolean wetReplan;

    /** aa replan on|off (saved; default on on this branch). */
    boolean replanOn() {
        JsonObject d = data();
        return !d.has("replan") || d.get("replan").getAsBoolean();
    }

    static int lookTicksDefault() { return Tuning.i("aaRuntime.lookTicksDefault"); }  // Baritone's own default is 5

    /** "aa look [smooth <ticks>]": shows / sets how many ticks a head turn takes (smoothLookTicks, 1..60), saved. */
    String look(String arg) {
        String a = arg == null ? "" : arg.trim();
        int now = data().has("lookTicks") ? data().get("lookTicks").getAsInt() : lookTicksDefault();
        String live;
        try {
            live = String.valueOf(baritone.api.BaritoneAPI.getSettings().smoothLookTicks.value);
        } catch (RuntimeException | LinkageError e) {
            live = "?";
        }
        if (a.isEmpty()) return "aa look: smooth " + now + " ticks per turn (Baritone now " + live + ", default " + lookTicksDefault() + "); set with: aa look smooth <ticks>";
        String[] w = a.split("\\s+");
        int s;
        try {
            if (w.length != 2 || !w[0].equals("smooth")) throw new NumberFormatException();
            s = Integer.parseInt(w[1]);
        } catch (NumberFormatException e) {
            return "usage: aa look [smooth <ticks>] (1..60, now " + now + ")";
        }
        if (s < 1 || s > 60) return "usage: aa look smooth <ticks> (1..60, now " + now + ")";  // structural: range of the aa look smooth command
        data().addProperty("lookTicks", s);
        c.saved();
        if (on()) lookApply();
        return "ok: aa look smooth " + s + " ticks (was " + now + ")";
    }

    /** "aa horizon [seconds]": the sequencer's horizon (default 600; 30..7200), saved. */
    String horizon(String arg) {
        String a = arg == null ? "" : arg.trim();
        int now = io.github.mojolowjo.entropybot.aa.brain.Brain.horizon(bb);
        if (a.isEmpty()) return "aa horizon " + now + " s (plans of up to 3 desires that start within it); " + (tree.brain.planText() == null ? "no plan yet" : tree.brain.planText());
        int s;
        try {
            s = Integer.parseInt(a.replaceAll("(?i)s$", ""));
        } catch (NumberFormatException e) {
            return "usage: aa horizon <seconds> (30..7200, now " + now + ")";
        }
        if (s < 30 || s > 7200) return "usage: aa horizon <seconds> (30..7200, now " + now + ")";  // structural: range of the aa horizon command (seconds)
        data().addProperty("horizon", s);
        c.saved();
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.Brain.HORIZON_FACT, s);
        return "ok: aa horizon " + s + " s (was " + now + ")";
    }

    String replan(String arg) {
        String a = arg == null ? "" : arg.trim();
        if (!a.equals("on") && !a.equals("off")) return "usage: aa replan on|off (now " + (replanOn() ? "on" : "off") + "); " + replanLog.text(replanOn());
        data().addProperty("replan", a.equals("on"));
        c.saved();
        return "ok: replan " + a + (a.equals("on") ? " (re-score at each step and every 5 s on a long step; switch at 30% and 3 s cheaper)" : " (the chosen option runs to its end)");
    }

    /** The picked option whose command is this chain (a rung's picker chose it just now), or null. */
    private io.github.mojolowjo.entropybot.aa.Options.Option optionFor(String chain) {
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder))
            if (r.picker() instanceof io.github.mojolowjo.entropybot.aa.Options.Picker<?> op && op.ran() != null && op.ran().command().equals(chain)) {
                runningOpt = op.ran();
                LocalPlayer pl = Minecraft.getInstance().player;
                startPos = pl == null ? null : Jobs.here(pl);
                stepOffset = 0;
                replanTimer.reset();
                return runningOpt;
            }
        runningOpt = null;
        return null;
    }

    private io.github.mojolowjo.entropybot.aa.Options.Picker<?> pickerOf(io.github.mojolowjo.entropybot.aa.Options.Option o) {
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder))
            if (r.picker() instanceof io.github.mojolowjo.entropybot.aa.Options.Picker<?> op && op.ran() == o) return op;
        return null;
    }

    // ---- rm-execution: AA's typed steps (StepRun) ----

    /** AA's task runs on typed steps (StepRun), not a chain. */
    private boolean typedRun;
    /** The typed run's end was read (typedEnded ran for it). */
    private boolean typedEndSeen;
    /** The typed steps after the ore step, held while the return leg runs; the typed steps to go on with after an escape. */
    private List<io.github.mojolowjo.entropybot.aa.moves.Step> pendingReturnSteps, escapeResumeSteps;
    private String typedKey;
    /**
     * Runner ownership (tester-2 probe-3c w053-200-2 03:53:09.927: "aa deposit ended: ... cancelled: aa goal reached";
     * w003-60-2 03:42:04.354: the deposit's failed walk up read as the order's end): whose run the one step runner holds.
     * Every start on c.stepRun marks it here (runTyped and the way up: the task's; order(): another's); cancel(), poll() and
     * otherJob() act on the runner only while the task's own run is in it (aa/core/RunnerOwner).
     */
    private final io.github.mojolowjo.entropybot.aa.core.RunnerOwner runner = new io.github.mojolowjo.entropybot.aa.core.RunnerOwner();

    /**
     * Runner ownership: the task's typed run has ended and its end is not read yet (poll comes later in the tick): read now,
     * before {@code next}'s steps replace it in the runner, so the end stays the task's own (its reason, its failed step).
     */
    private void readTaskEndBefore(String next) {
        // review 2 (rule 23 (2)): the way up is the task's run too - its end is read by escapeTick from the same runner, so
        // it is read here first as well, never from the steps that replace it
        if (current >= 0 && wayUpEndRead()) {
            LOG.info("[entropybot] aa: the task's way up had ended - its end is read before the runner goes to {}", next);
            return;
        }
        if (current < 0 || !typedRun || typedEndSeen || lastEnd != null || escapePending || escapeWay != null || !runner.taskHolds() || c.stepRun.running()) return;
        typedEndSeen = true;
        typedEnded();
        LOG.info("[entropybot] aa: the task's run had ended - its end is read before the runner goes to {}", next);
    }
    /**
     * station-memory (0.39.z14): a station known anywhere (my placements, Baritone's scan: one lookup) counts, however far.
     * 0.39.z30: also run right before a re-plan, so the chain reads the station memory of now, not of the last sense.
     */
    private void stationFactsNow(io.github.mojolowjo.entropybot.aa.core.Inputs in) {
        // 0.39.z75 take (run AI 20:06:47: the helmet's only table was refused - "stuck 10 s short", "every known one is
        // refused" - yet a table in sight kept "a table near" true, so the chain priced the craft there at 0 s and never
        // priced making and placing a new one; the same way failed twice, parked): a sight or the camp latch counts only
        // while the station lookup does not refuse every known one (StationFact.near)
        // 0.39.z78 J5 slice 1: the one "station near" fact - the station lookup less the held ones (StationHolds); no sight,
        // no latch (StationFact.near)
        in.tableKnown = io.github.mojolowjo.entropybot.aa.StationFact.near(c.crafting.knownStation(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.CRAFT));
        in.furnaceKnown = io.github.mojolowjo.entropybot.aa.StationFact.near(c.crafting.knownStation(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.SMELT));
    }

    /** 0.39.z30: a re-plan reads the facts of now: the senses again (the bag after the last step), the inputs filled from them. */
    private void factsNow() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) return;
        sensed = c.senses.sense();
        sensedTick = Core.INSTANCE.tick();
        fill(bb.in, sensed, p, mc);
    }

    /** 0.39.z41: the path answers seen landed so far (LivePathPrice.landed). */
    private long pathLandedSeen;

    /**
     * 0.39.z41: a walk's full path answer landed (the background search, posted to this thread): the running order is priced
     * again at its next step (Steps.repriceAtNextStep through the order's own planner); an order that waits is priced again on
     * its next pick anyway.
     */
    /**
     * 0.39.z58 item 1 (D3 pricing queue; run Q 02:29:32: the crafting walks "computing" behind re-searches of alternatives):
     * the fork is told the walk the running typed step does or does next (Steps.walkAhead), so that goal's search goes first
     * and may use the pathCost.reserveForRunning slots; none while no typed run runs. Told on a change only (LivePathPrice).
     */
    private void runningWalkTick() {
        var st = c.stepRun.steps;
        // review 2: every run started (not only aa want) is a new order for the fork's "not answered yet" class; searches of
        // the old one still in flight keep the class they started with (the fork stores it per running search)
        if (st.runId() != orderRunTold) {
            orderRunTold = st.runId();
            LivePathPrice.INSTANCE.orderStarted();
        }
        // 0.39.z76 review: the running band walk too (feet IN its cell, keyed "in:x,y,z" as its ask)
        var w = typedRun && st.running() ? st.ahead() : null;
        LivePathPrice.INSTANCE.running(w == null ? null : new net.minecraft.core.BlockPos(w.cell()[0], w.cell()[1], w.cell()[2]), w != null && w.into());
        LivePathPrice.INSTANCE.sweep();          // 0.39.z76 J3-mod item 2: withdraw the asks nobody wants (ranked out / the bot left their start)
    }

    /** 0.39.z58 review 2: the step run last told to the fork as a new order. */
    private long orderRunTold;

    /**
     * 0.39.z75 metric fix B: an explore of the running order saw its missing source - the order is priced again where the
     * explore runs (Steps.reprice(true)); the explore ends only if the new price picks other steps. False: no typed run of
     * an order behind the explore (it ends on the source, as before).
     */
    boolean repriceOnFound(String known) {
        if (!ownTyped() || taskReplan == null || c.stepRun == null || !c.stepRun.steps.running()) return false;
        c.stepRun.steps.repriceAtNextStep(io.github.mojolowjo.entropybot.aa.moves.FactChange.found(known));
        return true;
    }

    /** 0.39.z77 seen: the veins asked so far (SeenAsk, pure). */
    private final io.github.mojolowjo.entropybot.aa.SeenAsk seenAsk = new io.github.mojolowjo.entropybot.aa.SeenAsk();

    /**
     * 0.39.z77 seen (owner 2026-10-26 ~17:05; runs BZ, CC: 12 veins passed by during walks, none priced within 90 s): the new
     * source cells since the last AA tick (Seen.drainFresh: a ray's first sighting, or the exposed-face patch with fair off)
     * - the first of a family the running order's steps need, within the sight reach (seen.range) and of a vein not asked yet,
     * prices the order again where the running step runs (FactChange.seen, Steps.reprice(true)). No order behind the run: the
     * cells are only sources for the next price (no ask). 0.39.z77 seen 2 (review: a cave burst of N veins was N whole re-prices
     * on N ticks): SeenAsk.tick keeps one ask in flight and sends the waiting veins together, at most one ask per
     * replan.everyMs (the planner's rolling re-score pace); a vein is marked asked only when its re-price ran, for this run.
     */
    private void seenTick(LocalPlayer p) {
        var seen = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.seen();
        if (seen == null) return;
        var fresh = seen.drainFresh();
        if (!ownTyped() || taskReplan == null || c.stepRun == null || !c.stepRun.steps.running()) return;
        String dim = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.dim();
        List<io.github.mojolowjo.entropybot.aa.SeenAsk.Cell> cells = new ArrayList<>();
        for (var f : fresh) {
            if (dim == null || !dim.equals(f.dim())) continue;
            var cell = f.cell();
            cells.add(new io.github.mojolowjo.entropybot.aa.SeenAsk.Cell(cell.family(), cell.x(), cell.y(), cell.z()));
        }
        // 0.39.z77 seen 3 (run CU 21:00-21:05): a vein asks only while the run still lacks its family after the bag and the
        // furnaces' inputs (the jobs' remaining input in this dimension), and never while the running step needs no walk
        seenAsk.caveTarget(StepHands.caveTargetDist());                         // D15: a caving step's sightings re-price only when closer
        var asked = seenAsk.tick(c.stepRun.steps, cells, Jobs.here(p), this::sourceBlocksOf, io.github.mojolowjo.entropybot.cave.ExploreRules::smeltInputs,
                io.github.mojolowjo.entropybot.sense.Seen.range(), io.github.mojolowjo.entropybot.aa.brain.GameClock.ms(), io.github.mojolowjo.entropybot.aa.Replan.everyMs(), liveBag(), furnaceInputs(dim));
        for (String n : seenAsk.notes()) LOG.info("[entropybot] aa: {}", n);
        if (asked != null) LOG.info("[entropybot] aa: {} - the order is priced again where the step runs", asked.text());
    }

    /** 0.39.z77 seen 3: the furnace jobs' remaining inputs in dimension {@code dim} (item id -> count; none known: empty). */
    private Map<String, Integer> furnaceInputs(String dim) {
        Map<String, Integer> furnace = new java.util.HashMap<>();
        for (var j : c.crafting.furnaces().all())
            if (j.input != null && dim != null && dim.equals(j.dim) && j.remaining() > 0) furnace.merge(j.input, j.remaining(), Integer::sum);
        return furnace;
    }

    /**
     * 0.39.z77 trip (run CU 21:02-21:06): the typed order run now - its order, running step, that step's planned counts and
     * the furnaces' inputs - for the batch trip's hold (BatchWay.RUN_FACT); null while no order's typed run runs.
     */
    private io.github.mojolowjo.entropybot.aa.brain.BatchWay.Run tripRun() {
        if (!ownTyped() || taskReplan == null || c.stepRun == null || !c.stepRun.steps.running()) return null;
        var st = c.stepRun.steps;
        int at = st.index();
        if (at < 0 || at >= st.steps().size()) return null;
        // 0.39.z77 trip 2 (run CV 22:03:00-22:06:44): the order itself - on the goal list, or carried on after Goals.done took it off
        String id = taskReplan.desire();
        io.github.mojolowjo.entropybot.aa.brain.Goals.Goal goal = carried.get(id);
        for (var g : io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb)) if (g.id().equals(id)) goal = g;
        return new io.github.mojolowjo.entropybot.aa.brain.BatchWay.Run(id, goal, st.steps().get(at), st.usesOf(at),
                furnaceInputs(io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.dim()));
    }

    private void pathLandedTick() {
        // 0.39.z78 D6: a planner result posted is an answer landing too - the running stand re-prices and takes it
        long pl = plannerWorker.landed();
        if (pl != plannerLandedSeen) {
            plannerLandedSeen = pl;
            if (ownTyped() && taskReplan != null) c.stepRun.steps.repriceAtNextStep(io.github.mojolowjo.entropybot.aa.moves.FactChange.priced("the planner's answer (off the render thread)"));
        }
        long v = LivePathPrice.INSTANCE.landed();
        if (v == pathLandedSeen) return;
        pathLandedSeen = v;
        if (ownTyped() && taskReplan != null) c.stepRun.steps.repriceAtNextStep(io.github.mojolowjo.entropybot.aa.moves.FactChange.priced(LivePathPrice.INSTANCE.lastLanded()));
    }

    /** 0.39.z30: the running task's re-plan on a changed fact (an order's), null: none. */
    private io.github.mojolowjo.entropybot.aa.core.JobPort.TaskSpec.Replan taskReplan;
    /** Rule 7: when the task's typed run started, the bag and the cell then (-1: none running). */
    private long typedStartMs = -1;
    private Map<String, Integer> typedStartBag = Map.of();
    private int[] typedStartAt;

    /** Starts AA's typed steps; null when they run, else why not. */
    private String runTyped(String key, List<io.github.mojolowjo.entropybot.aa.moves.Step> steps, String label) { return runTyped(key, steps, label, null); }

    /** 0.39.z61: as above, with the plan's own counts per step ({@code uses}: Chain#uses; null: none known). */
    private String runTyped(String key, List<io.github.mojolowjo.entropybot.aa.moves.Step> steps, String label, List<Map<String, Integer>> uses) {
        typedKey = key;
        if (typedStartMs < 0) {         // rule 7: the task's first start (a replan or an escape goes on with the same clock)
            typedStartMs = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
            typedStartBag = liveBag();                   // 0.39.z60 item 4: the bag now, not the last sensed one
            fastEndSeen = -1;                            // review 4: no end held from an earlier task
            LocalPlayer sp = Minecraft.getInstance().player;
            typedStartAt = sp == null ? null : Jobs.here(sp);
            // reserves-once (b) / job-review-leftovers (4): typedStartBag is the one store of the bag at the task's first start;
            // keptFromUse reads the run's own kept amounts at its start from it (Goals.keptForRun with the start bag)
        }
        var rp = taskReplan;
        // 0.39.z30: an order's step failing on a changed fact is charged in Failures under the order by the fact's key, then re-planned
        // 0.39.z70: around() keeps the order's own answers (its count for the park line, the plan diffs, the park's facts)
        io.github.mojolowjo.entropybot.aa.moves.Steps.Replanner replan = rp == null ? null : io.github.mojolowjo.entropybot.aa.moves.Steps.Replanner.around(rp.planner(), (failed, fact, why) -> {
            if (!fact.price()) tree.brain.failures.counted(rp.desire(), fact.key(), why);     // 0.39.z41: a new price is no failure
            factsNow();
        });
        typedRun = true;                 // 0.39.z61: set before the start, so the first step's reserves see the running order
        String r;
        taskStarting = true;             // merge review 2026-11-23: the first step's free bag is the task's (keptFromOthers), before the runner is marked
        try {
            r = c.stepRun.start(key, steps, label, replan, uses);
        } finally {
            taskStarting = false;
        }
        // runner ownership: the mark follows what the runner holds (RunnerOwner.took: busy took nothing; a start that failed
        // at its first step replaced the run in the runner, its end is this task's own and the caller reads r)
        if (io.github.mojolowjo.entropybot.aa.core.RunnerOwner.took(r)) runner.taskStarts(io.github.mojolowjo.entropybot.aa.core.RunnerOwner.named(label, r));
        typedEndSeen = r != null;
        if (r == null) slow.chainStarted();
        return r;
    }

    /** The option's typed steps from {@code from}; with a way back after its ore step, only up to that step (the rest waits). */
    private List<io.github.mojolowjo.entropybot.aa.moves.Step> stepsFrom(io.github.mojolowjo.entropybot.aa.Options.Option o, int from) {
        List<io.github.mojolowjo.entropybot.aa.moves.Step> steps = o.steps();
        stepOffset = from;
        pendingReturnSteps = null;
        int a = o.ret().afterStep();
        if (o.ret().leg() != io.github.mojolowjo.entropybot.aa.Replan.Leg.NONE && a >= from && a < steps.size()) {
            pendingReturnSteps = new ArrayList<>(steps.subList(a + 1, steps.size()));
            return new ArrayList<>(steps.subList(from, a + 1));
        }
        return new ArrayList<>(steps.subList(Math.min(from, steps.size()), steps.size()));
    }

    /**
     * The typed run ended (StepRun's Steps: DONE or FAILED with its stage and reason): as chainEnded does for a chain, a
     * stuck walk under ground starts the escape and goes on with the failed step afterwards; a done ore step with a way
     * back stored runs the return leg; else the end is the task's end.
     */
    private void typedEnded() {
        stripAirSaid.clear();                 // z55 review 4: the strip-air / not-loaded lines are said again in the next run
        var st = c.stepRun.steps;
        String msg = st.why();
        boolean done = st.phase() == io.github.mojolowjo.entropybot.aa.moves.Steps.Phase.DONE;
        if (!done && on() && (AaEscape.stuck(msg) || holeStuckNow(msg)) && escapes < AaEscape.maxPerTask()) {
            int i = Math.max(0, AaEscape.failedStep(msg) - 1);
            List<io.github.mojolowjo.entropybot.aa.moves.Step> all = st.steps();
            if (i < all.size()) {
                stepOffset += i;
                escapes++;
                runStuckHalts++;
                escapePending = true;
                escapeResumeSteps = new ArrayList<>(all.subList(i, all.size()));
                escapeFail = msg;
                LOG.info("[entropybot] aa: the step ended stuck under ground - getting out myself (escape {} of this task), then: {}", escapes,
                        io.github.mojolowjo.entropybot.aa.moves.Step.label(escapeResumeSteps));
                return;
            }
        }
        if (done && pendingReturnSteps != null && on()) {
            returnDone = msg;
            escapeResumeSteps = pendingReturnSteps.isEmpty() ? null : pendingReturnSteps;
            pendingReturnSteps = null;
            escapeWay = "return";
            escapePending = true;
            return;
        }
        lastEnd = msg;
        lastEndStep = done ? null : st.failedStep();            // chop D: the source a failed step charges
        pendingReturnSteps = null;
        // deposit-goal stage 4: the put's end, on this same read - the run ended done, or failed at a step after the put
        // (the put's own step is never the failed one then)
        // review 2 (fault 1): only the end of the task the put started in reads it (putReached)
        putSaid(put.ended(current, done, lastEndStep, msg));
    }

    /** chop D: the typed step the ended run failed at (read with its end in {@link #poll}). */
    private io.github.mojolowjo.entropybot.aa.moves.Step lastEndStep;

    /** The ore step is done and a pillar way back is stored: check the shaft and the blocks again, pillar or walk. */
    private void startReturn(LocalPlayer p, Minecraft mc) {
        escapeOpt = null;
        try {
            int[] me = Jobs.here(p);
            net.minecraft.world.level.Level lv = mc.level;
            int under = Jobs.rockOverHead(lv, me[0], me[1], me[2]), hole = stepOutLevels(lv, me);
            boolean out = Jobs.belowSurface(lv, me[0], me[1], me[2]) == 0;     // EH review (rule 23): the one reader
            // AA_ROUND3 1 (aa388): the levels are the hole's step-out level (holeExit), never "the first cell that sees the
            // sky" (every cell of a 1-wide shaft does); with ground overhead the scan to the first open sky cell
            int levels = out ? 0 : io.github.mojolowjo.entropybot.aa.WayUp.returnLevels(under, hole, skyLevels(lv, me));
            int top = me[1] + levels;
            List<io.github.mojolowjo.entropybot.aa.Replan.Cell> col = column(lv, me, levels);
            double back = startPos == null ? 0 : Math.sqrt(Math.pow(startPos[0] - me[0], 2) + Math.pow(startPos[2] - me[2], 2));
            double walk = io.github.mojolowjo.entropybot.aa.Replan.walkCost(levels, back);
            Map<String, Integer> bag = sensed != null && sensed.feas != null ? sensed.feas.bag : Map.of();
            int tw = AaEscape.throwaway(bag);
            var way = io.github.mojolowjo.entropybot.aa.Replan.chooseNow(col, levels, tw, walk, io.github.mojolowjo.entropybot.aa.brain.ToolWear.kit(bb.in));
            String why = way.why() + (runningOpt == null ? "" : "; planned " + runningOpt.ret().text());
            LOG.info("[entropybot] aa: way back at {}: {} - {}", Jobs.fmt(me), way.leg().name().toLowerCase(), why);
            var leg = way.leg();
            if (leg == io.github.mojolowjo.entropybot.aa.Replan.Leg.PILLAR || leg == io.github.mojolowjo.entropybot.aa.Replan.Leg.TUNNEL) {
                int[] e = {me[0], top, me[2]};
                String r = leg == io.github.mojolowjo.entropybot.aa.Replan.Leg.PILLAR ? PaperPlan.INSTANCE.pillar(c, e, c.owner()) : PaperPlan.INSTANCE.tunnelUp(c, e, c.owner());
                if (r != null && !r.startsWith("error") && !r.startsWith("busy") && c.jobs.running()) {
                    escapeWay = "pillar";
                    escapeJob = c.jobs.job;
                    return;
                }
                LOG.info("[entropybot] aa: the {} back did not start ({}) - walking", leg.name().toLowerCase(), r);
            }
            escapeResumeNow("way back: " + why);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: way back failed: {}", e.toString());
            escapeResumeNow("way back error, walking: " + e);
        }
    }

    /**
     * aa-replan: at each step boundary, and every 5 s on a step older than 15 s, the running option's rung re-scores
     * its options from here; a switch (30% and 3 s cheaper, not within 20 s of the last, not mid dig-down or pillar)
     * stops the running step and starts the other option from the step where they differ. Logged with both scores.
     */
    /**
     * aa-water (to-do 1f): on entering the water the running option is re-scored at once; in the water with no progress
     * for 20 s the running step ends "no progress while swimming 20 s", which the option's rung records against that
     * option (Failures) and answers with the next one.
     */
    private void swimTick(LocalPlayer p, long now) {
        boolean running = runningOpt != null && ownRunning();
        var ev = swimWatch.tick(p.isInWater(), running, progress, now);
        if (ev == io.github.mojolowjo.entropybot.aa.SwimWatch.Event.ENTERED) {
            wetReplan = true;
            LOG.info("[entropybot] aa: in the water during {} - re-scoring", runningOpt.id());
        } else if (ev == io.github.mojolowjo.entropybot.aa.SwimWatch.Event.STALLED && (typedRun || c.jobs.running())) {
            LOG.info("[entropybot] aa: {} during {} (air {}) - that option failed", io.github.mojolowjo.entropybot.aa.SwimWatch.REASON, runningOpt.id(), p.getAirSupply());
            // review 2: STALLED comes only while ownRunning() (the task's own run); the cancel asks the same mark again
            if (typedRun) { if (ownTyped()) c.stepRun.steps.cancel(io.github.mojolowjo.entropybot.aa.SwimWatch.REASON); }
            else c.jobs.finish(io.github.mojolowjo.entropybot.aa.SwimWatch.REASON);
        }
    }
    private void replanTick(LocalPlayer p, long now) {
        if (current < 0) { replanTimer.reset(); wetReplan = false; return; }
        if (!replanOn() || runningOpt == null || !ownRunning() || escapePending || escapeWay != null) return;
        if (!typedRun) return;
        String st = c.stepRun.steps.stepText();
        int[] me = Jobs.here(p);
        int at = c.stepRun.steps.index();
        io.github.mojolowjo.entropybot.aa.moves.Step step = at < 0 ? null : c.stepRun.steps.steps().get(at);
        String body = step == null ? null : step.text();
        // aa-replan 2 (aa381): the ore step went cave to cave far from the planned target: re-plan (every 5 s while so)
        boolean wandered = io.github.mojolowjo.entropybot.aa.Replan.oreStep(step)
                && io.github.mojolowjo.entropybot.aa.Replan.wandered(io.github.mojolowjo.entropybot.aa.Replan.targetOf(runningOpt.id()), me);
        boolean due = replanTimer.due(st, now);
        if (!due && wandered && now - lastWanderAt >= io.github.mojolowjo.entropybot.aa.Replan.everyMs()) due = true;
        if (wetReplan) { wetReplan = false; due = true; }       // aa-water: in the water now: the water ways price it
        if (!due) return;
        if (wandered) lastWanderAt = now;
        var op = pickerOf(runningOpt);
        if (op == null) return;
        var fresh = op.rescore(bb);
        if (fresh == null) return;
        replanLog.checks++;
        int idx = stepOffset + at;
        boolean mid = io.github.mojolowjo.entropybot.aa.Replan.digOrPillarStep(step, me)
                && (step instanceof io.github.mojolowjo.entropybot.aa.moves.Step.Walk || bb.in.underDepth > 0 || bb.in.underGround);
        var d = io.github.mojolowjo.entropybot.aa.Replan.decide(runningOpt, fresh.ranked(), idx, now, lastSwitchAt, mid, wandered);
        if (wandered) LOG.warn("[entropybot] aa: bug signal: replan check, wandered from {} to {}: {}", runningOpt.id(), Jobs.fmt(me), d.why());
        if (!d.switches()) {
            if (d.why().contains("locked") || d.why().contains("mid dig")) replanLog.held++;
            return;
        }
        String from = runningOpt.id();
        String line = "replan: " + d.why() + " at step " + (idx + 1) + " (" + body + ") -> " + d.to().id();
        LOG.info("[entropybot] aa: {}", line);
        tracer.decision(now, "replan", bb.task() == null ? TaskKind.NONE : bb.task().kind, d.to().command(), line);
        c.stepRun.steps.clear();             // the switch is no failure of the running way: no end is read for it
        typedEndSeen = true;
        if (c.jobs.running()) c.jobs.finish("stopped: aa replan");
        String tr = runTyped(d.to().memoryKey(), stepsFrom(d.to(), d.from()), "replan " + d.to().id());
        op.adopt(fresh, d.to());
        runningOpt = d.to();
        lastSwitchAt = now;
        replanTimer.reset();
        replanLog.switches++;
        replanLog.add(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date()) + " " + from + " " + Math.round(d.cur()) + " -> " + d.to().id() + " " + Math.round(d.alt()));
        if (tr != null) lastEnd = "error: the replan switch to " + d.to().id() + " did not start: " + tr;
        else currentChain = d.to().command();
    }

    @Override public String lastRefusal() { return refusal; }

    @Override public JobState poll(long taskId) {
        if (taskId != current) return JobState.gone("an older task");
        if (typedRun && !typedEndSeen && lastEnd == null && !escapePending && escapeWay == null) {
            if (!runner.taskHolds()) {
                // runner ownership (w003-60-2 03:42:04.354: the deposit's "the walk up ended short" read as the order's own
                // end, the order parked on it): the run in the runner is another's, so its end is never this task's. The
                // task's own run is gone from the runner with its end not read: the task is lost to that run, said
                typedEndSeen = true;
                String line = runner.endNotMine();
                if (line != null) LOG.info("[entropybot] aa: {}", line);
                putSaid(put.lost(current));   // review 2 (fault 1)
                current = -1;
                typedStartMs = -1;
                fastEndSeen = -1;
                runner.taskOver();
                return JobState.gone("steps " + runner.name() + " (it took the runner before this task's end was read)");
            }
            if (!c.stepRun.running()) {
                typedEndSeen = true;
                typedEnded();
            }
        }
        if (lastEnd != null) {
            if (holdForSync(lastEnd)) return JobState.RUNNING;   // 0.39.z60 review 4: the server's bag sync
            String e = lastEnd;
            lastEnd = null;
            current = -1;
            e = fastEnd(e);
            // aa-prereq (aa391: "done - mining coal: got 0 of 32 - no coal ore known yet" in 3 s counted done): a task
            // that gained nothing of what it was sent for is a failure (Failures holds it), never a success
            if (e.startsWith("done") && io.github.mojolowjo.entropybot.aa.AaLadder.zeroGain(e)) {
                LOG.info("[entropybot] aa: the task ended \"done\" with nothing gained - counted failed: {}", e);
                e = "failed: nothing gained - " + e.substring(4).replaceFirst("^\\s*-\\s*", "");
                return JobState.failed(e);
            }
            var failedAt = lastEndStep;
            lastEndStep = null;
            return e.startsWith("done") ? JobState.done(e) : JobState.failed(e, failedAt);
        }
        if (escapePending || escapeWay != null) return JobState.RUNNING;      // 0.36.a6: getting out, then the task goes on
        if (typedRun) return JobState.RUNNING;                                  // its end comes through typedEnded above
        if (!chainRunning()) {
            current = -1;
            String who = c.chains.running() ? "chain " + c.chains.name() : c.jobs.running() ? "job " + c.jobs.job.type : "someone (stop or a clear)";
            return JobState.gone(who);
        }
        return JobState.RUNNING;
    }

    /** 0.39.z60 review 4: the game time the typed run's end was first seen (-1: none held) and its run time then. */
    private long fastEndSeen = -1, fastEndRanMs;

    /** 0.39.z60 review 4: the level's game time (0 with no level). */
    private static long gameTimeNow() {
        var lv = Minecraft.getInstance().level;
        return lv == null ? 0 : lv.getGameTime();
    }

    /** How far the bot went since the typed run started (0 with no player or start cell). */
    private double movedSinceStart() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || typedStartAt == null) return 0;
        int[] now = Jobs.here(p);
        return Math.hypot(now[0] - typedStartAt[0], Math.hypot(now[1] - typedStartAt[1], now[2] - typedStartAt[2]));
    }

    /**
     * 0.39.z60 review 4 (on a server the bag reaches the client a few ticks after the craft or pickup): true while a fast
     * "done" shows no bag change yet and fewer than failures.fastEndSyncTicks game ticks passed since its end was first
     * seen - the end is held (the task still RUNNING) and looked at again; the run time is the one at the end.
     */
    private boolean holdForSync(String e) {
        if (!typedRun || typedStartMs < 0) return false;
        long now = gameTimeNow();
        if (fastEndSeen < 0) {
            fastEndSeen = now;
            fastEndRanMs = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms() - typedStartMs;
        }
        var h = io.github.mojolowjo.entropybot.aa.brain.FastEnd.settle(e, fastEndRanMs, typedStartBag, liveBag(), movedSinceStart(),
                c.stepRun.steps.stepText(), now - fastEndSeen);
        return h.waitSync();
    }

    /** Rule 7: a typed run that ends "done" within failures.fastEndMs having changed nothing is a failure with its stage (FastEnd). */
    private String fastEnd(String e) {
        long start = typedStartMs;
        typedStartMs = -1;
        long ranMs = fastEndSeen >= 0 ? fastEndRanMs : io.github.mojolowjo.entropybot.aa.brain.GameClock.ms() - start;   // review 4: the time at the end
        fastEndSeen = -1;
        if (!typedRun || start < 0) return e;
        // 0.39.z60 item 4 (run R 03:50:45: "order torch stopped: failed: ended after 256 ms changing nothing at its first step
        // - ok: made 4 torch", then "got 4 torch (goal 4 done)"): both bags were the SENSED one (bb.in.bag, read every 10
        // ticks), which had not caught the craft 5 ticks old - the end is judged on the player's bag now (start and end alike)
        String v = io.github.mojolowjo.entropybot.aa.brain.FastEnd.verdict(e, ranMs, typedStartBag,
                liveBag(), movedSinceStart(), c.stepRun.steps.stepText());
        if (v == null) return e;
        LOG.info("[entropybot] aa: the task ended \"done\" at once with nothing changed - counted failed: {}", v);
        return v;
    }

    /**
     * 0.39.z60 item 4: the player's bag now ({id: n}, the 36 slots: Gui.inventory) for the fast-end check; the sensed bag
     * only with no player (it is then the last known one, said by the senses).
     */
    private Map<String, Integer> liveBag() {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p != null) return io.github.mojolowjo.entropybot.gui.Gui.inventory(p);
        return bb.in.bag == null ? Map.of() : new java.util.HashMap<>(bb.in.bag);
    }

    @Override public void cancel(long taskId, String why) {
        if (taskId != current) return;
        putSaid(put.cancelled(current, why));   // review 2 (fault 1)
        current = -1;
        typedStartMs = -1;
        fastEndSeen = -1;                                // 0.39.z60 review 4
        clearEscape();
        if (chainRunning()) c.chains.clear();
        // runner ownership (w053-200-2 03:53:09.927: the torch order's "goal reached" stopped the line's deposit, "aa deposit
        // ended: stopped at step 1 (up to the surface ...): cancelled: aa goal reached"): a cancel stops the run in the
        // runner only when it is this task's own; another's run (and the job doing its work) is left running, said
        boolean others = typedRun && c.stepRun.running() && !runner.taskHolds();
        runner.taskOver();
        if (others) {
            typedEndSeen = true;
            String line = runner.cancelLeft(why);
            if (line != null) LOG.info("[entropybot] aa: {}", line);
            return;
        }
        if (typedRun) {
            typedEndSeen = true;
            c.stepRun.stop("aa " + why);
        }
        if (c.jobs.running()) c.jobs.finish("stopped: aa " + why);
    }

    @Override public long progress(long taskId) { return progress; }

    /**
     * 0.39.z46: the no-progress watch on an order's typed run: the running step's source fact, the order re-plans. 0.39.z70
     * (D2 3.1, run O P5): a typed run that has ended - before the watch, or in the watch's own re-plan - is ENDED, so the
     * watch leaves the end to the next poll (its own reason, never "no progress").
     */
    @Override public NoProgress noProgress(long taskId, String text) {
        if (taskId != current || !ownTyped() || taskReplan == null) return NoProgress.NOT_MINE;
        if (!c.stepRun.steps.running()) return NoProgress.ENDED;
        if (c.stepRun.steps.standsOnItsOwnBound()) return NoProgress.MONITORED;     // worlds run 1: the stand's own bound judges it, never the no-move watch
        if (c.stepRun.steps.monitorJudges()) return NoProgress.MONITORED;      // 0.39.z78 run EJ (rule 23 (2)): the monitor is the one reader
        if (c.stepRun.steps.noProgress(text)) return NoProgress.REPLANNED;
        return c.stepRun.steps.running() ? NoProgress.NOT_MINE : NoProgress.ENDED;     // still running: paused (the watch as before)
    }

    /**
     * 0.36.1 (review 6): a real pause: the chain's running step ends as "interrupted: low health ..." so Chains retries
     * that step (up to 3 times) once the reflexes are calm and health is back (Chains.stepChain's fight retry); the chain
     * itself stays, so the task is still RUNNING for AA. Resume needs nothing: the chain's own retry clock goes on.
     */
    @Override public void pause(long taskId, String why) {
        if (taskId != current) return;
        if (typedRun) {                  // rm-execution: the step's Baritone work stops, its clock stands still; resume starts it again
            if (ownTyped()) c.stepRun.steps.pause(why);      // review 2: another's run in the runner is not the task's to pause
            return;
        }
        if (!chainRunning()) return;
        if (c.jobs.running()) c.jobs.finish("interrupted: low health or danger - aa paused the step (" + why + ")");
    }

    @Override public void resume(long taskId) {
        if (taskId == current && ownTyped()) c.stepRun.steps.resume();
    }

    @Override public void log(String line) {
        if (line.startsWith("brain picked ")) runPicks++;
        LOG.info("[entropybot] aa: {}", line);
    }

    /** orders-tier: an order that stopped, whispered to the owner (the log line comes from the caller). */
    @Override public void tellOwner(String line) { c.whisper(c.owner(), "aa: " + line); }

    @Override public void incident(String what) {
        try {
            Core.INSTANCE.recorder.jobEnded("aa", what, "error: " + what);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa incident: {}", e.toString());
        }
        ScenarioDump.onFail(this, what);     // sim step 1: a scenario file at a failed end (debug.scenarioOnFail, off by default)
    }

    /** Chains tells every listener how a chain ended; AA keeps its own. */
    void chainEnded(String name, String msg) {
        // rm-execution2: AA's own tasks run on typed steps; the only chain AA starts is the AI operator's request
        if (CHAIN.equals(name) && current >= 0 && !typedRun) lastEnd = msg;
    }

    /** rm-execution2: the escape's way up (its typed steps) ended: go on with the task, the next way up, or fail it. */
    private void wayUpEnded(boolean done, String msg) {
        escapeWay = null;
        if (done) {
            escapePending = true;
            escapeWay = "resume";
        } else if (escapeOpt != null && escapes < AaEscape.maxPerTask()) {
            // AA_ROUND3 1 finding 3: the failed way (a heading) is held in Failures with its stage and reason; the next priced way runs
            wayMem.failed(escapeOpt.memoryKey(), msg == null ? "the way up ended without a word" : msg, bb.clock.now());
            LOG.info("[entropybot] aa: wayup: {} failed ({}) - held; the next way up", escapeOpt.id(), msg);
            escapes++;
            escapeOpt = null;
            escapePending = true;
        } else {
            if (escapeOpt != null) wayMem.failed(escapeOpt.memoryKey(), msg == null ? "the way up ended without a word" : msg, bb.clock.now());
            escapeFailNow("climbing out failed too: " + msg);
        }
    }

    /**
     * aa372 gap: the walk failed at the bottom of a hole open to the sky (a 1x1 shaft the bot dug: "not under ground" by
     * the shared rule, so the under-ground end never came). The trigger is the owner's: the walk failed and the goal is
     * above me, or I stand in a cell I dug myself; and there is a way out above (AaEscape.holeStuck). Never throws.
     */
    private boolean holeStuckNow(String msg) {
        try {
            if (!AaEscape.walkFailed(msg)) return false;
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            if (p == null || mc.level == null) return false;
            int[] me = Jobs.here(p);
            String dim = io.github.mojolowjo.entropybot.guard.Guard.dimOf(mc.level);
            boolean dug = io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.dug(dim, me[0], me[1], me[2]);
            return AaEscape.holeStuck(msg, me[1], AaEscape.destOf(msg), dug, stepOutLevels(mc.level, me));
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: hole check failed: {}", e.toString());
            return false;
        }
    }

    /**
     * The LEVELS up from the feet to where the bot can step out sideways (AaEscape.holeExit): 0 = here, -1 = none - how
     * many blocks a pillar or a stair needs (the escape's rung), not an under-ground test: whether the bot is below the
     * surface is Jobs.belowSurface's (0.39.z78 EH review: renamed from holeUp; the out tests read the one reader).
     */
    private static int stepOutLevels(net.minecraft.world.level.Level lv, int[] me) {
        java.util.function.IntPredicate open = dy -> openCell(lv, me[0], me[1] + dy, me[2]);
        java.util.function.IntPredicate stepOut = dy -> {
            for (int[] s : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                if (openCell(lv, me[0] + s[0], me[1] + dy, me[2] + s[1]) && openCell(lv, me[0] + s[0], me[1] + dy + 1, me[2] + s[1])) return true;
            return false;
        };
        return AaEscape.holeExit(AaEscape.holeMaxUp(), open, stepOut);
    }

    /** With ground overhead: the levels up to the first cell with open feet, head and sky (at most 2 x the tunnel cap). */
    private static int skyLevels(net.minecraft.world.level.Level lv, int[] me) {
        int maxY = Math.min(lv.getMaxBuildHeight() - 2, me[1] + 2 * io.github.mojolowjo.entropybot.aa.Replan.tunnelCap());
        for (int y = me[1] + 2; y <= maxY; y++)
            if (openCell(lv, me[0], y - 1, me[2]) && openCell(lv, me[0], y, me[2]) && lv.canSeeSky(new net.minecraft.core.BlockPos(me[0], y, me[2]))) return y - 1 - me[1];
        return maxY - me[1];
    }

    /** The column over the head for {@code levels} up (the head cells on the way: feet+2 .. feet+levels+1), priced cell by cell. */
    private static List<io.github.mojolowjo.entropybot.aa.Replan.Cell> column(net.minecraft.world.level.Level lv, int[] me, int levels) {
        List<io.github.mojolowjo.entropybot.aa.Replan.Cell> col = new java.util.ArrayList<>();
        for (int y = me[1] + 2; y <= me[1] + levels + 1; y++) col.add(cellAt(lv, me[0], y, me[2]));
        return col;
    }

    /** One cell for WayUp: open, mine, the BreakPolicy multiplier (denied = infinite), fluids, a falling block. */
    private static io.github.mojolowjo.entropybot.aa.Replan.Cell cellAt(net.minecraft.world.level.Level lv, int x, int y, int z) {
        var pr = io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE;
        String dim = lv.dimension().location().toString();
        net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(x, y, z);
        if (!lv.isLoaded(q)) return new io.github.mojolowjo.entropybot.aa.Replan.Cell(false, false, Double.POSITIVE_INFINITY, false, false, false);
        var st = lv.getBlockState(q);
        var fl = io.github.mojolowjo.entropybot.guard.PolicyRuntime.fluidOf(st);
        boolean open = openCell(lv, x, y, z);
        double mult = 1;
        String reason = null;
        boolean own = pr.dug(dim, x, y, z);
        if (!open && fl == io.github.mojolowjo.entropybot.guard.BreakPolicy.Fluid.NONE) {
            if (st.getDestroySpeed(lv, q) < 0) mult = Double.POSITIVE_INFINITY;            // bedrock and the like
            else {
                var f = pr.facts(lv, q, false).withDug(own);
                var v = pr.judge("aa-wayup", io.github.mojolowjo.entropybot.guard.BreakPolicy.Action.BREAK, io.github.mojolowjo.entropybot.guard.BreakPolicy.Intent.DIG_OUT, dim, x, y, z, f, pr.where());
                mult = v.allowed() ? v.multiplier() : Double.POSITIVE_INFINITY;
                if (!v.allowed()) reason = v.reason();           // 0.39.z26 (last) 4: the refusal's reason goes to aa why
            }
        }
        return new io.github.mojolowjo.entropybot.aa.Replan.Cell(open, own, mult,
                fl == io.github.mojolowjo.entropybot.guard.BreakPolicy.Fluid.LAVA, fl == io.github.mojolowjo.entropybot.guard.BreakPolicy.Fluid.WATER,
                st.getBlock() instanceof net.minecraft.world.level.block.FallingBlock, reason);
    }

    /**
     * Review 2 item 5: block light on a 9 x 9 grid (step 4) within 16 of the bot at its feet level, as the lit share
     * (Costs.litShare): one torch at the feet lights about 5 of 81 points, a lit camp most of them.
     */
    // ---- AA_CLEANUP 4 / AA_ROUND4 B1-B3: the threat facts, the surface height, the torches near, the tuning file ----

    private io.github.mojolowjo.entropybot.threat.ThreatFacts threatMemo;
    private long threatAt = -1;

    /** The danger desire's facts (DangerMoves.facts), at most once a second. Never throws (calm facts, logged there). */
    private io.github.mojolowjo.entropybot.threat.ThreatFacts threatFacts() {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        if (threatMemo != null && now - threatAt < Tuning.i("aaRuntime.threatMemoMs")) return threatMemo;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return io.github.mojolowjo.entropybot.threat.ThreatFacts.CALM;
        threatAt = now;
        threatMemo = Core.INSTANCE.reflexes.moves.facts(mc, mc.player, bb.in.basePos, null, Core.INSTANCE.reflexes.recentlyHurt());
        return threatMemo;
    }

    /** The surface's y at x z (leaves skipped, Jobs.surfaceNoLeaves), MIN_VALUE when the chunk is not loaded. */
    private static int surfaceY(int x, int z) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return Integer.MIN_VALUE;
        return Jobs.surfaceNoLeaves(mc.level, x, z);       // 0.39.z76 surface: the client heightmaps; not loaded / no data: MIN_VALUE (SurfaceHeight.NOT_KNOWN)
    }

    private int torchMemo;
    private long torchAt = -1;

    /** Torches (and lanterns) within 16 across and 4 up or down, counted every 5 s. */
    private int torchesNear(net.minecraft.world.level.Level lv, net.minecraft.core.BlockPos at) {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        if (torchAt >= 0 && now - torchAt < Tuning.i("aaRuntime.torchMemoMs")) return torchMemo;
        torchAt = now;
        int n = 0;
        net.minecraft.core.BlockPos.MutableBlockPos m = new net.minecraft.core.BlockPos.MutableBlockPos();
        for (int dx = -Tuning.i("aaRuntime.torchR"); dx <= Tuning.i("aaRuntime.torchR"); dx++)
            for (int dz = -Tuning.i("aaRuntime.torchR"); dz <= Tuning.i("aaRuntime.torchR"); dz++)
                for (int dy = -Tuning.i("aaRuntime.torchDy"); dy <= Tuning.i("aaRuntime.torchDy"); dy++) {
                    m.set(at.getX() + dx, at.getY() + dy, at.getZ() + dz);
                    if (!lv.isLoaded(m)) continue;
                    var st = lv.getBlockState(m);
                    if (st.isAir() || st.getLightEmission() < Tuning.i("aaRuntime.torchLight")) continue;
                    String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
                    if (id.contains("torch") || id.contains("lantern")) n++;
                }
        torchMemo = n;
        return n;
    }

    private static Path tuningFile() {
        try {
            return Core.INSTANCE.files() == null || Core.INSTANCE.files().worldRoot() == null ? null : Core.INSTANCE.files().worldRoot().resolve("aa-tuning.json");
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Loads the world's aa-tuning.json (absent: the defaults); errors are logged and the defaults kept for those. */
    /** 0.38.b9: why the world's tuning file could not be read or written (aa status), null = fine. */
    private String tuningProblem;

    private void loadTuning() {
        Path f = tuningFile();
        tuningProblem = null;
        Map<String, Double> m = new java.util.LinkedHashMap<>();
        if (f != null && java.nio.file.Files.exists(f)) {
            try {
                JsonObject o = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(f)).getAsJsonObject();
                for (var e : o.entrySet()) {
                    try { m.put(e.getKey(), e.getValue().getAsDouble()); } catch (RuntimeException x) { m.put(e.getKey(), Double.NaN); }
                }
            } catch (Exception e) {
                tuningProblem = "aa-tuning.json unreadable (" + e.getMessage() + ") - defaults used; fix or delete it";
                LOG.warn("[entropybot] aa: tuning file {} unreadable ({}) - defaults used", f, e.toString());
            }
        }
        java.util.List<String> errors = io.github.mojolowjo.entropybot.aa.brain.Tuning.load(m);
        if (!errors.isEmpty()) {
            tuningProblem = "aa-tuning.json: " + String.join("; ", errors) + " - defaults used for those";
            LOG.warn("[entropybot] aa: tuning: {} - defaults used for those", String.join("; ", errors));
        }
        else if (!m.isEmpty()) LOG.info("[entropybot] aa: tuning loaded ({} tuned)", m.size());
    }

    /** Writes the tuned values; null = saved, else why not (logged). */
    private static String saveTuning() {
        Path f = tuningFile();
        if (f == null) {
            LOG.warn("[entropybot] aa: tuning not saved: no world folder");
            return "no world folder";
        }
        try {
            JsonObject o = new JsonObject();
            io.github.mojolowjo.entropybot.aa.brain.Tuning.changed().forEach(o::addProperty);
            java.nio.file.Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling("aa-tuning.json.tmp");
            java.nio.file.Files.writeString(tmp, new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(o));
            java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            LOG.warn("[entropybot] aa: tuning write: {}", e.toString());
            return "the write failed: " + e.getMessage();
        }
        return null;
    }

    /** aa status: the tuning file's problem, or "". */
    String tuningLine() { return tuningProblem == null ? "" : "\n!! tuning: " + tuningProblem; }

    /** aa tune [name value]: lists the tuning, or sets one for this world and saves it. */
    String tune(String[] w) {
        if (w.length == 0) return "tuning: " + io.github.mojolowjo.entropybot.aa.brain.Tuning.names().size() + " numbers in groups (aa tune <group> lists one group, aa tune <name> lists one, aa tune <name> <n> sets one; saved per world in aa-tuning.json):\n"
                + String.join("\n", io.github.mojolowjo.entropybot.aa.brain.Tuning.groups()) + tuningLine();
        if (w.length == 1) {
            List<String> l = io.github.mojolowjo.entropybot.aa.brain.Tuning.lines(w[0]);
            return l.isEmpty() ? "error: no tuning group or name \"" + w[0] + "\" - aa tune lists the groups" : String.join("\n", l) + tuningLine();
        }
        if (w.length != 2) return "usage: aa tune [<group> | <name> [<n>]]";
        double v;
        try { v = Double.parseDouble(w[1]); } catch (NumberFormatException e) { return "error: " + w[1] + " is not a number"; }
        String r = io.github.mojolowjo.entropybot.aa.brain.Tuning.set(w[0], v);
        if (r.startsWith("ok")) {
            String why = saveTuning();
            LOG.info("[entropybot] aa: {}", r);
            return why == null ? r + " (saved for this world)" : r + " - NOT saved: " + why + " (it holds until the game closes or another world loads)";
        }
        return r;
    }

    private static double litShare(net.minecraft.world.level.Level lv, net.minecraft.core.BlockPos at) {
        int[] l = new int[81];
        int i = 0;
        for (int dx = -Tuning.i("aaRuntime.torchR"); dx <= Tuning.i("aaRuntime.torchR"); dx += Tuning.i("aaRuntime.lightStep"))
            for (int dz = -Tuning.i("aaRuntime.torchR"); dz <= Tuning.i("aaRuntime.torchR"); dz += Tuning.i("aaRuntime.lightStep"))
                l[i++] = lv.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, at.offset(dx, 0, dz));
        return io.github.mojolowjo.entropybot.aa.brain.Costs.litShare(l);
    }

    /**
     * AA_ROUND3 1 finding 3: every stair heading's cells ({@code dig stairs up <dir> n}, n = levels, at most StairPlan.MAX)
     * read and checked against the policy (the dig refuses a keep-out / no-break box: the first such cell is kept).
     */
    private static List<io.github.mojolowjo.entropybot.aa.WayUp.Heading> headings(net.minecraft.world.level.Level lv, int[] me, int levels) {
        List<io.github.mojolowjo.entropybot.aa.WayUp.Heading> out = new java.util.ArrayList<>();
        int n = Math.min(Math.max(1, levels), StairPlan.maxV());
        for (String d : io.github.mojolowjo.entropybot.aa.WayUp.DIRS) {
            int[] u = io.github.mojolowjo.entropybot.aa.WayUp.dir(d);
            List<io.github.mojolowjo.entropybot.aa.Replan.Cell> cells = new java.util.ArrayList<>();
            int[] refused = null;
            for (int[] c : io.github.mojolowjo.entropybot.aa.WayUp.stairCells(me[0], me[1], me[2], u[0], u[1], n)) {
                if (refused == null && !Clearing.boxAllowed(io.github.mojolowjo.entropybot.clear.ClearBox.of(c[0], c[1], c[2], c[0], c[1], c[2]))) refused = c;
                cells.add(cellAt(lv, c[0], c[1], c[2]));
            }
            out.add(new io.github.mojolowjo.entropybot.aa.WayUp.Heading(d, n, cells, refused));
        }
        return out;
    }

    private static boolean openCell(net.minecraft.world.level.Level lv, int x, int y, int z) {
        net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(x, y, z);
        if (!lv.isLoaded(q)) return false;
        var st = lv.getBlockState(q);
        return st.getCollisionShape(lv, q).isEmpty() && st.getFluidState().isEmpty();
    }

    /** Out of the ground and out of any hole (the under-ground rule and the hole scan both say so). */
    private static boolean outNow(net.minecraft.world.level.Level lv, int[] me) {
        return Jobs.belowSurface(lv, me[0], me[1], me[2]) == 0;     // EH review (rule 23): out = on the surface, the one reader
    }

    private void clearEscape() {
        escapePending = false;
        escapeWay = null;
        escapeFail = null;
        escapeJob = null;
        escapeOpt = null;
        returnDone = null;
        escapeResumeSteps = null;
    }

    /**
     * Runner ownership (review 2): the way up's typed steps have ended and are still the run in the runner: its end is read
     * (the task goes on, the next way up, or fails). False: no way up runs on the runner, it still runs, or the run in the
     * runner is another's (never read as the way up's end).
     */
    private boolean wayUpEndRead() {
        if (!"climb".equals(escapeWay) || c.stepRun.running() || !runner.taskHolds()) return false;
        var st = c.stepRun.steps;
        boolean done = st.phase() == io.github.mojolowjo.entropybot.aa.moves.Steps.Phase.DONE;
        String msg = st.why();
        st.clear();
        wayUpEnded(done, msg);
        return true;
    }

    /** 0.36.a6: starts the pending escape once the stuck walk has settled; a pillar job's end -> go on, or climb. */
    private void escapeTick(LocalPlayer p, Minecraft mc) {
        if (current < 0) {
            if (escapePending || escapeWay != null) clearEscape();
            return;
        }
        if ("climb".equals(escapeWay)) {                 // rm-execution2: the way up runs on typed steps
            wayUpEndRead();
            return;
        }
        if (escapePending) {
            if (c.chains.running() || c.jobs.running() || c.stepRun.running()) return;
            escapePending = false;
            if ("return".equals(escapeWay)) {
                escapeWay = null;
                startReturn(p, mc);
            } else if ("resume".equals(escapeWay)) {
                escapeWay = null;
                escapeResumeNow("climbed out");
            } else startEscape(p, mc, false);
        } else if ("pillar".equals(escapeWay) && !(c.jobs.running() && c.jobs.job == escapeJob) && !PaperPlan.owned()) {
            escapeWay = null;
            escapeJob = null;
            int[] me = Jobs.here(p);
            if (outNow(mc.level, me)) escapeResumeNow("pillared up");
            else {
                LOG.info("[entropybot] aa: the pillar ended still in the hole at {} - the next way up", Jobs.fmt(me));
                if (escapeOpt != null) wayMem.failed(escapeOpt.memoryKey(), "ended still in the hole", bb.clock.now());
                startEscape(p, mc, true);
            }
        }
    }

    private void startEscape(LocalPlayer p, Minecraft mc, boolean noPillar) {
        try {
            int[] me = Jobs.here(p);
            net.minecraft.world.level.Level lv = mc.level;
            boolean hole = Jobs.rockOverHead(lv, me[0], me[1], me[2]) == 0;     // aa372 gap: open to the sky (no rock over the head), but at the bottom of a hole
            var f = surfaceFacts();
            if (f == null || f.depth() <= 0) { escapeResumeNow("already out"); return; }
            if (noPillar) f = new io.github.mojolowjo.entropybot.aa.RungOptions.SurfaceFacts(f.depth(), f.me(), false, f.throwaway(), false, f.pickaxe(),
                    f.sky(), f.skyDist(), false, f.kit(), null, f.headings());
            else f = new io.github.mojolowjo.entropybot.aa.RungOptions.SurfaceFacts(f.depth(), f.me(), f.shaftOpen(), f.throwaway(), f.placeAllowed(), f.pickaxe(),
                    f.sky(), f.skyDist(), false, f.kit(), f.column(), f.headings());
            // AA_ROUND3 1: the one way-up set, priced; a failed way is held in Failures under "wayup/<id>"
            wayMem.bind(tree.brain.failures, WAYUP);

            io.github.mojolowjo.entropybot.cave.MineRules.bind(tree.brain.failures);          // rm-mining: a failed per-ore cell holds in aa why
            var ch = io.github.mojolowjo.entropybot.aa.AaEscape.chooseAll(f, wayMem, bb.clock.now());
            var o = ch.best();
            LOG.info("[entropybot] aa: stuck {} at {} ({} {} up): wayup: {} - {}", hole ? "in a hole" : "under ground", Jobs.fmt(me), hole ? "the way out" : "surface", f.depth(),
                    o == null ? "wait" : o.id(), ch.why());
            escapeOpt = o;
            if (o == null) { escapeFailNow("no way up: " + ch.why()); return; }
            if ("pillar".equals(o.id()) || "tunnel".equals(o.id())) {
                int[] e = {me[0], me[1] + f.depth(), me[2]};
                String r = "pillar".equals(o.id()) ? PaperPlan.INSTANCE.pillar(c, e, c.owner()) : PaperPlan.INSTANCE.tunnelUp(c, e, c.owner());
                if (r != null && !r.startsWith("error") && !r.startsWith("busy") && c.jobs.running()) {
                    escapeWay = "pillar";
                    escapeJob = c.jobs.job;
                } else {
                    LOG.info("[entropybot] aa: the {} did not start ({}) - the next way up", o.id(), r);
                    wayMem.failed(o.memoryKey(), "did not start: " + r, bb.clock.now());
                    startEscape(p, mc, true);
                }
                return;
            }
            // rm-execution2: the way up's typed steps (stairs, the climb, a walk) on the one step machine
            String cr = c.stepRun.start(WAYUP + " " + o.memoryKey(), o.steps(), "wayup " + o.id());
            // runner ownership: the task's own way up (RunnerOwner.took: a busy runner took nothing)
            if (io.github.mojolowjo.entropybot.aa.core.RunnerOwner.took(cr)) runner.taskStarts(io.github.mojolowjo.entropybot.aa.core.RunnerOwner.named("wayup " + o.id(), cr));
            if (cr == null) escapeWay = "climb";
            else {
                wayMem.failed(o.memoryKey(), "did not start: " + cr, bb.clock.now());
                escapeFailNow("the way up (" + o.id() + ") did not start: " + cr);
            }
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: escape failed: {}", e.toString());
            escapeFailNow("escape error: " + e);
        }
    }

    /** Out: the task goes on with the step that ended stuck (same task, no failure, no cooldown). */
    private void escapeResumeNow(String how) {
        List<io.github.mojolowjo.entropybot.aa.moves.Step> resumeSteps = escapeResumeSteps;
        escapeResumeSteps = null;
        String fail = escapeFail;
        String back = returnDone;
        returnDone = null;
        if (back != null) {                  // aa-replan: the way back after the ore step is over
            if (runningOpt != null) stepOffset = runningOpt.ret().afterStep() + 1;
            if (resumeSteps == null) {
                escapeFail = null;
                lastEnd = back + " (back: " + how + ")";
                LOG.info("[entropybot] aa: back up ({}) - the task is done", how);
                return;
            }
        }
        if (resumeSteps != null) {             // rm-execution: the typed task goes on with its steps
            String tr = runTyped(typedKey, resumeSteps, "resume");
            if (tr == null) {
                escapeFail = null;
                LOG.info("[entropybot] aa: out from under ground ({}) - going on with: {}", how, io.github.mojolowjo.entropybot.aa.moves.Step.label(resumeSteps));
            } else {
                escapeFail = fail;
                escapeFailNow("out (" + how + "), but the task did not go on: " + tr);
            }
            return;
        }
        escapeFail = fail;
        escapeFailNow("out (" + how + "), but no step was left to go on with");
    }

    /** No way out worked: the task fails with the stuck walk's end and why. */
    private void escapeFailNow(String why) {
        String fail = escapeFail;
        clearEscape();
        lastEnd = (fail == null ? "error: stuck under ground" : fail) + " (getting out: " + why + ")";
        LOG.info("[entropybot] aa: no way out from under ground: {}", why);
    }

    /**
     * aa-trees: the trees the bot has SEEN (sense/Sightings kind TREE) as wood options facts: distance, and a deny reason
     * (the policy's keep-out / no-break, a protected build near; a tree that failed is held by its option's key). A seen tree whose chunk is
     * loaded and whose lowest log is gone is exhausted here. Null when nothing can be read; never throws.
     */
    io.github.mojolowjo.entropybot.aa.WoodOptions.WoodFacts woodFacts() {
        try {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer p = mc.player;
            var sg = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.sightings();
            if (p == null || mc.level == null || sg == null) return null;
            String gdim = io.github.mojolowjo.entropybot.guard.Guard.dimOf(mc.level), adim = Storage.dim();
            var prot = io.github.mojolowjo.entropybot.cave.MineRules.policyBoxes(io.github.mojolowjo.entropybot.cave.MineRules.parsePolicy(c.policyJson()), "protect", PolicyCommands.DEFAULT_DIM);
            int[] me = Jobs.here(p);
            long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();     // the tree records' other stamps are the game clock's (SightingsRuntime)
            List<io.github.mojolowjo.entropybot.aa.WoodOptions.Tree> out = new ArrayList<>();
            for (var r : sg.treesNear(gdim, me[0], me[2], io.github.mojolowjo.entropybot.aa.WoodOptions.farMax())) {
                net.minecraft.core.BlockPos q = new net.minecraft.core.BlockPos(r.x(), r.y(), r.z());
                if (mc.level.isLoaded(q) && !mc.level.getBlockState(q).is(net.minecraft.tags.BlockTags.LOGS)) {
                    sg.exhaustTree(gdim, r.x(), r.z(), now);
                    continue;
                }
                String deny = !c.workAllowed(adim, r.x(), r.y(), r.z()) ? c.policy.blockedText(adim, r.x(), r.z())
                        : io.github.mojolowjo.entropybot.cave.MineRules.protectNear(prot, adim, r.x(), r.y(), r.z(), io.github.mojolowjo.entropybot.cave.MineRules.protectMargin()) != null ? "a protected build is near" : null;
                out.add(new io.github.mojolowjo.entropybot.aa.WoodOptions.Tree(r.x(), r.y(), r.z(), Math.hypot(r.x() - me[0], r.z() - me[2]), deny,
                        io.github.mojolowjo.entropybot.sense.Sightings.treeWood(r)));      // FV fix: the wood seen with it
            }
            return new io.github.mojolowjo.entropybot.aa.WoodOptions.WoodFacts(0, out);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: wood facts: {}", e.toString());
            return null;
        }
    }

    // ---- status, files ----

    /** "AA: slot>needs>...RUNNING 34s by needs | danger: calm | last switch 2m ago: done TOOLS" (AA_PLAN 6). */
    public String statusLine() {
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        if (io.github.mojolowjo.entropybot.screen.DriveRuntime.INSTANCE.on()) return "AA: off - owner drives (config screen: I drive off, then aa on)";     // 0.39.z24
        if (!on()) return "AA: off" + (offReason != null ? " (" + offReason + ")" : "");
        StringBuilder b = new StringBuilder("AA: ").append(io.github.mojolowjo.entropybot.aa.brain.Only.modeText()).append(" | ");     // orders-tier: the mode first
        if (now < heldUntil) b.append("held ").append((heldUntil - now + 59_999) / 60_000).append(" min after a stop");  // structural: round up to whole minutes
        else b.append(tree.driver()).append('>').append(bb.taskText(now));
        b.append(" | danger: ").append(tree.dangerWhy());
        if (conserving) b.append(" | conserving hunger");
        b.append(" | last switch ").append(tracer.lastSwitchText(now));
        return b.toString();
    }

    /** The short part for status/the HUD, or null when off. */
    String statusPart() {
        if (!on()) return null;
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        return now < heldUntil ? "aa held" : "aa " + tree.driver() + (bb.task() != null ? " " + bb.task().spec().chain() : "");
    }

    String counts() {
        Tracer.Counts k = tracer.counts;
        return "switches " + k.switches + " (pointless " + k.pointless + "), preempts " + k.preempts + ", fails " + k.fails + ", lost " + k.lost
                + ", ticks " + k.ticks + ", last tick " + k.tickUs + " us, errors " + errors + (lastError != null ? " (last: " + lastError + ")" : "")
                + (writeErrors > 0 ? ", file write errors " + writeErrors : "")
                + ", owner requests " + bb.requests().size() + " waiting"
                + ", " + io.github.mojolowjo.entropybot.aa.door.Door.text()     // AA_CLEANUP 2: the one door
                + ", " + restoreLine() + ", " + io.github.mojolowjo.entropybot.aa.brain.GameClock.line();     // test tooling: the clock line (clock: ...)
    }

    /** AA_STEP2 3: "restore pending: N blocks" (running now / waiting in the ledger). */
    private String restoreLine() {
        if (!io.github.mojolowjo.entropybot.restore.RestoreRules.putBackOn()) return "put-back off (restore.putBack 0)";   // 0.39.z75
        int n;
        try {
            n = RestoreLive.INSTANCE.pendingCount();
        } catch (RuntimeException e) {
            return "restore pending: ? (" + e + ")";
        }
        return "restore pending: " + n + (n == 1 ? " block" : " blocks") + (restoreInSlot() ? " (putting back now, AA's own: any desire halts it)" : "");
    }

    /** AA_STEP2 3: the job in the slot is only putting back blocks (a job's end restore or a restore job). */
    private boolean restoreInSlot() {
        return c.jobs.running() && c.jobs.job.restoreRun != null;
    }

    /** The ladder's reasons this tick ("needs.tools: TOOLS met; needs.torches: TORCHES planning ..."). */
    String ladderLine() {
        StringBuilder b = new StringBuilder();
        for (var r : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) {
            if (b.length() > 0) b.append("; ");
            b.append(r.id.substring(6)).append(": ").append(r.last() == null ? "not checked" : r.last() == Status.FAILURE ? r.reason() : r.last().name());
        }
        return b.toString();
    }

    // ---- BRAIN_PLAN B2: the recipe tech tree, what is had, measured costs ----

    private int treeRecipes = -1;
    private long treeCheckedAt = -Tuning.i("aaRuntime.treeEveryMs"), statsSavedAt, haveAt = -Tuning.i("aaRuntime.haveEveryMs");
    private boolean statsLoaded;
    private String treeError;

    /**
     * Once a minute: the tech tree from the client's RecipeManager (rebuilt when the recipe count changes; 2.8), the
     * set of items had (bag + known table/furnace), the stats file loaded once and saved when changed (2.9). Never
     * throws; a failure is logged once and shown by aa stats.
     */
    /** AA_ROUND4 B3: the world folder the tuning was loaded for (a new world loads its own). */
    private Path tuningFor;

    /** job-tick2: the item data build's key: the world (its identity) and its recipe count. */
    private record ItemDataKey(int level, int recipes) {}

    /** job-tick2: the built item data, immutable once handed over: the tech tree and the item worth source. */
    private record ItemData(io.github.mojolowjo.entropybot.aa.brain.TechTree tree, int recipes, ItemWorthSource src, RuntimeException srcError) {}

    /** job-tick2: the item data thread (one daemon thread; the planner's worker keeps to the trips). */
    private final io.github.mojolowjo.entropybot.aa.core.OffThreadBuild<ItemData> itemData =
            new io.github.mojolowjo.entropybot.aa.core.OffThreadBuild<>(io.github.mojolowjo.entropybot.aa.core.OffThreadBuild.daemon("entropybot-itemdata"));

    /**
     * job-tick2, on the item data thread: the tech tree from the recipes and the item worth source from the level's data.
     * Loader note: it reads the recipe manager, the registries and the tags, which do not change while a world's data stands
     * (a new recipe set is a new key; a result for an old key is dropped); it never reads blocks of the world or the player.
     */
    private static ItemData buildItemData(net.minecraft.world.level.Level level, List<? extends net.minecraft.world.item.crafting.RecipeHolder<?>> all) {
        List<io.github.mojolowjo.entropybot.aa.brain.TechTree.Recipe> rs = new ArrayList<>();
        for (var h : all) {
            var r = h.value();
            var out = r.getResultItem(level.registryAccess());
            if (out == null || out.isEmpty()) continue;
            List<java.util.Set<String>> slots = new ArrayList<>();
            for (var ing : r.getIngredients()) {
                java.util.Set<String> s = new java.util.HashSet<>();
                for (var st : ing.getItems()) s.add(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
                if (!s.isEmpty()) slots.add(s);
            }
            rs.add(new io.github.mojolowjo.entropybot.aa.brain.TechTree.Recipe(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(out.getItem()).toString(), slots));
        }
        var t = new io.github.mojolowjo.entropybot.aa.brain.TechTree(rs);
        try {       // AA_ROUND4 C: the item data the worth is derived from (rebuilt with the recipes)
            return new ItemData(t, all.size(), ItemWorthSource.read(level), null);
        } catch (RuntimeException e) {
            return new ItemData(t, all.size(), null, e);
        }
    }

    /** job-tick2, on the client tick: the finished build handed over in one swap (the loot book joined here, on its thread). */
    private void publishItemData(io.github.mojolowjo.entropybot.aa.core.OffThreadBuild.Done<ItemData> d) {
        if (d == null) return;
        if (d.error() != null) {
            treeRecipes = ((ItemDataKey) d.key()).recipes();      // said once; built again when the recipes change
            treeError = d.error().toString();
            LOG.warn("[entropybot] aa: tech tree could not be built off the client tick: {}", treeError);
            return;
        }
        ItemData v = d.value();
        bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.TECH_FACT, v.tree());
        treeRecipes = v.recipes();
        if (v.src() != null) {
            var src = v.src();
            var book = currentLootBook();
            if (book != null && book.ready()) src.loot(book, lootReader.fishPool());
            itemWorthSrc = src;
            io.github.mojolowjo.entropybot.aa.brain.ItemWorth.use(src);
            LOG.info("[entropybot] aa: item worth from data: {} items with facts, {} with recipes, {} unreadable", src.itemsWithFacts(), src.itemsWithRecipes(), src.failed);
        } else {
            LOG.warn("[entropybot] aa: item worth data not read - the tables stay in use: {}", String.valueOf(v.srcError()));
        }
        io.github.mojolowjo.entropybot.aa.brain.MiningTiers.use(null);      // re-read with the recipes
        miningTiersWarned = false;
        treeError = null;
        LOG.info("[entropybot] aa: tech tree from {} recipes ({} usable), built off the client tick in {} ms", v.recipes(), v.tree().size(), d.nanos() / 1_000_000);     // structural: ns per ms
        // tiers-now (runs JBM-T1, JBN-T1: "tech tree from 1290 recipes" 22:31:47, "mining tiers from data" 22:32:46): the
        // tiers were dropped above and read again only at the next tree check, aaRuntime.treeEveryMs (a minute) later; for
        // that minute every dig said "no mining data loaded yet", an order given then stood at spawn and its stand's 30 s
        // stopped it. Read them again now, as the loot book's landing does (worldFacts, 0.39.z75 metric fix B)
        loadMiningTiers();
    }

    /**
     * job-tick2 (rule 22): true while the first item data build of this world is not in (no tech tree yet): the tick says
     * so once when an order waits on it and stands.
     */
    private boolean itemDataPending(long now) {
        if (bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.TECH_FACT) != null || !itemData.building()) return false;
        if (bb.task() != null || bb.in.otherJob != null) {
            String l = itemData.buildingLine(System.currentTimeMillis());   // wall clock: how long a background build took (real compute)
            if (l != null) LOG.info("[entropybot] {}", l);
        }
        return true;
    }

    private void brainFacts(Minecraft mc, long now) {
        Path tf = tuningFile();
        if (tf != null && !tf.equals(tuningFor)) {
            // worlds run 1 (cloud tester 2, 2026-11-22: "boxed in at 6 68 -22 held here as a world fact" in seeds w073 AND
            // w075, two worlds made one after the other in one game): the place facts are cells of ONE world. Another world
            // (its folder differs from the one before) starts with none - the world facts and the station holds; the first
            // world of a session has none to drop. Said in the log (rule 7).
            if (tuningFor != null) {
                int n = io.github.mojolowjo.entropybot.aa.brain.WorldFacts.of(bb).size();
                bb.fact(io.github.mojolowjo.entropybot.aa.brain.WorldFacts.FACT, null);
                io.github.mojolowjo.entropybot.aa.brain.StationHolds.INSTANCE.reset();
                LOG.info("[entropybot] aa: another world ({}): {} world facts and the station holds of the world before are dropped", tf.getParent() == null ? tf : tf.getParent().getFileName(), n);
            }
            tuningFor = tf;
            loadTuning();
        }
        if (!statsLoaded && statsFile() != null) {      // review: only once the files are known
            statsLoaded = true;
            loadStats();
            loadPersonality();
        }
        io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.lap("brainFacts.load");      // job-tick (run JAU t=427: brainFacts 280 ms): the tuning/stats files' share
        // review: the bag set at most every 10 s (the tech tree's caches are per bag; mining changes it all the time)
        if (now - haveAt >= Tuning.i("aaRuntime.haveEveryMs")) {
            haveAt = now;
            java.util.Set<String> have = new java.util.HashSet<>();
            if (sensed != null && sensed.feas != null) for (var e : sensed.feas.bag.entrySet()) if (e.getValue() > 0) have.add(e.getKey());
            if (bb.in.tableKnown) have.add("crafting_table");
            if (bb.in.furnaceKnown) have.add("furnace");
            if (!have.equals(bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.HAVE_FACT))) bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.HAVE_FACT, java.util.Set.copyOf(have));
        }
        // job-tick2 (runs JAU / JAV: 280 ms of the first aa tick): the tech tree and the item worth are built on the item data
        // thread when the world's recipes arrive (their count is read every tick, a cheap size), published here in one swap
        try {
            var rm = mc.level.getRecipeManager();
            var all = rm.getRecipes();
            ItemDataKey key = new ItemDataKey(System.identityHashCode(mc.level), all.size());
            io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.lap("brainFacts.recipeCount");
            publishItemData(itemData.poll(key));
            io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.lap("brainFacts.swapIn");     // job-tick3: the swap-in apart (run JAX t=447: 19.4 ms)
            if (all.size() != treeRecipes && !itemData.building(key)) {      // job-tick3: no recipe list copy per tick while it builds
                var level = mc.level;
                var holders = List.copyOf(all);
                if (itemData.start(key, () -> buildItemData(level, holders), System.currentTimeMillis()))   // wall clock: pairs with buildingLine (real compute)
                    LOG.info("[entropybot] item data: the tech tree and item worth are being built off the client tick ({} recipes)", holders.size());
            }
        } catch (RuntimeException e) {
            if (treeError == null) LOG.warn("[entropybot] aa: tech tree: {}", e.toString());
            treeError = e.toString();
        }
        io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.lap("brainFacts.recipes");      // job-tick: now the count, the start and the swap only
        long wall = System.currentTimeMillis();        // wall clock: file read and write cadences, not game play
        if (wall - treeCheckedAt >= Tuning.i("aaRuntime.treeEveryMs")) {
            treeCheckedAt = wall;
            loadMiningTiers();
            io.github.mojolowjo.entropybot.aa.core.TickLaps.AA.lap("brainFacts.tiers");
        }
        Path f = statsFile();
        if (f != null && wall - statsSavedAt >= Tuning.i("aaRuntime.statsSaveMs") && tree.brain.stats.takeDirty()) {
            statsSavedAt = wall;
            String json = tree.brain.stats.toJson();
            WRITER.submit(() -> {
                try {
                    Files.createDirectories(f.getParent());
                    Path tmp = f.resolveSibling("aa-stats.json.tmp");
                    Files.writeString(tmp, json, StandardCharsets.UTF_8);
                    Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) {
                    LOG.warn("[entropybot] aa: stats write: {}", e.toString());
                }
            });
        }
    }

    /** entropybot/aa-stats.json (all worlds: measured costs carry over to a fresh test world). */
    private static Path statsFile() {
        return Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root().resolve("aa-stats.json");
    }

    private void loadStats() {
        Path f = statsFile();
        if (f == null || !Files.exists(f)) return;
        try {
            var o = com.google.gson.JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (var e : o.entrySet()) {
                var s = e.getValue().getAsJsonObject();
                if (e.getKey().startsWith(io.github.mojolowjo.entropybot.aa.brain.BrainStats.DRAIN_PREFIX)) {      // aa-food
                    if (s.has("perMin")) tree.brain.stats.putDrain(e.getKey().substring(io.github.mojolowjo.entropybot.aa.brain.BrainStats.DRAIN_PREFIX.length()),
                            s.get("n").getAsInt(), s.get("perMin").getAsDouble());
                    continue;
                }
                tree.brain.stats.put(e.getKey(), s.get("n").getAsInt(), s.get("ok").getAsInt(), s.get("avgS").getAsDouble());
            }
            LOG.info("[entropybot] aa: measured costs loaded for {} desires", o.size());
        } catch (Exception e) {
            LOG.warn("[entropybot] aa: {} unreadable, hand costs used: {}", f, e.toString());
            treeError = "stats file unreadable: " + e;
        }
    }

    // ---- B3 (BRAIN_PLAN 2.4): the personality file ----

    private static Path personalityFile() {
        return Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root().resolve("aa-personality.json");
    }

    /** Loads entropybot/aa-personality.json (written with the defaults when missing); errors: defaults, said in aa status. */
    private void loadPersonality() {
        Path f = personalityFile();
        io.github.mojolowjo.entropybot.aa.brain.Personality p;
        if (f == null || !Files.exists(f)) {
            p = new io.github.mojolowjo.entropybot.aa.brain.Personality();
            savePersonality(p);
        } else {
            try {
                var o = com.google.gson.JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                for (var e : o.entrySet()) {
                    var v = e.getValue();
                    m.put(e.getKey(), v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber() ? (Object) v.getAsDouble() : v.toString());
                }
                p = io.github.mojolowjo.entropybot.aa.brain.Personality.of(m);
                // 0.39.z42: a retired key ("tools") is dropped and the file written again without it, said once here
                if (!p.retired.isEmpty()) {
                    LOG.info("[entropybot] aa: personality: dropped retired key(s): {}", String.join("; ", p.retired));
                    if (p.errors.isEmpty()) savePersonality(p);
                }
            } catch (Exception e) {
                p = new io.github.mojolowjo.entropybot.aa.brain.Personality();
                p.errors.add(f.getFileName() + " unreadable: " + e.getMessage());
            }
        }
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.Personality.FACT, p);
        if (p.errors.isEmpty()) LOG.info("[entropybot] aa: personality loaded ({})", String.join(", ", p.lines().subList(0, 3)).replaceAll(" - [^,]*", ""));
        else LOG.warn("[entropybot] aa: personality: {} - defaults used for those", String.join("; ", p.errors));
    }

    private static void savePersonality(io.github.mojolowjo.entropybot.aa.brain.Personality p) {
        Path f = personalityFile();
        if (f == null) return;
        String json = p.toJson();
        WRITER.submit(() -> {
            try {
                Files.createDirectories(f.getParent());
                Path tmp = f.resolveSibling("aa-personality.json.tmp");
                Files.writeString(tmp, json, StandardCharsets.UTF_8);
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                LOG.warn("[entropybot] aa: personality write: {}", e.toString());
            }
        });
    }

    /** aa like [key value]: lists the personality, or sets one value and saves the file. */
    String like(String arg) {
        var p = io.github.mojolowjo.entropybot.aa.brain.Personality.of(bb);
        if (bb.fact(io.github.mojolowjo.entropybot.aa.brain.Personality.FACT) == null) {      // not loaded yet: a fresh one
            p = new io.github.mojolowjo.entropybot.aa.brain.Personality();
            bb.fact(io.github.mojolowjo.entropybot.aa.brain.Personality.FACT, p);
        }
        String[] w = arg.isBlank() ? new String[0] : arg.trim().split("\\s+");
        if (w.length == 0) return "personality (aa like <key> <n>; entropybot/aa-personality.json):\n" + String.join("\n", p.lines())
                + (p.errors.isEmpty() ? "" : "\n!! " + String.join("; ", p.errors) + " (defaults used)");
        if (w.length != 2) return "usage: aa like | aa like <key> <number>";
        double v;
        try {
            v = Double.parseDouble(w[1]);
        } catch (NumberFormatException e) {
            return "error: \"" + w[1] + "\" is not a number";
        }
        if (!p.errors.isEmpty()) return "error: the personality file has errors (" + String.join("; ", p.errors) + ") - fix entropybot/aa-personality.json first; saving now would reset those entries";
        String err = p.set(w[0], v);
        if (err != null) return "error: " + err;
        savePersonality(p);
        return "ok: " + w[0] + " " + io.github.mojolowjo.entropybot.aa.brain.Personality.fmt(v) + " (saved)";
    }

    // ---- B4 (BRAIN_PLAN 2.5): aa want / drop / goals ----

    private io.github.mojolowjo.entropybot.aa.brain.Thing.Catalog catalog;
    private String catalogWorld;

    /** The registries for the resolver, read once per world: ids, names (client language), pickaxe tiers, worldgen. */
    /**
     * Judgment step 5: the tool helper, a small planner order for one more of the bag's best pickaxe (its item, by the
     * game's pickaxes tag and its speed on stone); it serves the order under it and leaves when done. Null: no pickaxe in
     * the bag, the name does not resolve to one item, or the owner already ordered that item.
     */
    private io.github.mojolowjo.entropybot.aa.brain.Desire newPickaxeHelper(io.github.mojolowjo.entropybot.aa.core.Blackboard b, String why) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return null;
        net.minecraft.world.item.ItemStack best = null;
        float speed = -1;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            var st = p.getInventory().getItem(i);
            if (st.isEmpty() || !st.is(net.minecraft.tags.ItemTags.PICKAXES)) continue;
            float sp = st.getDestroySpeed(net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
            if (sp > speed) { speed = sp; best = st; }
        }
        if (best == null) return null;
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(best.getItem()).toString();
        var r = io.github.mojolowjo.entropybot.aa.brain.Thing.resolve(id, catalog(mc));
        if (r.err() != null || r.group() || r.ids().size() != 1) {
            LOG.info("[entropybot] aa: new pickaxe helper: {} does not resolve to one item ({})", id, r.err());
            return null;
        }
        if (io.github.mojolowjo.entropybot.aa.brain.Goals.find(b, r.key()) != null) return null;
        int have = 0;
        for (String k : r.counts()) have += b.in.bag.getOrDefault(k, 0);
        var g = io.github.mojolowjo.entropybot.aa.brain.Goals.add(b, r, have + 1, 0, io.github.mojolowjo.entropybot.aa.brain.GameClock.ms());
        g.helper = true;                              // review: not the owner's order (no "got" line, not kept as finished)
        LOG.info("[entropybot] aa: new pickaxe helper: {} (hold {}): {}", r.key(), have + 1, why);
        return io.github.mojolowjo.entropybot.aa.AaDesires.ownerGoal(g);
    }

    private io.github.mojolowjo.entropybot.aa.brain.Thing.Catalog catalog(Minecraft mc) {
        String world = Core.INSTANCE.files() == null ? "" : Core.INSTANCE.files().worldRoot().toString();
        if (catalog != null && world.equals(catalogWorld)) {
            if (lootFailed) startLoot(mc);           // review: a failed loot read is tried again by the owner's aa want
            return catalog;
        }
        List<String> items = new ArrayList<>(), blocks = new ArrayList<>();
        Map<String, String> names = new java.util.HashMap<>();
        Map<String, Integer> tiers = new java.util.HashMap<>();
        Map<String, List<String>> itemTags = new java.util.HashMap<>();
        for (var e : net.minecraft.core.registries.BuiltInRegistries.ITEM.entrySet()) {
            String id = e.getKey().location().toString();
            items.add(id);
            try {           // item-name matcher: the item's tags (the server's, bound as the world joins) are words it is known by
                List<String> tl = new ArrayList<>();
                e.getValue().builtInRegistryHolder().tags().forEach(t -> tl.add(t.location().toString()));
                itemTags.put(id, tl);
            } catch (RuntimeException ex) {
                io.github.mojolowjo.entropybot.Quiet.warn("aa: the tags of " + id + " could not be read (matched by id and name only)", ex);
            }
            try {
                names.put(id, e.getValue().getDescription().getString().toLowerCase(java.util.Locale.ROOT));
            } catch (RuntimeException ex) {
                io.github.mojolowjo.entropybot.Quiet.warn("aa: the name of " + id + " could not be read (left out of the name list)", ex);
            }
        }
        for (var e : net.minecraft.core.registries.BuiltInRegistries.BLOCK.entrySet()) {
            String id = e.getKey().location().toString();
            blocks.add(id);
            var st = e.getValue().defaultBlockState();
            tiers.put(id, io.github.mojolowjo.entropybot.aa.brain.Thing.tier(st.is(net.minecraft.tags.BlockTags.MINEABLE_WITH_PICKAXE),
                    st.is(net.minecraft.tags.BlockTags.NEEDS_STONE_TOOL), st.is(net.minecraft.tags.BlockTags.NEEDS_IRON_TOOL),
                    st.is(net.minecraft.tags.BlockTags.NEEDS_DIAMOND_TOOL)));
            names.putIfAbsent(id, e.getValue().getName().getString().toLowerCase(java.util.Locale.ROOT));
        }
        Map<String, io.github.mojolowjo.entropybot.aa.brain.Thing.Gen> gen = worldgen(mc);
        startLoot(mc);           // loot-book-bg: read in the background; the book is published when it is done
        // one-planner: an ore is any block whose loot drops the item (the loot data both ways), no family words; the book
        // read now (loot-book-bg: it lands after the catalog)
        java.util.function.Function<String, List<String>> dropsOf = b -> {
            List<String> out = new ArrayList<>();
            var book = currentLootBook();
            if (book != null) for (var s : book.blockDrops(b)) if (!out.contains(s.item())) out.add(s.item());
            return out;
        };
        java.util.function.Function<String, List<String>> dropping = i -> {
            var book = currentLootBook();
            return book == null ? List.of() : book.blocksDropping(i);
        };
        catalog = new io.github.mojolowjo.entropybot.aa.brain.Thing.Catalog(items, blocks, names, tiers, gen, dropsOf, dropping,
                i -> itemTags.getOrDefault(i, List.of()), AaRuntime::alikeInRecipes);
        catalogWorld = world;
        LOG.info("[entropybot] aa: resolver catalog: {} items, {} blocks, worldgen {}", items.size(), blocks.size(),
                gen == null ? "not loaded yet (the jars' world-gen read runs; taken when it lands)" : gen.size() + " ore blocks");
        return catalog;
    }

    /** live-facts: the world the tick last read the catalog (and the loot book) for; a failed read is retried by the owner's aa want, not every tick. */
    private String catalogTried;

    /** live-facts: the first AA tick in a world (aa on, a world joined) reads the catalog and the loot book, so the collect step and NeedChain have it. */
    private void worldFacts(Minecraft mc) {
        var landed = lootReader.poll();       // loot-book-bg: the background read is done: published here, on the game thread, in one step
        if (landed != null) {
            bb.fact(io.github.mojolowjo.entropybot.aa.brain.LootBook.FACT, landed);
            lootFailed = landed.origin.startsWith("read failed");
            LOG.info("[entropybot] aa: loot book for this world: {} - orders waiting on it are priced again", landed.counts());     // a failed read says "read failed" here and warns above
        }
        if (landed != null) {                 // 0.39.z45: the item data's loot facts and the drop tiers come from the book (the jars)
            if (itemWorthSrc != null) itemWorthSrc.loot(landed, lootReader.fishPool());
            io.github.mojolowjo.entropybot.aa.brain.MiningTiers.use(null);
            // 0.39.z75 metric fix B (run AH 19:45:33.781 -> 19:46:32.222: the tiers re-read only at the next tree check,
            // aaRuntime.treeEveryMs later; for that minute every dig said "no mining data loaded yet" and the chain
            // explored "until #stone_tool_materials", ended at once on each stone seen, 14 times): read them again now
            loadMiningTiers();
        }
        var cat = catalog;                    // 0.39.z45: the jars' world-gen read landed after the catalog: take it now
        if (cat != null && cat.gen() == null && io.github.mojolowjo.entropybot.guard.WorldGenReader.ores() != null) {
            var g = worldgen(mc);
            if (g != null) catalog = new io.github.mojolowjo.entropybot.aa.brain.Thing.Catalog(cat.items(), cat.blocks(), cat.names(), cat.tiers(), g, cat.dropsOf(), cat.droppedBy(), cat.tagsOf(), cat.oneItem());
        }
        // brain plan 6 step 0: the bottom-up recipe map, built in the background once the recipes and the loot book are in (logged; the planner does not use it yet)
        io.github.mojolowjo.entropybot.craft.map.RecipeMapGame.INSTANCE.tick(mc, currentLootBook(), Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root());
        String world = Core.INSTANCE.files() == null ? "" : Core.INSTANCE.files().worldRoot().toString();
        if (world.equals(catalogTried)) return;
        catalogTried = world;
        catalog(mc);
    }

    /** loot-book-bg: the background loot book read (after the join, never on the game thread). */
    private final LootBookReader lootReader = new LootBookReader();
    /** loot-book-bg: the last read failed: the owner's aa want starts it again. */
    private boolean lootFailed;
    /** 0.39.z45: the item data in use, so the loot book's facts reach it when the book lands. */
    private ItemWorthSource itemWorthSrc;

    /**
     * 0.39.z45 (rule 19), aa status: where the game data came from. "game data: jars (N files: M world-gen, K loot tables)
     * | server sync: recipes R, tags T" - the jars on singleplayer and a server alike, the recipes and tags the server sends
     * every client.
     */
    String gameDataLine() {
        int wg = io.github.mojolowjo.entropybot.guard.WorldGenReader.filesRead(), lt = lootReader.tablesRead();
        String w = wg < 0 ? (io.github.mojolowjo.entropybot.guard.WorldGenReader.failed() != null ? "world-gen read failed" : "world-gen not loaded yet") : wg + " world-gen";
        String l = lt < 0 ? "loot not loaded yet" : lt + " loot tables";
        String jars = (wg >= 0 && lt >= 0 ? (wg + lt) + " files: " : "") + w + ", " + l;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return "game data: jars (" + jars + ") | server sync: no world";
        long tags = mc.level.registryAccess().registries().mapToLong(r -> r.value().getTagNames().count()).sum();
        return "game data: jars (" + jars + ") | server sync: recipes " + mc.level.getRecipeManager().getRecipes().size() + ", tags " + tags;
    }

    /** loot-book-bg: starts the read for this world and publishes the not-ready placeholder (its progress for aa status and the chains' wait). */
    private void startLoot(Minecraft mc) {
        lootFailed = false;
        var dir = Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root();
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.LootBook.FACT, lootReader.start(mc, dir));
        lootPassive = lootReader.passive;
    }

    /** aa status: "loot book: 108 mob drops, ... (jars: 3,104 tables, 2.1 s)" or "loot book: reading N of M tables (from the jars)". */
    String lootLine() {
        var b = currentLootBook();
        return b == null ? "loot book: not read yet (read at the first AA tick in a world)" : b.line();
    }

    /** rm-execution: the loot book read for this world (the collect step's blocks), or null before the first read. */
    io.github.mojolowjo.entropybot.aa.brain.LootBook currentLootBook() {
        return bb.fact(io.github.mojolowjo.entropybot.aa.brain.LootBook.FACT) instanceof io.github.mojolowjo.entropybot.aa.brain.LootBook b ? b : null;
    }

    /**
     * 0.39.z45 (rule 19): where each ore generates, from the jars' world-gen read (WorldGenReader: placed features joined to
     * their configured features, the biomes' lists, NeoForge's biome modifiers) on singleplayer and a server alike; the
     * z43 read of the integrated server's registries is deleted. Y range: every placement in the data (the anchors against
     * this dimension's build height); dimensions: this one for the ores the biomes under the bot place (the chunk data the
     * server sends), none known yet for the rest (said once). Null: the read is not done (not loaded; the catalog takes it
     * when it lands) or no level.
     */
    private static Map<String, io.github.mojolowjo.entropybot.aa.brain.Thing.Gen> worldgen(Minecraft mc) {
        var ores = io.github.mojolowjo.entropybot.guard.WorldGenReader.ores();
        if (ores == null || mc.level == null || mc.player == null) return null;
        int bottom = mc.level.getMinBuildHeight(), top = mc.level.getMaxBuildHeight();
        int[] unpriced = {0};
        var all = io.github.mojolowjo.entropybot.guard.WorldGenFiles.features(ores, ores.biomes().keySet(), b -> true, bottom, top, unpriced);
        var here = columnFeatures(mc, Jobs.here(mc.player));
        String dim = mc.level.dimension().location().toString();
        Map<String, io.github.mojolowjo.entropybot.aa.brain.Thing.Gen> out = new java.util.HashMap<>();
        int elsewhere = 0;
        for (var e : all.entrySet()) {
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            for (var ft : e.getValue()) { lo = Math.min(lo, ft.lo()); hi = Math.max(hi, ft.hi()); }
            boolean seen = here != null && here.containsKey(e.getKey());
            if (!seen) elsewhere++;
            out.put(e.getKey(), new io.github.mojolowjo.entropybot.aa.brain.Thing.Gen(seen ? java.util.Set.of(dim) : java.util.Set.of(), lo, hi));
        }
        LOG.info("[entropybot] aa: ore placements for the resolver (from the jars): {} ore blocks; {} placed only by biomes not under the bot (their dimension is not known yet){}",
                out.size(), elsewhere, unpriced[0] == 0 ? "" : "; " + unpriced[0] + " height-placed features not priced (a count or height the reader does not know)");
        return out;
    }

    private String columnKey;
    private Map<String, List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature>> columnCache;
    /** 0.39.z55 item 3: the strip Ys said to lie in the open air (chunk column, Y), each said once. */
    private final java.util.Set<String> stripAirSaid = new java.util.HashSet<>();

    /**
     * 0.39.z45: block -> its height-placed features in the biomes of the column under the bot (the client's biomes, sent
     * by the server with the chunks, one per biome cell of 4 blocks; the biome modifiers by the game's synced biome tags),
     * from the jars' read. Null: the read is not done or the column is not loaded.
     */
    private static Map<String, List<io.github.mojolowjo.entropybot.aa.brain.OreBand.Feature>> columnFeatures(Minecraft mc, int[] at) {
        var ores = io.github.mojolowjo.entropybot.guard.WorldGenReader.ores();
        var lv = mc.level;
        if (ores == null || lv == null || !lv.hasChunkAt(new net.minecraft.core.BlockPos(at[0], at[1], at[2]))) return null;
        int bottom = lv.getMinBuildHeight(), top = lv.getMaxBuildHeight();
        List<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> hs = new ArrayList<>();
        java.util.Set<String> ids = new java.util.TreeSet<>();
        for (int y = bottom; y < top; y += BIOME_CELL) {
            var h = lv.getBiome(new net.minecraft.core.BlockPos(at[0], y, at[2]));
            var k = h.unwrapKey();
            if (k.isEmpty() || !ids.add(k.get().location().toString())) continue;
            hs.add(h);
        }
        java.util.function.Predicate<String> named = spec -> {
            boolean tag = spec.startsWith("#");
            var rl = net.minecraft.resources.ResourceLocation.tryParse(tag ? spec.substring(1) : spec);
            if (rl == null) return false;
            for (var h : hs) if (tag ? h.is(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.BIOME, rl)) : h.is(rl)) return true;
            return false;
        };
        return io.github.mojolowjo.entropybot.guard.WorldGenFiles.features(ores, ids, named, bottom, top, null);
    }

    /** The game's biome cell: biomes are stored per 4 x 4 x 4 blocks (QuartPos). */
    private static final int BIOME_CELL = 4; // structural: QuartPos.SIZE

    private java.util.Set<String> lootPassive = java.util.Set.of();
    /** A friendly-category mob that fights back (a wolf, a bee, a polar bear, a llama): the game gives it an attack-damage attribute or a ranged attack; never "passive" for a loot hunt. */
    static boolean fightsBack(String id) {
        var m = io.github.mojolowjo.entropybot.aa.brain.ItemWorth.mob(id);
        return m != null && (!Double.isNaN(m.damage()) || m.move() == io.github.mojolowjo.entropybot.aa.brain.ItemWorth.MobMove.RANGED);
    }
    /** The loot plan's context: hunting on, passive mobs, the owner's animals kind, the mine verb's blocks, armed. */
    private void lootCtx() {
        boolean armed = false;       // a weapon in the bag that hits as hard as the danger model's armed bar (the game's attack-damage component)
        for (var e : bb.in.bag.entrySet()) if (e.getValue() > 0 && io.github.mojolowjo.entropybot.aa.brain.ItemWorth.facts(e.getKey()).attack() >= io.github.mojolowjo.entropybot.threat.ThreatFacts.armed()) armed = true;
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.LootBook.CTX_FACT, new io.github.mojolowjo.entropybot.aa.brain.LootBook.Ctx(
                c.stepRun != null && c.stepRun.on(), lootPassive, java.util.Set.copyOf(c.vocab.expand("animals")),
                b -> io.github.mojolowjo.entropybot.cave.MineRules.EXTRA.matcher(b).find(), armed));
        try {         // AA_ROUND3 5: herds seen earlier, for the loot plan's "hunt ... at x z"
            Minecraft mc = Minecraft.getInstance();
            bb.fact(io.github.mojolowjo.entropybot.aa.brain.LootBook.HERDS_FACT, herdsSeen(mc.level, mc.player));
        } catch (RuntimeException e) {
            LOG.debug("[entropybot] aa: herds seen: {}", e.toString());
        }
    }

    /** aa ore [<thing>]: the heights learned from the chunks seen (plus what the resolver says for a word). */
    String oreInfo(String arg) {
        var st = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.stats();
        if (st == null) return "ore info: no world files yet";
        String w = arg == null ? "" : arg.trim().replaceFirst("^(?i)info\\s*", "");
        String learned = st.info(w);
        Minecraft mc = Minecraft.getInstance();
        if (w.isEmpty() || mc.level == null) return learned;
        var r = io.github.mojolowjo.entropybot.aa.brain.Thing.resolve(w, catalog(mc));
        return (r.err() != null ? r.err() : r.text()) + "\nlearned: " + learned;
    }

    /** Every 10 s while goals exist: the loot context refreshed, reached goals said and dropped (the chain prices the rest). */
    private boolean knownDue;

    /** 0.39.z77 answers (1): met orders whose desire still runs their batch's playbook (removed once that run ends). */
    private final java.util.Set<String> carrying = new java.util.LinkedHashSet<>();

    /**
     * 0.39.z77 trip 2 (run CV 22:03-22:06): the carried orders themselves by id - Goals.done takes a met order off the goal
     * list, so the trip's runner (BatchWay.Run) is read from here while its desire carries the run on.
     */
    private final Map<String, io.github.mojolowjo.entropybot.aa.brain.Goals.Goal> carried = new java.util.HashMap<>();

    /** deposit-words: the lines' weighing (sim 2026-11-09: the rules moved to LineDeposits, no game types; one store). */
    private final io.github.mojolowjo.entropybot.aa.brain.LineDeposits lineDeposits = new io.github.mojolowjo.entropybot.aa.brain.LineDeposits();

    /** The main chest's cell as text for the deposit lines; null: none set. Reads the one reader (MainChest.FACT, rule 23). */
    private String mainChestAt() {
        return io.github.mojolowjo.entropybot.aa.brain.MainChest.of(bb).at();
    }

    /** deposit-goal piece 3: the one main chest reader, from MainStations' container main (installed as MainChest.FACT). */
    private static io.github.mojolowjo.entropybot.aa.brain.MainChest.Answer mainChest() {
        var main = io.github.mojolowjo.entropybot.aa.MainStations.now().of(io.github.mojolowjo.entropybot.aa.MainStations.CONTAINER);
        if (main == null) return new io.github.mojolowjo.entropybot.aa.brain.MainChest.None("no main chest set (aa deposit x y z)");
        // review 4 (point 1): a loaded cell whose block is no container is no Known chest; review 7 (rule 15): the item data
        // not loaded is NotLoaded, never gone (MainChest.ofBlock, the one container reader ItemWorth.containerOf)
        return io.github.mojolowjo.entropybot.aa.brain.MainChest.ofBlock(main.x(), main.y(), main.z(), Crafting.blockIdLoaded(new int[] {main.x(), main.y(), main.z()}));
    }

    /** Review 4 (point 1): the one store of the main chest's hold (full, gone), on the board as MainChestHold.FACT. */
    final io.github.mojolowjo.entropybot.aa.brain.MainChestHold chestHold = new io.github.mojolowjo.entropybot.aa.brain.MainChestHold();

    /** Review 4: a hold's line (lifted by the owner's word, or room seen), said in the log and to the owner (rule 7). */
    void chestHoldSaid(String line) {
        if (line == null) return;
        LOG.info("[entropybot] aa: {}", line);
        c.whisper(c.owner(), "aa: " + line);
    }

    /** A LineDeposits answer: logged (rule 7), whispered when no chest is set, the deposit queued when the line is due. */
    private void depositSaid(io.github.mojolowjo.entropybot.aa.brain.LineDeposits.Out o) {
        if (o == null || o.text() == null) return;
        switch (o.kind()) {
            case NO_CHEST -> { LOG.info("[entropybot] aa: {}", o.text()); c.whisper(c.owner(), "aa: " + o.text()); }
            // parked-holds (owner 2026-11-23): finished items stay in the bag while a stopped order of the line can still
            // wake - the owner is told once per hold, with the order and the way out (rule 7)
            case HELD -> { LOG.info("[entropybot] aa: {}", o.text()); c.whisper(c.owner(), "aa: " + o.text()); }
            // deposit-goal stage 4: DUE and WOKE_TAKEN_BACK only log; the deposit goal (OrderEnds.depositSync, the one
            // owed store) acts on them - added while something is owed, gone when nothing is
            default -> LOG.info("[entropybot] aa: {}", o.text());
        }
    }

    /**
     * deposit-goal stage 4 (piece 7): the planned put (Step.Deposit with the main chest's cell) on its way - the one store
     * (aa/brain PutWatch): started by {@link #putStarted} when its step starts (StepHands), tied to its task (review 3: a
     * put that is a new task's first step waits for that task's id), its end read once with that task's end, cancel or
     * lost runner, or by the goals tick's net.
     */
    private final io.github.mojolowjo.entropybot.aa.brain.PutWatch put = new io.github.mojolowjo.entropybot.aa.brain.PutWatch(lineDeposits);
    /** Review 3 (fault 1): a NEW task's runTyped is on the stack (its id is given after it returns). */
    private boolean newTaskStarting;

    /** Stage 4 review: LineDeposits.putDiffers - null when the planned put carries what is owed now, else the reason. */
    String putDiffers(java.util.Map<String, Integer> only) { return lineDeposits.putDiffers(only); }

    /**
     * deposit-goal stage 4: the planned put started (StepHands' deposit leg, a chest given): what is owed goes on its way
     * (LineDeposits.putStarted, the take-back cutoff, open question 4), tied to the task running now - or, inside a new
     * task's start, to that task once its id is given (review 3, PutWatch.taskStarted).
     */
    void putStarted() { putSaid(put.started(current, newTaskStarting)); }   // review 7: an earlier put ended lost here is said

    /** Review 2: the put's leg ended having moved {@code items} (empty: nothing). */
    void putMoved(java.util.Map<String, Integer> items) { put.moved(items); }

    /**
     * Review 5: the put's Deposit step ended inside its task ({@code done}: the step itself ended done), or its hands were
     * cancelled (a pause, merge review 2026-11-25 (14): done false): what it moved comes off the owed amount now
     * (PutWatch.legOver, the one hand-over).
     */
    void putLegOver(java.util.Map<String, Integer> items, boolean done) { put.legOver(items, done); }

    /** Review 5: what the line's deposit owes now, by full id (the one reader, LineDeposits.owed). */
    java.util.Map<String, Integer> depositOwed() { return lineDeposits.owed(); }

    /** deposit-goal stage 4: a put's end line (PutWatch), said (rule 7); null: nothing ended. */
    private void putSaid(String line) {
        if (line != null) LOG.info("[entropybot] aa: {}", line);
    }

    private void goalsTick(LocalPlayer p, long tick) {
        buildsTick(p, tick);
        // deposit-goal stage 4: no task and the runner idle with a put still open: its end was never read (a stop, a clear,
        // another run took the runner) - the put did not reach the chest, said, and its items are owed again
        putSaid(put.idle(current, c.stepRun.running()));
        if (!carrying.isEmpty()) {
            var run = tree.brain.runningDesire();
            for (var it = carrying.iterator(); it.hasNext(); ) {
                String id = it.next();
                if (run != null && run.id.equals(id)) continue;
                it.remove();
                carried.remove(id);
                tree.brain.remove(id, "goal reached (its batch's playbook run ended)");
            }
        }
        // merge review 2026-11-25 (2): a line due with no goal left still reaches depositSync (the one test, OrderEnds.idle)
        if (io.github.mojolowjo.entropybot.aa.brain.OrderEnds.idle(bb, lineDeposits)) return;
        if (tick % 200 != 7 && !knownDue) return;  // structural: periodic cadence in ticks (20 ticks = 1 s)
        knownDue = false;
        lootCtx();
        // sim 2026-11-09: the pass itself (met orders leave, deposits weighed, parks retried, the all-parked line) is
        // OrderEnds.tick, with no game types; the game side's parts are these hooks
        var hooks = new io.github.mojolowjo.entropybot.aa.brain.OrderEnds.Hooks() {
                    @Override public boolean carriesOn(io.github.mojolowjo.entropybot.aa.brain.Goals.Goal g) {
                        var run = tree.brain.runningDesire();
                        if (!io.github.mojolowjo.entropybot.aa.brain.Goals.carriesOn(g, run == null ? null : run.id)) return false;
                        // 0.39.z77 answers (1): the "got" is a fact inside the batch's running playbook, not the end of its run
                        carrying.add(g.id());
                        carried.put(g.id(), g);
                        LOG.info("[entropybot] aa: {}: met inside the batch's playbook run - the run carries on (its legs keep their numbers)", g.r.key());
                        if (bb.task() != null) bb.task().carriedOn(bb, bb.clock.now());     // FK fix: the run's timeout is per order, not per batch
                        return true;
                    }

                    @Override public void got(String msg) {
                        LOG.info("[entropybot] aa: {}", msg);
                        c.whisper(c.owner(), "aa: " + msg);
                    }

                    @Override public void deposit(io.github.mojolowjo.entropybot.aa.brain.LineDeposits.Out out) { depositSaid(out); }
                };
        io.github.mojolowjo.entropybot.aa.brain.OrderEnds.tick(bb, tree.brain, lineDeposits, mainChestAt(),
                bb.in.underDepth >= io.github.mojolowjo.entropybot.aa.AaLadder.surfaceDepth(), "goal reached", hooks);
        // deposit-goal stage 4 (piece 7): the line's deposit is the brain's goal, kept in step with the one owed store
        io.github.mojolowjo.entropybot.aa.brain.OrderEnds.depositSync(bb, tree.brain, lineDeposits, hooks);
    }

    // ---- B7: schematic builds (2.12) ----

    private boolean buildsDue;

    /** Every 10 s while builds exist (at once after aa build): each build scanned in its dimension, a finished one said and dropped. */
    private void buildsTick(LocalPlayer p, long tick) {
        var builds = io.github.mojolowjo.entropybot.aa.brain.Blueprint.of(bb);
        if (builds.isEmpty() || (tick % 200 != 11 && !buildsDue)) return;  // structural: periodic cadence in ticks (20 ticks = 1 s)
        buildsDue = false;
        String dim = p.level().dimension().location().toString();
        for (var b : new ArrayList<>(builds)) {
            b.lastStop = SchematicBuild.LAST_STOP.get(b.name);
            if (b.dim != null && !b.dim.equals(dim)) continue;
            var l = SchematicBuild.LOADED.get(b.name);
            if (l == null) continue;
            b.fails = SchematicBuild.FAILS.getOrDefault(b.name, 0);
            io.github.mojolowjo.entropybot.aa.brain.Blueprint.Scan sc;
            try {
                sc = SchematicBuild.scan(l, b.origin, p.level());
            } catch (RuntimeException e) {
                LOG.warn("[entropybot] aa: build {} scan failed: {}", b.name, e.toString());
                continue;
            }
            if (sc == null) {                         // review 2: part of it not loaded: the last scan stays; none yet = go there and build
                if (b.scan == null) b.scan = new io.github.mojolowjo.entropybot.aa.brain.Blueprint.Scan(Map.of(), Map.of(), 0, 1, 0, 0, 1);
                continue;
            }
            b.scan = sc;
            if (b.scan.done()) {
                builds.remove(b);
                tree.brain.remove(b.id(), "build done");
                SchematicBuild.LAST_STOP.remove(b.name);
                String msg = "built " + b.name + " (" + b.scan.placed + "/" + b.scan.total + " placed" + (b.scan.occupied > 0 ? ", " + b.scan.occupied + " cells held by other blocks" : "") + ")";
                LOG.info("[entropybot] aa: {}", msg);
                c.whisper(c.owner(), "aa: " + msg);
            }
        }
    }

    /** aa build <name> here|at x y z [high|low]: the file read, its material list said, a build goal made. */
    String build(String arg) {
        var a = io.github.mojolowjo.entropybot.aa.brain.Blueprint.parse(arg);
        if (a.err() != null) return a.err();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return "error: no world";
        String[] err = new String[1];
        var l = SchematicBuild.load(a.name(), err);              // read again each time (the owner may have changed the file)
        if (l == null) return "aa build: " + err[0].replaceFirst("^error: ", "");
        int[] o = a.at() != null ? a.at() : Jobs.here(mc.player);
        var b = new io.github.mojolowjo.entropybot.aa.brain.Blueprint.Build(a.name(), l.file().getName(), o, a.prio(), io.github.mojolowjo.entropybot.aa.brain.GameClock.ms(), l.need(), l.skipped());
        b.dim = mc.level.dimension().location().toString();
        io.github.mojolowjo.entropybot.aa.brain.Blueprint.add(bb, b);
        tree.brain.remove(b.id(), "aa build again");
        tree.brain.add(io.github.mojolowjo.entropybot.aa.AaDesires.ownerBuild(b));
        SchematicBuild.LAST_STOP.remove(b.name);
        SchematicBuild.FAILS.remove(b.name);
        buildsDue = true;
        var s = l.s();
        LOG.info("[entropybot] aa: build goal {} at {} {} {}", b.name, o[0], o[1], o[2]);
        return "ok: build " + b.name + " (" + l.file().getName() + ", " + s.widthX() + "x" + s.heightY() + "x" + s.lengthZ() + ", " + s.heightY() + " layers) at "
                + o[0] + " " + o[1] + " " + o[2] + (b.prio > 0 ? " high" : b.prio < 0 ? " low" : "") + ": "
                + io.github.mojolowjo.entropybot.aa.brain.Blueprint.materials(l.need())
                + (l.skipped().isEmpty() ? "" : "; left out: " + String.join(", ", l.skipped()))
                + "; I only place (blocks in the way stay); aa goals shows the layer" + (on() ? "" : " (aa is off: aa on to work on it)");
    }

    /** 0.39.z77 J2: the batch of the aa want line being read (null: an order alone), and the batches named so far. */
    private String wantBatch;
    private int batchSerial;

    /** aa want <thing> [n] [high|low] (also the wants by name: house/build, explore, tidy). */
    String want(String arg) {
        if (io.github.mojolowjo.entropybot.aa.brain.StripOrder.is(arg)) return wantStrip(arg);
        List<String> many = AaCommands.wantList(arg);
        if (many.size() > 1) {
            StringBuilder out = new StringBuilder();
            // 0.39.z77 J2 / SHAPE CHANGE: the orders of one line are a batch (BatchWay: one trip for them)
            String was = wantBatch;
            wantBatch = "b" + (++batchSerial);
            try {
                for (String one : many) out.append(out.length() == 0 ? "" : "\n").append(one).append(": ").append(want(one));
            } finally {
                wantBatch = was;
            }
            return out.toString();
        }
        if (arg != null && arg.trim().equalsIgnoreCase("deposit")) return io.github.mojolowjo.entropybot.aa.brain.Goals.WANT_DEPOSIT_GONE;   // deposit-words
        if (partsWord(arg)) return wantParts(arg, false, 0);          // brain plan 6 step 1: aa want parts <item>
        // round 7 probe (runs FR/FS/FT: the one tick near 500 ms is the first tick after aa want, ~330 ms of it in this command):
        // the want's own splits on its log line - resolve / add / chain / blocked / score - so the fix follows the numbers
        long tStart = System.nanoTime();
        WantAsk ask = wantAsk(arg);
        long tResolve = System.nanoTime();
        if (ask.choices() != null) {       // asked back which item: aa pick n answers (the latest question wins)
            wantAskOpen = ask;
            partsAsk = null;
        } else if (wantBatch == null) wantAskOpen = null;   // review: a later order that resolved drops the old question (aa pick must not revive it)
        if (ask.refusal() != null) return ask.refusal();
        var a = ask.a();
        var r = ask.r();
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        if (ask.wantKey() != null) {         // a want by name: bored now (it wins by its weight when nothing more urgent runs)
            String wantKey = ask.wantKey();
            io.github.mojolowjo.entropybot.aa.brain.Wants.done(bb, "want." + wantKey, now - (long) (100 * io.github.mojolowjo.entropybot.aa.brain.Wants.DAY_MS));  // structural: percent
            return "ok: " + wantBored(wantKey);
        }
        // merge review 2026-11-23 (aa want of an item that is an open or stopped -d order replaced the goal and left the old
        // one in its line: that line never ended, or deposited the amount twice): the replaced order leaves its line first,
        // as a dropped one does - its line's finished orders deposit when the line ends without it (LineDeposits.replaced)
        var old = io.github.mojolowjo.entropybot.aa.brain.Goals.find(bb, r.key());
        if (old != null && old.deposit > 0) {
            if (bb.in != null && bb.in.bag != null) depositSaid(lineDeposits.replaced(old, bb.in.bag, mainChestAt()));
            else LOG.info("[entropybot] aa: {} ordered again while the bag is not read: its old line is left as it is (aa cancel ends it)", old.r.key());
        }
        var g = io.github.mojolowjo.entropybot.aa.brain.Goals.add(bb, r, a.n(), a.prio(), now);
        g.batch = wantBatch;                          // 0.39.z77 J2: null for an order alone
        // deposit-words (owner 2026-11-08): -d = the ordered amount goes to the main chest when this line's last order ends
        lineDeposits.add(g, wantBatch, a.deposit());
        bb.fact(io.github.mojolowjo.entropybot.aa.brain.LineDeposits.FACT, lineDeposits);     // deposit-kept: the planner reads what is kept (Goals.keptOff)
        tree.brain.failures.forget(g.id());           // orders-tier: aa want again clears a parked order and its old holds
        g.replans = 0;                                // 0.39.z30: and its re-plan count
        g.sourceReplans = 0;                          // 0.39.z62 item 1: and its new-source re-plans
        g.tries.clear();                              // 0.39.z76 sb4 review 2: and its tries
        LivePathPrice.INSTANCE.orderStarted();        // 0.39.z58: the fork's "not answered yet in this order" class starts again
        lootCtx();
        long tAdd = System.nanoTime();
        // GC fix (runs FR 496, FS 482, FT 547, GC 478 ms: the one tick near or over 500 ms in every run is the first tick after
        // "aa want" - the want splits probe put ~150 ms on the first order's chain ask and ~20 ms on each of the other five, all
        // synchronous on the client tick for this reply's "chain:" words): the chain is no longer priced here. The planner
        // prices the order at its first tick as it does anyway (the D6 worker, off the render thread) and says it then
        // ("aa: <item>: the planner's answer ... (chain: ...)"); this reply says so (rule 7: aa why shows the chain).
        long tChain = tAdd;
        // 0.39.z36 (rule 15): no world fact yet: said with what is not ready; the goal is kept and runs once the senses are
        String lootLine = io.github.mojolowjo.entropybot.aa.brain.Goals.world(bb) == null
                ? "; " + io.github.mojolowjo.entropybot.aa.brain.Goals.notReady(bb) + " (the goal is kept: it starts when the senses are ready)"
                : "; chain: priced at its first tick (aa why " + r.key() + " shows it)";
        tree.brain.add(io.github.mojolowjo.entropybot.aa.AaDesires.ownerGoal(g));
        knownDue = true;                              // review: known positions now, not in up to 10 s
        String blocked = io.github.mojolowjo.entropybot.aa.brain.Goals.blocked(bb, g);
        long tBlocked = System.nanoTime();
        long score = Math.round(io.github.mojolowjo.entropybot.aa.brain.Goals.score(bb, g));
        long tScore = System.nanoTime();
        LOG.info("[entropybot] aa: owner goal {} x{} prio {}: {}{} (want splits: resolve {} ms, add {} ms, chain {} ms, blocked {} ms, score {} ms)",
                r.key(), g.n, g.prio, r.text(), blocked == null ? "" : " - parked: " + blocked,
                ms(tResolve - tStart), ms(tAdd - tResolve), ms(tChain - tAdd), ms(tBlocked - tChain), ms(tScore - tBlocked));
        return "ok: goal " + r.key() + " x" + g.n + (g.prio > 0 ? " high" : g.prio < 0 ? " low" : "") + (g.deposit > 0 ? " -d (into the main chest when the line ends)" : "") + " (score "
                + score + "): " + r.text()
                + lootLine + (blocked != null ? " - parked: " + blocked : "") + (on() ? "" : " (aa is off: aa on to work on it)");
    }

    // ---- brain plan 6 step 1 (m0j 2026-11-28): aa want parts <item> [n] [-raw] [-d] [high|low] - gather a recipe's inputs ----

    /** The parts order that asked which way (two tied recipes), answered by aa pick n; null when none asks. */
    private String partsAsk;

    static boolean partsWord(String arg) {
        return arg != null && arg.trim().toLowerCase(java.util.Locale.ROOT).matches("^(parts|ingredients)(\\s.*)?$");
    }

    /**
     * aa want parts: the inputs of one recipe for the item (craft/map/Parts), ordered as one batch of plain wants
     * ("cobblestone 8, coal 1"), so each counts the bag ("hold n") and the planner makes intermediates as usual. -raw: the
     * map's best ways down to raw items. Two tied ways: asked (aa pick n), never guessed. dry: aa debug want, writes nothing.
     */
    String wantParts(String arg, boolean dry, int choice) {
        String rest = arg.trim().replaceFirst("(?i)^(parts|ingredients)", "").trim();
        boolean raw = false;
        StringBuilder words = new StringBuilder();
        for (String t : rest.split("\\s+")) {
            if (t.equalsIgnoreCase("-raw")) raw = true;
            else if (!t.isEmpty()) words.append(words.length() == 0 ? "" : " ").append(t);
        }
        if (words.length() == 0) return PARTS_USAGE;
        var a = io.github.mojolowjo.entropybot.aa.brain.Goals.parse(words.toString());
        if (a.err() != null) return a.err().startsWith("usage:") ? PARTS_USAGE : "aa want parts: " + a.err();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return "error: no world";
        var r = io.github.mojolowjo.entropybot.aa.brain.Thing.resolve(a.word(), catalog(mc));
        if (r.err() != null) return "aa want parts: " + r.err();
        if (r.group() || r.ids().size() != 1) return "aa want parts takes one item: " + r.key() + " is a group (" + r.ids().size() + " items)";
        String id = r.ids().get(0).contains(":") ? r.ids().get(0) : "minecraft:" + r.ids().get(0);
        if (Tuning.i("recipeMap.on") != 1) return "aa want parts needs the recipe map (recipeMap.on is 0)";
        var rt = io.github.mojolowjo.entropybot.craft.map.RecipeMaps.runtime();
        String wait = rt == null ? io.github.mojolowjo.entropybot.craft.map.RecipeMapRuntime.LOADING : rt.waiting(id);
        if (wait != null) return "aa want parts " + r.key() + ": " + wait + " - ask again in a moment";
        Map<String, Integer> bag = new java.util.HashMap<>();
        if (bb.in != null && bb.in.bag != null)
            for (var e : bb.in.bag.entrySet()) bag.merge(e.getKey().contains(":") ? e.getKey() : "minecraft:" + e.getKey(), e.getValue(), Integer::sum);
        int n = Math.max(1, a.n());
        var ans = io.github.mojolowjo.entropybot.craft.map.Parts.of(rt.map(), id, n, bag, raw, choice);
        if (ans.err() != null) {
            if (choice > 0 && !dry && ans.err().startsWith("pick ")) partsAsk = arg;   // a wrong number: still asking
            return "aa want parts: " + ans.err();
        }
        if (ans.asks()) {
            if (!dry) { partsAsk = arg; wantAskOpen = null; }
            LOG.info("[entropybot] aa: parts {} asks: {}", r.key(), ans.text());
            return ans.text();
        }
        if (!dry) partsAsk = null;
        if (ans.wants().isEmpty()) return ans.text() + " - nothing to get (the bag holds it all)";
        StringBuilder line = new StringBuilder();
        String flags = (a.deposit() ? " -d" : "") + (a.prio() > 0 ? " high" : a.prio() < 0 ? " low" : "");
        StringBuilder kept = new StringBuilder();
        for (var e : ans.wants().entrySet()) {
            String word = io.github.mojolowjo.entropybot.aa.brain.Thing.path(e.getKey());
            int count = e.getValue();
            // review: an order for the same item would be replaced (Goals.add): the parts come on top of it, never instead
            var k = io.github.mojolowjo.entropybot.aa.brain.Thing.resolve(word, catalog(mc));
            var old = k.err() == null ? io.github.mojolowjo.entropybot.aa.brain.Goals.find(bb, k.key()) : null;
            if (old != null && old.n > 0) {
                count += old.n;
                kept.append(kept.length() == 0 ? "" : ", ").append(word).append(' ').append(old.n);
            }
            line.append(line.length() == 0 ? "" : ", ").append(word).append(' ').append(count).append(flags);
        }
        String keptText = kept.length() == 0 ? "" : " (on top of the orders already there: " + kept + ")";
        if (dry) return "aa debug want " + arg + " " + io.github.mojolowjo.entropybot.aa.DebugTree.DRY + "\n" + ans.text() + "\nwould run: aa want " + line + keptText + "\n" + debugWant(line.toString());
        LOG.info("[entropybot] aa: {} -> aa want {}", ans.text(), line);
        return ans.text() + keptText + "\n" + want(line.toString());
    }

    /** aa pick n for a parts order that asked; null when no parts order asks. */
    String pickParts(int n) {
        if (partsAsk == null) return null;
        String arg = partsAsk;
        String out = wantParts(arg, false, n);
        if (out.startsWith("aa want parts") && partsAsk == null && !out.contains("\n")) partsAsk = arg;  // review: a failed re-run (map rebuilding...) keeps the question
        return out;
    }

    static final String PARTS_USAGE = "usage: aa want parts <item> [n] [-raw] [-d] [high|low] (e.g. aa want parts furnace; -raw: down to raw items)";

    /** item-name matcher (m0j 2026-11-29): same-named items are one when the recipe map's slots take them alike; no map: told apart. */
    private static boolean alikeInRecipes(List<String> ids) {
        var rt = io.github.mojolowjo.entropybot.craft.map.RecipeMaps.runtime();
        var map = rt == null ? null : rt.map();
        if (map == null) {
            LOG.info("[entropybot] aa: {} share a name; the recipe map is not loaded, so I ask which one", ids);
            return false;
        }
        List<List<String>> slots = new ArrayList<>();
        for (var r : map.recipes()) slots.addAll(r.cells());
        return io.github.mojolowjo.entropybot.aa.brain.ItemMatch.alikeInRecipes(ids, slots);
    }

    private static long ms(long nanos) { return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(nanos); }

    /** 0.39.z28: aa want's words read once for aa want and aa debug want (one copy of the refusals): a refusal, else the parts. */
    record WantAsk(String refusal, io.github.mojolowjo.entropybot.aa.brain.Goals.Args a, io.github.mojolowjo.entropybot.aa.brain.Thing.Result r, String wantKey, List<String> choices) {
        WantAsk(String refusal, io.github.mojolowjo.entropybot.aa.brain.Goals.Args a, io.github.mojolowjo.entropybot.aa.brain.Thing.Result r, String wantKey) {
            this(refusal, a, r, wantKey, null);
        }
    }

    /** item-name matcher: the last aa want that asked back (its words and the items it named), for aa pick n; null: none asks. */
    private WantAsk wantAskOpen;

    /** aa pick n for an aa want that asked which item; null when none asks. */
    String pickWant(int n) {
        WantAsk w = wantAskOpen;
        if (w == null) return null;
        if (n < 1 || n > Math.min(w.choices().size(), Tuning.i("words.askMax")))
            return "usage: aa pick 1.." + Math.min(w.choices().size(), Tuning.i("words.askMax")) + " - " + w.refusal();
        wantAskOpen = null;
        var a = w.a();
        String line = w.choices().get(n - 1) + (a.n() > 0 ? " " + a.n() : "") + (a.deposit() ? " -d" : "") + (a.prio() > 0 ? " high" : a.prio() < 0 ? " low" : "");
        LOG.info("[entropybot] aa: pick {} -> aa want {}", n, line);
        return want(line);
    }

    private WantAsk wantAsk(String arg) {
        var a = io.github.mojolowjo.entropybot.aa.brain.Goals.parse(arg);
        if (a.err() != null) return new WantAsk(a.err(), a, null, null);
        String w = a.word();
        String wantKey = switch (w) {
            case "house", "build" -> "build";
            case "tidy" -> w;
            default -> null;
        };
        // 0.39.z76 send-back 3 review (rule 22): the idle explore want is deleted - said, never a silent no
        if ("explore".equals(w)) return new WantAsk("error: no idle explore want (rule 22: the bot moves only as a priced step of an order) - the explore verb walks new land on your word", a, null, null);
        if (wantKey != null) return new WantAsk(null, a, null, wantKey);
        for (var d : tree.brain.desires())
            if (d.id.equals("needs." + w)) return new WantAsk(isNeed(w), a, null, null);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return new WantAsk("error: no world", a, null, null);
        var r = io.github.mojolowjo.entropybot.aa.brain.Thing.resolve(w, catalog(mc));
        if (r.err() != null) {
            for (var d : tree.brain.desires())       // review: an ore/item word wins; a need name only when nothing resolves
                if (d.id.equals("needs." + w)) return new WantAsk(isNeed(w), a, null, null);
            var m = io.github.mojolowjo.entropybot.aa.brain.Thing.ask(w, catalog(mc));
            if (m.kind() == io.github.mojolowjo.entropybot.aa.brain.ItemMatch.Kind.ASK) {
                LOG.info("[entropybot] aa: want {} asks back: {} (shortlist {})", w, m.question(), m.shortlist());
                return new WantAsk("aa want: " + r.err(), a, null, null, m.shortlist());
            }
            return new WantAsk("aa want: " + r.err(), a, null, null);
        }
        return new WantAsk(null, a, r, null);
    }

    private static String isNeed(String w) { return w + " is one of my needs: aa do " + w + " runs it now"; }

    private String wantBored(String wantKey) {
        return "want." + wantKey + " is bored now (weight " + io.github.mojolowjo.entropybot.aa.brain.Personality.fmt(io.github.mojolowjo.entropybot.aa.brain.Personality.of(bb).get(wantKey))
                + "; aa like " + wantKey + " <n> to raise it)"
                + (io.github.mojolowjo.entropybot.aa.brain.Only.orders() ? " - but orders only is on: wants are silent (aa needs on to let it run)" : "");
    }

    // ---- 0.39.z28 aa debug <line>: the thinking of a want / do / use, printed, nothing written or started ----

    /**
     * aa debug (owner 2026-10-23): the verb's thinking without driving. It writes nothing: no Goals.add, no tree.brain.add,
     * no failures.forget, no lootCtx / knownDue, no job, no Baritone goal or input, aa on/off unchanged. Other verbs: said.
     */
    String debug(String line) {
        String t = line == null ? "" : line.trim();
        if (t.isEmpty()) return "usage: aa debug <want ...|do <need>|use <option>> (the thinking, nothing moves)";
        String verb = t.contains(" ") ? t.substring(0, t.indexOf(' ')) : t, arg = t.contains(" ") ? t.substring(t.indexOf(' ') + 1).trim() : "";
        return switch (verb) {
            case "want" -> debugWant(arg) + "\n" + cavesDebug();
            case "do", "use" -> on() ? debugManual(verb, arg) : AaCommands.OFF;
            default -> "nothing to plan for " + verb;
        };
    }

    /** 0.39.z29: the debug tree into entropybot/aa-debug.log as one block; chat gets one line (or the write failure). */
    String debugToLog(String line) {
        String tree = debug(line);
        String time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        Path dir = Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root();
        long max = (long) (io.github.mojolowjo.entropybot.aa.brain.Tuning.get("debug.logMaxMb") * 1024 * 1024);    // structural: MB to bytes
        return io.github.mojolowjo.entropybot.aa.DebugLog.write(dir, max, time, worldName(), ("aa debug " + (line == null ? "" : line.trim())).trim(), tree);
    }

    /** The singleplayer world's folder name or the server's list name (not its address). */
    private static String worldName() {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null) {
                Path p = mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
                return p.getFileName() == null ? "singleplayer" : p.getFileName().toString();
            }
            var sd = mc.getCurrentServer();
            return sd == null ? "no world" : sd.name;
        } catch (RuntimeException e) {
            return "world unknown (" + e + ")";
        }
    }

    private String debugWant(String arg) {
        String dry = io.github.mojolowjo.entropybot.aa.DebugTree.DRY;
        if (io.github.mojolowjo.entropybot.aa.brain.StripOrder.is(arg)) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) return "error: no world";
            String[] err = new String[1];
            var s = StripStep.resolve(arg, mc.player, catalog(mc), err);
            if (s == null) return "aa want: " + err[0];
            io.github.mojolowjo.entropybot.aa.brain.StripOrder.Saved saved;
            try {
                saved = StripStep.load(s);
            } catch (RuntimeException e) {
                return "aa want: error: " + e.getMessage();
            }
            var loop = io.github.mojolowjo.entropybot.aa.brain.Goals.stripLoop(s);
            return "aa debug want " + arg + " " + dry + "\norder: " + s.text() + " (" + s.ores().size() + " ore blocks; "
                    + (saved == null || !saved.started() ? "fresh tunnel" : "resumes at " + saved.blocks() + " blocks dug from " + saved.x() + " " + saved.y() + " " + saved.z()) + ")"
                    + "\n  no chain: a strip order is the fork's strip mine, its own loop"
                    + "\n  first step: " + (loop == null || loop.isEmpty() ? "none" : io.github.mojolowjo.entropybot.aa.moves.Steps.started(0, loop) + " (of " + io.github.mojolowjo.entropybot.aa.moves.Step.label(loop) + ")");
        }
        List<String> many = AaCommands.wantList(arg);
        if (many.size() > 1) {
            StringBuilder out = new StringBuilder();
            for (String one : many) out.append(out.length() == 0 ? "" : "\n").append(debugWant(one));
            return out.toString();
        }
        if (partsWord(arg)) return wantParts(arg, true, 0);
        if (arg != null && arg.trim().equalsIgnoreCase("deposit")) return io.github.mojolowjo.entropybot.aa.brain.Goals.WANT_DEPOSIT_GONE;   // deposit-words
        WantAsk ask = wantAsk(arg);
        if (ask.refusal() != null) return ask.refusal();
        if (ask.wantKey() != null) return "aa debug want " + arg + " " + dry + "\nwould: " + wantBored(ask.wantKey()) + " (a want by name: no chain)";
        long now = io.github.mojolowjo.entropybot.aa.brain.GameClock.ms();
        var g = io.github.mojolowjo.entropybot.aa.brain.Goals.draft(ask.r(), ask.a().n(), ask.a().prio(), now);
        List<String> pick = new ArrayList<>();
        pick.add("score: " + Math.round(io.github.mojolowjo.entropybot.aa.brain.Goals.score(bb, g)) + " (the order's own score, Goals.score)");
        io.github.mojolowjo.entropybot.aa.brain.Brain.Scored best = null;
        for (var s : tree.brain.lastScored()) if (best == null || s.score() > best.score()) best = s;
        pick.add("brain's best now: " + (best == null ? "none scored yet" : best.d().id + " score " + Math.round(best.score()) + (best.skip() != null ? " (" + best.skip() + ")" : ""))
                + "; the full rank of a draft order is not computed (it is not in the brain's list)");
        List<String> stations = List.of(c.nearby.stationsLine(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.CRAFT), c.nearby.stationsLine(io.github.mojolowjo.entropybot.aa.brain.ItemWorth.SMELT));
        c.nearby.beginNotes();                              // legit sources (0.39.z40): each source lookup's seen / buried line
        String out;
        List<String> src;
        try {
            out = io.github.mojolowjo.entropybot.aa.DebugTree.order(bb, g, "want " + arg, this::sourceBlocksOf, pick, stations);
        } finally {
            src = c.nearby.endNotes();
        }
        StringBuilder sb = new StringBuilder(out);
        if (src.isEmpty()) sb.append("\n  sources: no block source looked up");
        for (String s : src) sb.append("\n  ").append(s);
        return sb.toString();
    }

    private String debugManual(String verb, String arg) {
        String a = arg == null ? "" : arg.trim();
        String head = "aa debug " + verb + " " + a + " " + io.github.mojolowjo.entropybot.aa.DebugTree.DRY + "\n";
        var man = io.github.mojolowjo.entropybot.aa.AaManual.of(bb);
        if (verb.equals("do")) {
            if (a.equals("none")) return head + "would: clear aa do (now: " + (man.doRung == null ? "none" : man.doRung) + ")";
            String id = io.github.mojolowjo.entropybot.aa.AaManual.rungId(a);
            if (id == null) return doUsage();
            Node n = ownTask();
            return head + "would: " + id + " runs now; the other rungs wait until it ends" + (n != null ? "; my task " + n.id + " would stop" : "; no task of mine to stop")
                    + (man.skipped.contains(id) ? "; it is skipped this run now and would come back" : "");
        }
        if (a.isEmpty()) return useUsage();
        String rung = currentRung();
        io.github.mojolowjo.entropybot.aa.Need r = null;
        for (var x : io.github.mojolowjo.entropybot.aa.Need.all(tree.ladder)) if (x.id.equals(rung)) r = x;
        if (r != null && r.picker() == null) return oneOption(rung);
        return head + "would: " + (rung == null ? "the next rung that picks" : rung) + " run \"" + a.toLowerCase(java.util.Locale.ROOT) + "\" if it is a ranked option"
                + (rung != null && ownTask() != null ? "; its task would stop and pick again" : "") + (r != null ? "; options now: " + r.options() : "");
    }

    private static String doUsage() { return "usage: aa do <need>|none - needs: " + String.join(", ", io.github.mojolowjo.entropybot.aa.AaManual.NEEDS); }

    private static String useUsage() { return "usage: aa use <option> (an option of the current rung, as aa why names it, e.g. pillar, smelt here)"; }

    private static String oneOption(String rung) { return rung + " has one option (its plan): nothing to choose"; }

    /**
     * The owner's one-shot order (aa scan, aa eat, aa restore, aa deposit <item> <n>): its typed steps on the one step runner
     * (StepRun, the same hands as AA's options); busy while a run holds the runner.
     */
    String order(String name, List<io.github.mojolowjo.entropybot.aa.moves.Step> steps) {
        readTaskEndBefore("aa " + name);
        String err = c.stepRun.start("owner " + name, steps, "aa " + name);
        // runner ownership: not the brain's task's run. Review 4, checked in StepRun.start / Steps.start: a busy runner took
        // nothing and is not marked; a start that failed at its first step DID replace the run in the runner (its reason
        // and phase are the failed order's), so it is marked, named as failed: the task's end, read just above where it
        // was still there to read, is never read from the failed order's steps
        if (io.github.mojolowjo.entropybot.aa.core.RunnerOwner.took(err)) runner.otherStarts(io.github.mojolowjo.entropybot.aa.core.RunnerOwner.named("aa " + name, err));
        if (err != null) return "aa " + name + ": " + err;
        c.stepRun.reportTo = c.lastFrom != null ? c.lastFrom : c.owner();     // 0.39.z24: its end is whispered
        LOG.info("[entropybot] aa: owner order {}: {}", name, io.github.mojolowjo.entropybot.aa.moves.Step.label(steps));
        return "ok: aa " + name + " runs (" + io.github.mojolowjo.entropybot.aa.moves.Step.label(steps) + "; aa status shows it)";
    }

    /** aa want strip <ore|ore,ore|any> [<y>] [<heading>]: an owner order whose one step is the fork's strip mine. */
    private String wantStrip(String arg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return "error: no world";
        String[] err = new String[1];
        var s = StripStep.resolve(arg, mc.player, catalog(mc), err);
        if (s == null) return "aa want: " + err[0];
        StripStep.wire();
        String resume;
        try {
            var saved = StripStep.load(s);
            resume = saved == null || !saved.started() ? "fresh tunnel" : "resumes at " + saved.blocks() + " blocks dug from " + saved.x() + " " + saved.y() + " " + saved.z();
        } catch (RuntimeException e) {
            return "aa want: error: " + e.getMessage();
        }
        var g =io.github.mojolowjo.entropybot.aa.brain.Goals.addStrip(bb, s, 0, io.github.mojolowjo.entropybot.aa.brain.GameClock.ms());
        tree.brain.failures.forget(g.id());
        tree.brain.remove(g.id(), "aa want strip again");
        tree.brain.add(io.github.mojolowjo.entropybot.aa.AaDesires.ownerGoal(g));
        LOG.info("[entropybot] aa: owner goal {}", s.text());
        return "ok: goal " + s.text() + " (" + s.ores().size() + " ore blocks; " + resume + "; aa cancel strip to end it)" + (on() ? "" : " (aa is off: aa on to work on it)");
    }

    /** aa cancel <thing|all>. */
    /**
     * aa drop &lt;item&gt; [n|all] (owner 2026-11-13: "i want drop to be physically dropping items, and then cancel can replace
     * what drop was"): the bag's items thrown on the floor with the inventory menu's THROW click (Storage.drop: inventory and
     * hotbar, never armor). {@code aa drop all} throws the whole bag (owner: "no need for the refusal of a drop all").
     * What the bag holds for a -d order's deposit stays ("it should not drop -d items for now"; DropPlan, said in the answer).
     */
    String dropItems(String arg) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return "error: no player in a world";
        var carried = io.github.mojolowjo.entropybot.gui.GuiCore.carried(new io.github.mojolowjo.entropybot.gui.McMenu(p));
        DropPlan plan = DropPlan.of(arg, carried, io.github.mojolowjo.entropybot.aa.brain.Goals.kept(bb, null, null));
        if (plan.err() != null) return plan.err();
        long dropped = 0;
        List<String> said = new ArrayList<>();
        for (var e : plan.drops().entrySet()) {
            int n = Crafting.throwItems(p, e.getKey(), e.getValue());
            dropped += n;
            if (n > 0) said.add(n + " " + io.github.mojolowjo.entropybot.aa.brain.Thing.path(e.getKey()));
        }
        String what = said.size() > 4 ? dropped + " items of " + said.size() + " kinds" : String.join(", ", said);     // structural: a short answer
        String r = (dropped > 0 ? "ok: dropped " + what : "ok: nothing to drop") + plan.heldText();
        LOG.info("[entropybot] aa drop {}: {}", arg, r);
        return r;
    }

    String cancel(String arg) {
        var goals = io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb);
        String w = arg == null ? "" : arg.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "_");
        if (w.isEmpty()) return "usage: aa cancel <thing>|all";
        var builds = io.github.mojolowjo.entropybot.aa.brain.Blueprint.of(bb);
        List<String> gone = new ArrayList<>();
        // 0.39.z61 (ruling 1 option c): a finished order's items stay safe from pillaring until aa cancel names it (or all)
        var fin = io.github.mojolowjo.entropybot.aa.brain.Goals.finished(bb);
        for (var f : new ArrayList<>(fin)) {
            if (!w.equals("all") && !f.key.equals(w) && !f.key.endsWith(":" + w) && !f.ids.contains(w.contains(":") ? w : "minecraft:" + w)) continue;
            fin.remove(f);
            gone.add("finished " + f.key + " (its items may be placed again)");
        }
        if (goals.isEmpty() && builds.isEmpty() && gone.isEmpty() && lineDeposits.owed().isEmpty()) return "no owner goals";
        for (var b : new ArrayList<>(builds)) {              // B7: builds by name
            if (!w.equals("all") && !b.name.equals(w)) continue;
            builds.remove(b);
            tree.brain.remove(b.id(), "aa cancel");        // halts its running task too
            SchematicBuild.LOADED.remove(b.name);
            SchematicBuild.LAST_STOP.remove(b.name);
            SchematicBuild.FAILS.remove(b.name);
            gone.add("build " + b.name);
        }
        for (var g : new ArrayList<>(goals)) {
            if (g.depositGoal) continue;                    // the line's deposit: below
            boolean hit = w.equals("all") || g.r.key().equals(w) || g.r.key().endsWith(":" + w) || g.r.word().trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "_").equals(w)
                    || g.r.ids().contains(w.contains(":") ? w : "minecraft:" + w);
            if (!hit) continue;
            goals.remove(g);
            tree.brain.remove(g.id(), "aa cancel");
            gone.add(g.r.key());
            // deposit-kept (owner 2026-11-13): a dropped -d order leaves its line; the orders that ended before it still deposit
            if (bb.in != null && bb.in.bag != null) depositSaid(lineDeposits.dropped(g, bb.in.bag, mainChestAt()));
        }
        // merge review 2026-11-25 (2): a line a drop made due gets its deposit goal on the next goals pass, not up to 10 s later
        if (!lineDeposits.owed().isEmpty()) knownDue = true;
        // deposit-goal stage 4: aa cancel deposit (or all, after the orders: their drops may make a line due) ends the
        // line's deposit - its run halted, the put on its way not counted as in the chest, every owed order marked missed
        // (LineDeposits.gone false: a wake takes nothing off its amount) and the items free; then the goal leaves. Said
        var dg = io.github.mojolowjo.entropybot.aa.brain.Goals.depositGoal(bb);
        if ((dg != null || !lineDeposits.owed().isEmpty()) && (w.equals("all") || w.equals(io.github.mojolowjo.entropybot.aa.brain.Goals.DEPOSIT_KEY))) {
            String owed = io.github.mojolowjo.entropybot.aa.moves.Step.Deposit.onlyText(lineDeposits.owed());
            if (dg != null) tree.brain.remove(dg.id(), "aa cancel");        // halts its running task too
            putSaid(put.dropped("aa cancel deposit"));
            lineDeposits.gone(false);
            if (dg != null) goals.remove(dg);
            LOG.info("[entropybot] aa: the line's deposit cancelled ({}): its items are free, its orders not counted as deposited", owed.isEmpty() ? "nothing owed" : owed);
            gone.add("the line's deposit" + (owed.isEmpty() ? "" : " (" + owed + ", now free in the bag)"));
        }
        if (gone.isEmpty()) {
            List<String> keys = new ArrayList<>();
            for (var g : goals) keys.add(g.r.key());
            for (var b : builds) keys.add(b.name);
            return "no goal " + w + " (goals: " + String.join(", ", keys) + ")";
        }
        LOG.info("[entropybot] aa: dropped goals {}", gone);
        return "ok: dropped " + String.join(", ", gone);
    }

    /** aa goals: each goal with its count, score and next step, then the top ideas. */
    String goalsText() {
        var goals = io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb);
        List<String> out = new ArrayList<>();
        for (var g : goals) out.add(io.github.mojolowjo.entropybot.aa.brain.Goals.line(bb, g, scoreOf(g.id())));
        for (var b : io.github.mojolowjo.entropybot.aa.brain.Blueprint.of(bb)) out.add("build " + io.github.mojolowjo.entropybot.aa.brain.Blueprint.line(bb, b, scoreOf(b.id())));
        List<String> fin = new ArrayList<>();          // 0.39.z61 (ruling 1 option c): met orders whose items are never pillared
        for (var f : io.github.mojolowjo.entropybot.aa.brain.Goals.finished(bb)) fin.add(f.key + " " + f.n);
        if (!fin.isEmpty()) out.add("finished, kept from pillaring (aa cancel <thing> lets them go): " + String.join(", ", fin));
        out.addAll(depositHeldLines());                 // parked-holds: which order holds a line's deposit
        return "owner goals" + (out.isEmpty() ? ": none (aa want <thing> [n] [high|low] | aa build <name> here)" : " (" + out.size() + "):\n" + String.join("\n", out))
                + "\n" + ideasLine();
    }

    /**
     * deposit-goal stage 4: aa why deposit - what the line's deposit owes (LineDeposits.owed, the one store), its goal's
     * line (Goals.line: score, next step or park with its reasons), whether a put is on its way, and the holds.
     */
    String depositWhy() {
        var owed = lineDeposits.owed();
        var g = io.github.mojolowjo.entropybot.aa.brain.Goals.depositGoal(bb);
        List<String> out = new ArrayList<>();
        String chest = switch (io.github.mojolowjo.entropybot.aa.brain.MainChest.of(bb)) {
            case io.github.mojolowjo.entropybot.aa.brain.MainChest.None n -> "none (" + n.why() + ")";
            case io.github.mojolowjo.entropybot.aa.brain.MainChest.NotLoaded n -> n.at() + " (" + n.why() + ")";
            case io.github.mojolowjo.entropybot.aa.brain.MainChest.Known k -> k.at();
            case io.github.mojolowjo.entropybot.aa.brain.MainChest.Held h -> h.at() + " (held: " + h.why() + ")";
        };
        out.add("the line's deposit: " + (owed.isEmpty() ? "nothing owed" : "owes " + io.github.mojolowjo.entropybot.aa.moves.Step.Deposit.onlyText(owed))
                + " | main chest: " + chest + (put.on() ? " | a put is on its way" : ""));
        out.add(g == null ? "no deposit goal" + (owed.isEmpty() ? "" : " yet (the goals pass adds it)") : io.github.mojolowjo.entropybot.aa.brain.Goals.line(bb, g, scoreOf(g.id())));
        out.addAll(depositHeldLines());
        return String.join("\n", out);
    }

    /** parked-holds: aa goals / aa why - one line per stopped order that holds its line's deposit (LineDeposits.held, the one store). */
    List<String> depositHeldLines() {
        return lineDeposits.held(io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb), bb.in == null ? null : bb.in.bag);
    }

    /** "goals: iron_ore 0/5 70" for aa status (empty when none). */
    String goalsLine() {
        var goals = io.github.mojolowjo.entropybot.aa.brain.Goals.of(bb);
        var builds = io.github.mojolowjo.entropybot.aa.brain.Blueprint.of(bb);
        if (goals.isEmpty() && builds.isEmpty()) return "goals: none";
        List<String> out = new ArrayList<>();
        for (var g : goals) out.add(g.r.key() + " " + io.github.mojolowjo.entropybot.aa.brain.Goals.have(io.github.mojolowjo.entropybot.aa.brain.Goals.free(bb, g), g) + "/" + g.n + " " + scoreOf(g.id()));
        for (var b : builds) out.add("build " + b.name + (b.scan == null ? " (not scanned)" : " layer " + Math.min(b.scan.layer + 1, b.scan.layers) + "/" + b.scan.layers + " " + b.scan.placed + "/" + b.scan.total) + " " + scoreOf(b.id()));
        return "goals: " + String.join(", ", out);
    }

    private String scoreOf(String id) {
        for (var s : tree.brain.lastScored())
            if (s.d().id.equals(id)) return "score " + Math.round(s.score()) + (s.skip() != null ? " (" + s.skip() + ")" : "")
                    + (tree.brain.runningDesire() == s.d() ? " running" : "");
        return "score - (not scored yet)";
    }

    String wantsLine() { return io.github.mojolowjo.entropybot.aa.AaDesires.wantsLine(bb, tree.brain.lastScored()); }

    /** aa stats: measured runs, the tech tree and its ideas. */
    String statsText() {
        return runsText() + "\n" + tree.brain.stats.text() + "\n" + io.github.mojolowjo.entropybot.aa.AaDesires.ideasLine(bb, 8) + (treeError != null ? "\n!! " + treeError : "");
    }

    private boolean miningTiersWarned;

    /** AA_ROUND4 C: the pickaxe tier each block needs; retried every minute until the tags are there (until then the old table, said in aa why). */
    private void loadMiningTiers() {
        if (io.github.mojolowjo.entropybot.aa.brain.MiningTiers.ready() || bb.fact(io.github.mojolowjo.entropybot.aa.AaDesires.TECH_FACT) == null) return;
        try {
            var book = currentLootBook();
            var mt = MiningTierSource.read(book != null && book.ready() ? book : null);
            io.github.mojolowjo.entropybot.aa.brain.MiningTiers.use(mt);
            List<io.github.mojolowjo.entropybot.aa.brain.ToolGroup.Tier> gameTiers = new ArrayList<>();       // the game's own tier enum: name, speed, attack bonus
            for (net.minecraft.world.item.Tiers t : net.minecraft.world.item.Tiers.values()) gameTiers.add(new io.github.mojolowjo.entropybot.aa.brain.ToolGroup.Tier(t.name(), t.getSpeed(), t.getUses()));
            io.github.mojolowjo.entropybot.aa.brain.ToolGroup.use(gameTiers);
            LOG.info("[entropybot] aa: mining tiers from data: {} pickaxes, {} blocks need a tool, drops {} ({} failed)", mt.pickaxes, mt.blocksNeedingTool, mt.dropsRead ? "read (the loot book, from the jars)" : "not loaded yet (the loot book is read in the background; read again when it lands)", mt.dropFailures);
        } catch (RuntimeException e) {
            if (!miningTiersWarned) LOG.warn("[entropybot] aa: mining tier data not read yet - the blocked share uses the old table, retrying every minute: {}", e.toString());
            miningTiersWarned = true;
        }
    }

    String ideasLine() { return io.github.mojolowjo.entropybot.aa.AaDesires.ideasLine(bb, 5); }

    /** The dashboard's live AA tree (fast channel GET /aa), built from the running tree. */
    com.google.gson.JsonObject live() {
        var o = io.github.mojolowjo.entropybot.aa.AaLive.json(tree, bb, on(), io.github.mojolowjo.entropybot.aa.AaLive.switchesV());
        o.add("slow", slow.json(System.currentTimeMillis()));          // AA_STEP3 B: the waiting plan, the Go button's state
        return o;
    }

    /** BRAIN_PLAN B1: the top desires with their scores (aa why / aa status). */
    List<String> brainLines(int n) { return tree.brain.whyLines(n); }

    String brainCounters() { return tree.brain.counters(io.github.mojolowjo.entropybot.aa.brain.GameClock.ms()); }

    List<String> decisions() { return tracer.decisions(); }

    /** state.json's "aa": {on, driver, task, danger}. */
    JsonObject stateBlock() {
        JsonObject o = new JsonObject();
        o.addProperty("on", on());
        if (on()) {
            o.addProperty("driver", tree.driver());
            if (bb.task() != null) o.addProperty("task", bb.task().spec().chain());
            o.addProperty("danger", tree.dangerWhy());
            o.addProperty("status", statusLine());
        o.addProperty("door", io.github.mojolowjo.entropybot.aa.door.Door.text());     // AA_CLEANUP 2
        }
        return o;
    }

    /** check's findings. */
    List<String[]> findings() {
        List<String[]> out = new ArrayList<>();
        if (offReason != null) out.add(new String[]{"aa", "aa " + offReason, "aa on (after a look at the log)"});
        if (on() && tracer.counts.lost > 0) out.add(new String[]{"aalost", "aa lost " + tracer.counts.lost + " task(s) to someone else (a poster not gated)", "aa why"});
        return out;
    }

    /** entropybot/worlds/&lt;world&gt;/aa (per world, like the map: a fresh test copy starts with empty files). */
    private Path dir() {
        return Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().worldRoot().resolve("aa");
    }

    /** 0.36.1 (review 8): the file writes run on one background thread (the JSON text is built on the game thread). */
    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "entropybot-aa-writer");
        t.setDaemon(true);
        return t;
    });
    /** 0.36.2 (review 8): on quit the queued writes still land (the writer is a daemon; the JVM would drop them). */
    static {
        try {
            Runtime.getRuntime().addShutdownHook(new Thread(AaRuntime::flushWrites, "entropybot-aa-flush"));
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] aa: no shutdown flush: {}", e.toString());
        }
    }

    /** Lets the queued writes finish (at most 3 s; each write carries its own path, so a world change is safe). */
    static void flushWrites() {
        try {
            WRITER.submit(() -> { }).get(3, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            LOG.warn("[entropybot] aa: flush of the aa files: {}", e.toString());
        }
    }
    private volatile long writeErrors, lastWriteErrorAt;

    private void snapshot(long now, String driver) {
        long wall = System.currentTimeMillis();        // wall clock: the file's write cadence; now (the game clock) stamps the content
        if (wall - lastSnapshotAt < Tuning.i("aaRuntime.snapshotMs")) return;
        lastSnapshotAt = wall;
        Path d = dir();
        if (d == null) return;
        String json = tracer.snapshot(wall, on(), driver, bb.taskJson(now), bb.in);     // the file's stamp is the wall clock (outside readers); the task ages the game clock
        WRITER.submit(() -> {
            try {
                Files.createDirectories(d);
                Path tmp = d.resolve("snapshot.json.tmp"), f = d.resolve("snapshot.json");
                Files.writeString(tmp, json, StandardCharsets.UTF_8);
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException | RuntimeException e) {
                writeFailed("snapshot", e);
            }
        });
    }

    private void appendDecision(String line) {
        Path d = dir();
        if (d == null) return;
        boolean rewrite = ++decisionLines > 2 * Tracer.KEEP_DECISIONS;
        String text = rewrite ? String.join("\n", tracer.decisions()) + "\n" : line + "\n";
        if (rewrite) decisionLines = tracer.decisions().size();
        WRITER.submit(() -> {
            try {
                Files.createDirectories(d);
                Path f = d.resolve("decisions.jsonl");
                if (rewrite) Files.writeString(f, text, StandardCharsets.UTF_8);      // keep the file short: the last 200 lines
                else Files.writeString(f, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException | RuntimeException e) {
                writeFailed("decisions", e);
            }
        });
    }

    /** The last 5 rows of runs.csv (aa stats). */
    private String runsText() {
        try {
            Path f = runsFile();
            return io.github.mojolowjo.entropybot.aa.brain.RunLedger.statsText(f != null && Files.exists(f) ? Files.readString(f, StandardCharsets.UTF_8) : "", 5);
        } catch (IOException | RuntimeException e) {
            return "runs: could not read runs.csv: " + e;
        }
    }

    private Path runsFile() { return Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root().resolve("runs.csv"); }

    /** AA round 2 C: appends this run's row to entropybot/runs.csv (header once). A no-op when no run is open. Never throws. */
    void appendRun() {
        if (runStartMs < 0) return;
        long start = runStartMs;
        runStartMs = -1;
        try {
            Path f = runsFile();
            if (f == null) return;
            Minecraft mc = Minecraft.getInstance();
            String diff = mc.level == null ? "?" : mc.level.getDifficulty().getKey();
            String world = Core.INSTANCE.files().worldRoot().getFileName().toString();
            var r = new io.github.mojolowjo.entropybot.aa.brain.RunLedger.Row(Core.INSTANCE.version(), world, diff,
                    runMarks.stoneMin(), runMarks.tableFurnaceMin(), runMarks.ironMin(), runPicks,
                    tracer.counts.switches - runSwitches0, tracer.counts.pointless - runPointless0, tracer.counts.preempts - runPreempts0,
                    runStuckHalts, runDeaths, runMarks.foodEvents(), (io.github.mojolowjo.entropybot.aa.brain.GameClock.ms() - start) / 60000.0);  // structural: milliseconds per minute
            boolean has = Files.exists(f) && Files.size(f) > 0;
            String text = io.github.mojolowjo.entropybot.aa.brain.RunLedger.append(has, r);
            WRITER.submit(() -> {
                try {
                    Files.createDirectories(f.getParent());
                    Files.writeString(f, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException | RuntimeException e) {
                    writeFailed("runs.csv", e);
                }
            });
            LOG.info("[entropybot] aa: run row -> runs.csv ({} min)", String.format(java.util.Locale.ROOT, "%.1f", r.totalMin()));
        } catch (IOException | RuntimeException e) {
            writeFailed("runs.csv", e);
        }
    }

    private void writeFailed(String what, Exception e) {
        writeErrors++;
        long now = System.currentTimeMillis();
        if (now - lastWriteErrorAt > Tuning.i("aaRuntime.writeErrorMs")) {
            lastWriteErrorAt = now;
            LOG.warn("[entropybot] aa: {} write failed ({} so far): {}", what, writeErrors, e.toString());
        }
    }
}

