package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Car;
import io.github.mojolowjo.entropybot.cave.MineRules;
import io.github.mojolowjo.entropybot.nav.drive.DriveLive;
import io.github.mojolowjo.entropybot.nav.drive.NavPricing;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBesideBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalComposite;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalNear;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalReachBlock;
import io.github.mojolowjo.entropybot.take.DropPlan;
import io.github.mojolowjo.entropybot.take.TakeFails;
import io.github.mojolowjo.entropybot.take.TakePlan;
import io.github.mojolowjo.entropybot.take.TakePlan.End;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Off-baritone step 4: one job that breaks named blocks and picks up what falls - a tree, a vein, a patch of stone, one table,
 * a list of cells. What can be broken from here is broken, block after block, with no search between; else our nav walks to a
 * place that sees one of the next cells, or digs beside one, whichever is quicker; the search weighs that, no rule does. The
 * drops of its blocks belong to it. It never goes for a block that was not named or does not touch one that was.
 *
 * <p>Every end has a kind and a reason ({@link End}); a cell given up is remembered ({@link TakeFails}) so no step and no plan
 * tries it again until something near it changes. One runs at a time. Game thread only. The deciding is in {@link TakePlan} and
 * {@link DropPlan} (JUnit). Loader notes: vanilla client reads ({@code Level#getBlockState}, {@code Level#clip}, item entities).
 */
public final class TakeBlocks {
    private static final Logger LOG = LogUtils.getLogger();

    /**
     * The job.
     *
     * @param mode      how the named cells grow ({@link TakePlan.Mode})
     * @param cells     the named cells, the first one first
     * @param set       the blocks it is for
     * @param got       what the bag has of the wanted items (null: nothing is counted, every cell is taken)
     * @param want      how many more of them the job is for
     * @param drops     the items it picks up (null: whatever falls near its blocks while it runs)
     * @param wantDrops a block that gives nothing without the right tool is not broken without it
     * @param places    the walks may place blocks
     * @param label     its name in the lines
     */
    public record Job(TakePlan.Mode mode, List<int[]> cells, Predicate<BlockState> set, ToIntFunction<LocalPlayer> got, int want,
                      Predicate<ItemStack> drops, boolean wantDrops, boolean places, String label) {}

    private enum State { PICK, BREAK, WALK, DROPS, OVER }

    private static final int WALK_CELLS = 32;                                  // structural: the cells one walk is searched for at once
    private static final int REACH_CELLS = 4;                                  // structural: the nearest of them whose every stand in sight is worked out (a sight ray each, on the game thread)
    private static final double EYE = 1.62;                                    // game fact: eye height
    private static final int TPS = 20;                                         // game fact: ticks a second
    private static final int TRIES = 2;                                        // structural: a break or a walk that did not come off is tried once more
    private static final int DROP_WAIT = 20;                                   // game fact, about: a broken block's item is there and has fallen a block within a second
    private static final int PICK_TICKS = 12;                                  // game fact: an item can be picked up 10 ticks after it fell out

    private static final double GO_R = 2.5, PICK_R = 1.5;                       // structural: a drop this near is fetched on the way; nearer, the game picks it up by itself
    private static final int GAME_BREAK = 30;                                  // game fact: hardness times 30 over the tool's speed is a break in ticks

    private static TakeBlocks current;

    private final Job job;
    private final Predicate<int[]> allowed;
    private final String dim;
    private final Level level;
    private final TakePlan plan;
    private final long start = Core.INSTANCE.tick();
    private final int got0;
    private final MineRules.VeinWatch watch = new MineRules.VeinWatch();
    private final Map<Long, Integer> tries = new HashMap<>();
    private final List<int[]> brokenAt = new ArrayList<>();
    /** The drops it could not get: they count for nothing and are not tried again in this job. */
    private final Set<Integer> leftDrops = new HashSet<>();
    /** The cells the running walk was searched for with every place in sight of them. */
    private List<int[]> sighted = List.of();
    private boolean onTheWay;
    private State state = State.PICK;
    private End end;
    private String why;
    private GoalWalk walk;
    private int[] target;
    private boolean oneOnly;
    private int walkTries;
    private long noSightSince = -1, lastBreak = Long.MIN_VALUE / 2;
    private DropPlan dropPlan;
    private DropPlan.Drop drop;
    private int dropTry;
    private long dropAt = -1;
    private long lastTick = Core.INSTANCE.tick();
    private long walkTicks, breakTicks, dropTicks, idealTicks;

    private TakeBlocks(LocalPlayer p, Job job, Predicate<int[]> allowed) {
        this.job = job;
        this.allowed = allowed;
        this.level = p.level();
        this.dim = Storage.dim();
        this.got0 = job.got() == null ? 0 : job.got().applyAsInt(p);
        lookAtTools(p);
        int max = job.mode() == TakePlan.Mode.PATCH ? Math.max(1, job.want()) : Tuning.i("take.treeMax");
        this.plan = new TakePlan(job.mode(), job.cells(), this::wanted, max);
    }

    /**
     * Starts the job (one that runs ends STOPPED). {@code allowed}: the owner's areas and fair play for a cell. The first
     * {@link #poll} does the first thing.
     */
    static TakeBlocks start(LocalPlayer p, Job job, Predicate<int[]> allowed) {
        if (current != null) current.stop("replaced by " + job.label());
        var b = Jobs.baritone();
        if (b != null && !Jobs.baritoneIdle(b)) Jobs.cancelBaritone(b);
        if (job.cells().isEmpty()) throw new IllegalArgumentException("a take of no cells: " + job.label());
        TakeBlocks t = new TakeBlocks(p, job, allowed);
        current = t;
        LOG.info("[entropybot] take: {} - {} cell(s), {} known so far, from {}", job.label(), job.mode().name().toLowerCase(Locale.ROOT), t.plan.leftCount(), Jobs.fmt(Jobs.here(p)));
        return t;
    }

    /** Off-baritone step 7: only picks up - the items of {@code drops} that fell round {@code at} (an animal that died there). Nothing is broken for the job itself. */
    static TakeBlocks pickUp(LocalPlayer p, int[] at, Predicate<ItemStack> drops, String label) {
        TakeBlocks t = start(p, new Job(TakePlan.Mode.CELLS, List.of(), st -> false, null, 0, drops, false, false, label), q -> false);
        t.brokenAt.add(at.clone());
        t.lastBreak = Core.INSTANCE.tick();
        t.toDrops(t.lastBreak);
        return t;
    }

    /** Fair play and the owner's areas for a cell: an ore must have been seen (the lookups' own rule), and work there allowed. */
    static Predicate<int[]> allowed(Commands c, Level level) {
        String dim = Storage.dim();
        return q -> c.workAllowed(dim, q[0], q[1], q[2]) && (!isOre(level.getBlockState(new BlockPos(q[0], q[1], q[2]))) || Mining.fairOk(dim, q[0], q[1], q[2]));
    }

    /** The ore pass's own test. */
    static boolean isOre(BlockState st) {
        return io.github.mojolowjo.entropybot.cave.OreSpec.oreId(BuiltInRegistries.BLOCK.getKey(st.getBlock()).toString()) || st.is(net.neoforged.neoforge.common.Tags.Blocks.ORES);
    }

    /** A take gave this cell up, and nothing near it has changed since. */
    static boolean gaveUp(String dim, int[] c) { return TakeFails.LIVE.why(dim, c[0], c[1], c[2]) != null; }

    /** The kinds of tools in the bag now, for {@link TakeFails}: a new kind lets the cells given up be tried again. */
    static void lookAtTools(LocalPlayer p) { TakeFails.LIVE.tools(tools(p)); }

    /** The nearest cell of {@code set} within {@code r} of the feet that may be taken; null: none. */
    static int[] nearest(LocalPlayer p, java.util.Set<net.minecraft.world.level.block.Block> set, int r, Predicate<int[]> allowed) {
        int[] f = Jobs.here(p), best = null;
        String dim = Storage.dim();
        double bd = Double.MAX_VALUE;
        for (int x = f[0] - r; x <= f[0] + r; x++) for (int y = f[1] - r; y <= f[1] + r; y++) for (int z = f[2] - r; z <= f[2] + r; z++) {
            double d = Jobs.distSq(f, new int[]{x, y, z});
            BlockPos q = new BlockPos(x, y, z);
            if (d >= bd || !p.level().isLoaded(q) || !set.contains(p.level().getBlockState(q).getBlock())) continue;
            int[] c = {x, y, z};
            if (TakeFails.LIVE.why(dim, x, y, z) != null || !allowed.test(c)) continue;
            bd = d;
            best = c;
        }
        return best;
    }

    /** Ends the running job, if any. */
    static void cancelRunning(String why) { if (current != null) current.stop(why); }

    /** The cell the running job is at, or null: for the status lines and the progress watch. */
    static int[] at() { return current == null || current.state == State.OVER ? null : current.target; }

    private Boolean wanted(int x, int y, int z) {
        BlockPos q = new BlockPos(x, y, z);
        if (!level.isLoaded(q)) return null;
        if (!job.set().test(level.getBlockState(q))) return false;
        return (job.mode() == TakePlan.Mode.TOP_DOWN || TakeFails.LIVE.why(dim, x, y, z) == null) && allowed.test(new int[]{x, y, z});   // a dig was asked for by its cells
    }

    /** The kinds of tools in the bag. */
    private static String tools(LocalPlayer p) {
        TreeSet<String> s = new TreeSet<>();
        for (ItemStack i : p.getInventory().items) if (i.has(DataComponents.TOOL)) s.add(BuiltInRegistries.ITEM.getKey(i.getItem()).toString());
        return String.join(",", s);
    }

    End end() { return end; }
    TakePlan.Mode mode() { return job.mode(); }
    String why() { return why; }
    int taken() { return plan.taken(); }
    int left() { return plan.leftCount() + plan.dropped().size(); }
    List<TakePlan.Dropped> dropped() { return plan.dropped(); }
    int got(LocalPlayer p) { return job.got() == null ? 0 : job.got().applyAsInt(p) - got0; }

    /** One tick: RUNNING; DONE when all it was for is taken; FAILED with the kind, the reason and what is left. */
    Car.Status poll(LocalPlayer p) {
        if (state != State.OVER) {
            try {
                if (p.level() != level) finish(End.WORLD_GONE, "the world changed");
                else if (Core.INSTANCE.reflexes.hold()) held();
                else tick(p, Core.INSTANCE.tick());
            } catch (RuntimeException e) {
                LOG.warn("[entropybot] take: {} failed", job.label(), e);
                letGo("error");
                finish(End.ERROR, e + " at " + io.github.mojolowjo.entropybot.Quiet.where(e));
            }
        }
        if (state != State.OVER) return Car.Status.running(job.label() + ": " + status(p));
        return end == End.DONE ? Car.Status.done("ok: " + job.label() + ": " + why) : Car.Status.failed(job.label() + ": " + TakePlan.words(end) + ": " + why);
    }

    /** A danger move or a fight has the body: the button goes up, the clocks stand still. */
    private void held() {
        lastTick = Core.INSTANCE.tick();
        watch.reset();
        if (state == State.BREAK) {
            DriveLive.INSTANCE.stopBreak("held");
            state = State.PICK;
        }
    }

    private String status(LocalPlayer p) {
        String n = plan.taken() + " taken, " + plan.leftCount() + " left" + (job.got() == null ? "" : ", " + got(p) + " of " + job.want() + " in the bag");
        return switch (state) {
            case BREAK -> "breaking " + Jobs.fmt(target) + " (" + n + ")";
            case WALK -> walk == null ? n : walk.status() + " (" + n + ")";
            case DROPS -> "picking up (" + n + ")";
            default -> n;
        };
    }

    /** Ends it STOPPED: the walk and the break stop, the button goes up. */
    void stop(String why) {
        if (state == State.OVER) return;
        letGo(why);
        finish(End.STOPPED, why);
    }

    private void letGo(String why) {
        if (walk != null) walk.cancel(why);
        if (state == State.BREAK) DriveLive.INSTANCE.stopBreak(why);
    }

    private void finish(End e, String text) {
        state = State.OVER;
        end = e;
        String left = plan.droppedText();
        why = text + (left.isEmpty() ? "" : "; " + left);
        if (current == this) current = null;
        LOG.info("[entropybot] take: {} ended: {} - {} | {} blocks, {} s: walking {}, breaking {} (the game's time {}), drops {}", job.label(), TakePlan.words(e), why, plan.taken(),
                s(Core.INSTANCE.tick() - start), s(walkTicks), s(breakTicks), s(idealTicks), s(dropTicks));
    }

    private static String s(long ticks) { return String.format(Locale.ROOT, "%.1f", ticks / (double) TPS); }

    private void tick(LocalPlayer p, long now) {
        long past = now - lastTick;
        lastTick = now;
        int gone = plan.refresh();
        if (gone > 0) { walkTries = 0; oneOnly = false; }
        if (watch.stalled(now, Jobs.here(p), plan.taken(), StepSignalsLive.destroyStage(p), Math.round(TPS * Tuning.get("take.stallS")))) {
            stalled(p, now);
            return;
        }
        switch (state) {
            case PICK -> pick(p, now);
            case BREAK -> { breakTicks += past; breaking(p, now); }
            case WALK -> { walkTicks += past; walking(p, now); }
            case DROPS -> { dropTicks += past; drops(p, now); }
            case OVER -> { }
        }
    }

    /** Nothing moved for take.stallS: the cell it was at is given up, the rest goes on; with none it ends. */
    private void stalled(LocalPlayer p, long now) {
        String quiet = "no progress for " + watch.quietS(now) + " s at " + Jobs.fmt(Jobs.here(p));
        letGo(quiet);
        if (state == State.DROPS) { finish(countMet(p) ? End.DONE : End.NO_PROGRESS, quiet + " picking up"); return; }
        int[] c = target != null && plan.has(target) ? target : nearest(p);
        if (c != null) giveUp(c, End.NO_PROGRESS, quiet);
        watch.reset();
        state = State.PICK;
        if (plan.leftCount() == 0) toDrops(now);
    }

    private boolean countMet(LocalPlayer p) { return job.got() != null && got(p) >= job.want(); }

    /** The bag and what lies there for it make the count: a patch and a counted vein stop; a tree is always finished. */
    private boolean enough(LocalPlayer p, long now) {
        if (job.got() == null || job.mode() == TakePlan.Mode.TREE) return false;
        int n = got(p);
        if (n >= job.want()) return true;
        if (job.drops() != null) for (ItemEntity e : items()) n += e.getItem().getCount();
        return n >= job.want();
    }

    private void pick(LocalPlayer p, long now) {
        if (plan.leftCount() == 0 || enough(p, now)) { toDrops(now); return; }
        if (now - lastBreak < DROP_WAIT && job.got() != null && job.mode() != TakePlan.Mode.TREE && got(p) + 1 >= job.want()) return;   // the last one's drop is not out yet
        if ((job.mode() == TakePlan.Mode.VEIN || job.mode() == TakePlan.Mode.PATCH) && steady(p) && items().stream().anyMatch(i -> onTheWay(p, i))) {
            toDrops(now);
            onTheWay = true;
            return;
        }
        List<int[]> near = plan.left(Jobs.here(p));
        List<int[]> open = new ArrayList<>();
        Map<Long, String> barred = new HashMap<>();
        for (int[] c : near) {
            String no = barred(p, c);
            if (no == null) open.add(c);
            else barred.put(TakePlan.key(c), no);
        }
        if (open.isEmpty()) {
            for (int[] c : near) giveUp(c, noTool(p, c) != null ? End.NO_TOOL : End.NOT_ALLOWED, barred.get(TakePlan.key(c)));
            return;
        }
        if (steady(p)) {
            for (int[] c : open) if (!footing(p, c) && inSight(p, c)) { startBreak(p, c, now); return; }
        } else if (state == State.PICK && walk == null) return;                // in the air: it lands first
        startWalk(p, open);
    }

    /** Why the cell may not be broken now, or null. */
    private String barred(LocalPlayer p, int[] c) {
        String t = noTool(p, c);
        if (t != null || !level.getBlockState(new BlockPos(c[0], c[1], c[2])).getFluidState().isEmpty()) return t;   // a water plant: its water is there already
        return NavPricing.INSTANCE.noBreak(c[0], c[1], c[2]);
    }

    private String noTool(LocalPlayer p, int[] c) {
        if (!job.wantDrops()) return null;
        BlockState st = level.getBlockState(new BlockPos(c[0], c[1], c[2]));
        if (!st.requiresCorrectToolForDrops()) return null;
        for (ItemStack i : p.getInventory().items) if (i.isCorrectToolForDrops(st)) return null;
        return "no tool in the bag gets its drop";
    }

    /** On something, in water or on a ladder: a break may start. */
    private static boolean steady(LocalPlayer p) { return p.onGround() || p.isInWater() || p.onClimbable(); }

    /** The cell is what the bot stands on, and under it nothing would hold it. */
    private boolean footing(LocalPlayer p, int[] c) {
        int[] f = Jobs.here(p);
        return c[0] == f[0] && c[2] == f[2] && c[1] == f[1] - 1 && !holds(c);
    }

    /** The bot may drop into the cell once it is gone: solid and no fluid under it. */
    private boolean holds(int[] c) {
        BlockPos u = new BlockPos(c[0], c[1] - 1, c[2]);
        BlockState st = level.getBlockState(u);
        return st.getFluidState().isEmpty() && st.isFaceSturdy(level, u, Direction.UP);
    }

    private static boolean inSight(LocalPlayer p, int[] c) { return DriveLive.visible(Minecraft.getInstance(), p, new BlockPos(c[0], c[1], c[2])) != null; }

    private void startBreak(LocalPlayer p, int[] c, long now) {
        target = c;
        walk = null;                                                           // what a walk ended at says nothing about the next cell
        noSightSince = -1;
        BlockPos q = new BlockPos(c[0], c[1], c[2]);
        String no = DriveLive.INSTANCE.breakAt(q);
        if (no != null) {
            if (no.contains("the guard refuses")) giveUp(c, End.NOT_ALLOWED, "the guard refuses this block", false);
            return;                                                            // Baritone lets go in a moment: again next tick
        }
        float per = level.getBlockState(q).getDestroyProgress(p, level, q);
        if (per > 0) idealTicks += (long) Math.ceil(1 / per);
        state = State.BREAK;
    }

    private void breaking(LocalPlayer p, long now) {
        var b = DriveLive.INSTANCE.broke();
        if (b == null) return;
        state = State.PICK;
        if (b.ok()) {
            lastBreak = now;
            brokenAt.add(target);
            pick(p, now);                                                      // the next one at once
        } else if (plan.has(target) && tries.merge(TakePlan.key(target), 1, Integer::sum) >= TRIES) giveUp(target, End.NO_PROGRESS, b.why(), false);
    }

    private int[] nearest(LocalPlayer p) {
        List<int[]> l = plan.left(Jobs.here(p));
        return l.isEmpty() ? null : l.get(0);
    }

    private void giveUp(int[] c, End kind, String reason) { giveUp(c, kind, reason, kind != End.NOT_KNOWN); }

    /** Gives a cell up; with {@code keep} every step and the planner know it ({@link TakeFails}): the reason is about the cell, not the moment. */
    private void giveUp(int[] c, End kind, String reason, boolean keep) {
        plan.drop(c, kind, reason);
        oneOnly = false;
        if (keep && !(job.mode() == TakePlan.Mode.TREE && kind == End.NO_WAY)) TakeFails.LIVE.put(dim, c, TakePlan.words(kind) + ": " + reason);
        LOG.info("[entropybot] take: {}: {} given up, {}: {}", job.label(), Jobs.fmt(c), TakePlan.words(kind), reason);
    }

    // ---- the walk ----

    private void startWalk(LocalPlayer p, List<int[]> open) {
        if (walk != null && walk.state() == GoalWalk.State.ARRIVED) {
            // it stands where the walk took it, and no side is in sight
            long now = Core.INSTANCE.tick();
            if (noSightSince < 0) noSightSince = now;
            if (now - noSightSince < Tuning.i("take.noSightTicks")) return;
            noSightSince = -1;
            if (tries.merge(TakePlan.key(open.get(0)), 1, Integer::sum) >= TRIES || walkAsk(open.subList(0, 1)).goal().isInGoal(Jobs.here(p)[0], Jobs.here(p)[1], Jobs.here(p)[2])) {
                walk = null;
                giveUp(open.get(0), End.NO_WAY, "no side in sight from beside it");
                return;
            }
        }
        List<int[]> to = open.subList(0, Math.min(oneOnly ? 1 : WALK_CELLS, open.size()));
        target = to.get(0);
        sighted = to.subList(0, Math.min(REACH_CELLS, to.size()));
        walk = GoalWalk.start(p, walkAsk(to), job.label());
        state = State.WALK;
    }

    private GoalWalk.Ask walkAsk(List<int[]> to) {
        List<Goal> goals = new ArrayList<>();
        for (int i = 0; i < to.size(); i++) {
            BlockPos q = new BlockPos(to.get(i)[0], to.get(i)[1], to.get(i)[2]);
            if (i < REACH_CELLS) {
                GoalReachBlock r = reach(q, holds(to.get(i)));
                if (!r.isEmpty()) goals.add(r);
            }
            goals.add(new GoalBesideBlock(q, holds(to.get(i))));
        }
        return GoalWalk.Ask.to(goals.size() == 1 ? goals.get(0) : new GoalComposite(goals.toArray(new Goal[0]))).hands(true, job.places()).work(workTicks(to.get(0)));
    }

    /** About how long the cell takes to break under water, in ticks: the breath the walk must leave for it when it ends there. */
    private double workTicks(int[] c) {
        LocalPlayer p = Minecraft.getInstance().player;
        BlockPos q = new BlockPos(c[0], c[1], c[2]);
        BlockState st = level.getBlockState(q);
        float speed = 1;
        for (ItemStack i : p.getInventory().items) speed = Math.max(speed, i.getDestroySpeed(st));
        return Math.max(0, st.getDestroySpeed(level, q)) * GAME_BREAK / speed / p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.SUBMERGED_MINING_SPEED);
    }

    /** Every place the bot can stand that has a side of the block in sight and in reach. */
    private GoalReachBlock reach(BlockPos q, boolean onTop) {
        LocalPlayer p = Minecraft.getInstance().player;
        double reach = p.blockInteractionRange() - 0.5;                        // structural: the feet end somewhere in the cell, not at its centre
        return new GoalReachBlock(q, reach, EYE, (x, y, z) -> (onTop || x != q.getX() || z != q.getZ() || y != q.getY() + 1) && LipGoals.standable(level, x, y, z), (x, y, z) -> sees(p, x, y, z, q));
    }

    private boolean sees(LocalPlayer p, int x, int y, int z, BlockPos q) {
        Vec3 eye = new Vec3(x + 0.5, y + EYE, z + 0.5), c = Vec3.atCenterOf(q);
        for (Direction d : Direction.values()) {
            Vec3 face = c.add(d.getStepX() * 0.49, d.getStepY() * 0.49, d.getStepZ() * 0.49);   // structural: just inside a face
            if ((eye.x - c.x) * d.getStepX() + (eye.y - c.y) * d.getStepY() + (eye.z - c.z) * d.getStepZ() <= 0.5) continue;   // structural: that side is turned away
            BlockHitResult r = level.clip(new ClipContext(eye, face, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            if (r.getType() == HitResult.Type.BLOCK && r.getBlockPos().equals(q)) return true;
        }
        return false;
    }

    private void walking(LocalPlayer p, long now) {
        switch (walk.state()) {
            case RUNNING -> {
                if (plan.leftCount() == 0 || enough(p, now)) { walk.cancel("nothing left to walk to"); toDrops(now); }
                else if (!plan.has(target) && walk.waiting()) { walk.cancel("its block is gone"); walk = null; state = State.PICK; }
            }
            case ARRIVED -> { state = State.PICK; pick(p, now); }
            case ENDED -> walkEnded(p, now);
        }
    }

    private void walkEnded(LocalPlayer p, long now) {
        switch (walk.again()) {
            case WAIT -> { watch.reset(); return; }                             // a danger move has the body
            case START -> { walk = null; state = State.PICK; return; }
            case OVER -> { finish(End.STOPPED, walk.end().text()); return; }
            default -> { }
        }
        var e = walk.end();
        walk = null;
        state = State.PICK;
        if (plan.leftCount() == 0) return;
        // where it stands now it may see one: that is no failed walk
        if (steady(p)) for (int[] c : plan.left(Jobs.here(p))) if (barred(p, c) == null && !footing(p, c) && inSight(p, c)) { startBreak(p, c, now); return; }
        List<int[]> near = plan.left(Jobs.here(p));
        switch (e.kind()) {
            case NO_WAY -> { for (int[] c : sighted) if (plan.has(c)) giveUp(c, End.NO_WAY, e.why()); }   // the rest were asked for beside them only: next time
            case NOT_KNOWN -> {
                if (oneOnly || near.size() == 1) giveUp(near.get(0), End.NOT_KNOWN, e.why());
                else oneOnly = true;                                           // the search ran out: once more for the nearest alone
            }
            case WORLD_GONE -> finish(End.WORLD_GONE, e.why());
            default -> { if (++walkTries >= TRIES) { walkTries = 0; giveUp(near.get(0), e.kind() == GoalWalk.Kind.NOT_ALLOWED ? End.NOT_ALLOWED : End.NO_PROGRESS, e.text(), false); } }
        }
    }

    // ---- the drops ----

    private void toDrops(long now) {
        if (walk != null) { walk.cancel("the drops"); walk = null; }
        state = State.DROPS;
        onTheWay = false;
        dropPlan = new DropPlan(now, Math.round(TPS * Tuning.get("take.dropMaxS")), DROP_WAIT);
        drop = null;
    }

    /** The items that fell for this job and still lie there. */
    private List<ItemEntity> items() {
        List<ItemEntity> out = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || brokenAt.isEmpty() && plan.taken() == 0) return out;
        List<int[]> at = brokenAt.isEmpty() ? job.cells() : brokenAt;
        double r = Tuning.get("take.dropR");
        long age = Core.INSTANCE.tick() - start;
        for (var e : mc.level.entitiesForRendering()) {
            if (!(e instanceof ItemEntity i) || !i.isAlive() || leftDrops.contains(i.getId()) || (job.drops() == null ? i.tickCount > age : !job.drops().test(i.getItem()))) continue;
            for (int[] c : at) if (Math.abs(c[0] + 0.5 - i.getX()) <= r && Math.abs(c[1] + 0.5 - i.getY()) <= r && Math.abs(c[2] + 0.5 - i.getZ()) <= r) { out.add(i); break; }
        }
        return out;
    }

    /** A drop near enough to fetch before the next block, and not so near that it comes by itself. */
    private static boolean onTheWay(LocalPlayer p, ItemEntity i) {
        double d = i.distanceTo(p);
        return i.tickCount > PICK_TICKS && i.onGround() && d > PICK_R && d <= GO_R && fits(p, i.getItem());
    }

    private void drops(LocalPlayer p, long now) {
        if (countMet(p) && job.mode() != TakePlan.Mode.TREE) { over(p); return; }
        Map<Integer, ItemEntity> lie = new HashMap<>();
        List<DropPlan.Drop> l = new ArrayList<>();
        for (ItemEntity i : items()) {
            if (onTheWay && (drop == null || drop.id() != i.getId()) && !onTheWay(p, i)) continue;
            lie.put(i.getId(), i);
            l.add(new DropPlan.Drop(i.getId(), new int[]{i.getBlockX(), i.getBlockY(), i.getBlockZ()}, i.distanceTo(p), i.onGround() || i.isInWater(), fits(p, i.getItem())));
        }
        if (drop != null) {
            if (!lie.containsKey(drop.id())) { if (walk != null) walk.cancel("picked up"); drop = null; walk = null; }
            else if (!dropWalk(p, now)) return;
        }
        var n = dropPlan.next(l, now, onTheWay ? Long.MIN_VALUE / 2 : lastBreak);
        switch (n.act()) {
            case WAIT -> { }
            case GO -> {
                drop = n.drop();
                dropTry = 0;
                goDrop(p);
            }
            case FULL -> finish(countMet(p) ? End.DONE : End.BAG_FULL, "bag full: " + n.why());
            case END -> {
                if (n.why() != null) LOG.info("[entropybot] take: {}: drops: {}", job.label(), n.why());
                if (!onTheWay) lie.values().forEach(i -> leftDrops.add(i.getId()));
                over(p);
            }
        }
    }

    private static boolean fits(LocalPlayer p, ItemStack s) { return p.getInventory().getFreeSlot() >= 0 || p.getInventory().getSlotWithRemainingSpace(s) >= 0; }

    /** To beside the drop; still there: into its cell; no way: once more with breaking. */
    private void goDrop(LocalPlayer p) {
        BlockPos q = new BlockPos(drop.cell()[0], drop.cell()[1], drop.cell()[2]);
        Goal g = dropTry == 0 ? new GoalNear(q, 1) : new GoalBlock(q.getX(), q.getY(), q.getZ());   // structural: the game picks up within a block
        walk = GoalWalk.start(p, GoalWalk.Ask.to(g).hands(dropTry == 2, false), job.label() + ", its drop");   // structural: the third try
        dropAt = -1;
    }

    /** True: this drop is done with. */
    private boolean dropWalk(LocalPlayer p, long now) {
        switch (walk.state()) {
            case RUNNING -> { return false; }
            case ARRIVED -> {
                if (dropAt < 0) dropAt = now;
                if (now - dropAt < PICK_TICKS) return false;
                if (dropTry == 0) { dropTry = 1; goDrop(p); return false; }
                leave(Jobs.fmt(drop.cell()) + ": stood at it, not picked up");
            }
            case ENDED -> {
                switch (walk.again()) {
                    case WAIT -> { watch.reset(); return false; }
                    case START -> { goDrop(p); return false; }
                    default -> { }
                }
                if (dropTry < 2) { dropTry = 2; goDrop(p); return false; }     // structural: the last try
                leave(Jobs.fmt(drop.cell()) + ": " + walk.end().text());
            }
        }
        drop = null;
        walk = null;
        return true;
    }

    private void leave(String why) {
        dropPlan.leave(drop.id(), why);
        leftDrops.add(drop.id());
    }

    /** The drops are done: back to the cells when the count is short and some are left, else the end. */
    private void over(LocalPlayer p) {
        boolean met = countMet(p);
        walk = null;
        if (!met && plan.leftCount() > 0) { state = State.PICK; return; }
        String n = plan.taken() + " block(s) taken" + (job.got() == null ? "" : ", got " + got(p) + " of " + job.want());
        if (met) finish(End.DONE, n);
        else if (job.got() == null) finish(plan.none(), n);
        else finish(plan.dropped().isEmpty() ? End.SHORT_NONE_LEFT : plan.none(), n + (plan.dropped().isEmpty() ? ", none left here" : ""));
    }
}
