package io.github.mojolowjo.entropybot.nav.drive;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.baritone.CostAdvisorHook;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.nav.price.PathMemory;
import io.github.mojolowjo.entropybot.nav.price.PriceConfig;
import io.github.mojolowjo.entropybot.nav.price.PriceQueue;
import io.github.mojolowjo.entropybot.nav.price.PriceStamp;
import io.github.mojolowjo.entropybot.nav.price.PriceWorld;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import io.github.mojolowjo.entropybot.nav.world.LiveBlockView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.file.Path;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * todo 2: our nav's pricing in the live game ({@code nav.price} 1) - the {@link PriceQueue}, its {@link PriceWorld} (the
 * player's start, the live blocks, the walk's own rules from {@link WalkRules}) and what feeds it: a tick before the pilot's,
 * chunk loads and block changes. A new level drops every kept answer and running search. The searches run on daemon threads
 * over a {@link LiveBlockView} of their own: the client's chunk storage and block sections are read there without a lock, as
 * Baritone's own searches read them. Game thread but the searches.
 * Pure: no (the adapter; its parts are PriceQueueTest's, OneContextTest's and NavPricedPathTest's). Loader notes: vanilla
 * {@code ClientLevel} / {@code LocalPlayer}; the hooks are NeoForge events and the recorder's ClientLevel mixin (EntropyBot).
 */
public final class NavPricing {
    public static final NavPricing INSTANCE = new NavPricing();
    private static final Logger LOG = LogUtils.getLogger();
    private static final int STATUS_TICKS = 1200;                             // structural: a status line a minute at most

    /** The planner's walks are priced by our nav. */
    public static boolean on() { return Tuning.i("nav.price") != 0; }

    /** Which priced walks ended "no route" (counted for either pricer). */
    public final PricedWalks walks = new PricedWalks();

    private final Live world = new Live();
    private PriceQueue queue;
    private Object level;
    private long offered, offersTaken;
    private String lastStatus = "";
    private int statusIn = STATUS_TICKS;
    private final AtomicLong cpuNs = new AtomicLong();

    private NavPricing() {}

    /** The queue the asks go to (made on the first ask). Game thread. */
    public PriceQueue queue() {
        if (queue == null) queue = new PriceQueue(world, PriceConfig.defaults());
        return queue;
    }

    /** Once a client tick, before the pilot's: searches landed and queued ones started; a new level or the switch off drops all. */
    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != level) {
            level = mc.level;
            walks.clear();
            bad.clear("another world");
            if (queue != null) queue.forget();
        }
        if (blacklistOn()) bad.tick(Core.INSTANCE.tick(), keepTicks());
        else bad.clear("nav.blacklist 0");
        if (queue == null) return;
        if (!on()) {
            queue.forget();
            queue = null;
            LOG.info("[entropybot] nav pricing: off (nav.price 0), kept prices dropped");
            return;
        }
        if (mc.player == null || mc.level == null) return;
        queue.tick();
        if (--statusIn <= 0) {
            statusIn = STATUS_TICKS;
            String s = status();
            if (!s.equals(lastStatus)) LOG.info("[entropybot] {}", s);
            lastStatus = s;
        }
    }

    /** "nav pricing: segment searches 12 started, 11 landed, 40312 nodes, 310 ms CPU; priced path walked 4 of 5 trips; no route ...". */
    public String status() {
        long[] c = queue == null ? new long[]{0, 0, 0, 0} : queue.searchCounts();
        return "nav pricing: segment searches " + c[0] + " started, " + c[1] + " landed, " + c[2] + " nodes, " + cpuNs.get() / 1_000_000
                + " ms CPU; the priced path walked on " + offersTaken + " of " + offered + " route parts asked; " + walks.status()
                + (queue == null ? "" : "; " + queue.countdownStatus()) + "; " + bad.status();
    }

    /** A chunk arrived: "chunks not loaded" answers are asked again. */
    public void chunkLoaded(int cx, int cz) {
        if (queue == null || !world.onGameThread()) return;
        try { queue.chunkLoaded(cx, cz); } catch (RuntimeException e) { Quiet.warn("NavPricing.chunkLoaded failed, the kept answers stay until the next ask", e); }
    }

    /** A block changed: a kept path that needed it is dropped. */
    public void blockChanged(BlockPos pos, BlockState now) {
        if (!world.onGameThread()) return;
        PathMemory.Cell cell = io.github.mojolowjo.entropybot.nav.price.PathBuild.cell(pos);
        if (!planned.contains(cell) && !plannedBefore.contains(cell)) bad.blockChanged(pos.getX(), pos.getY(), pos.getZ());
        if (queue == null || Minecraft.getInstance().player == null) return;
        try { queue.blockChanged(BetterBlockPos.from(pos), now); } catch (RuntimeException e) { Quiet.warn("NavPricing.blockChanged failed, the kept paths are checked at the next ask", e); }
    }

    /** The kept priced path to {@code goal} from here on, for a trip's next part. */
    PriceQueue.Offer offer(Goal goal) {
        offered++;
        PriceQueue.Offer o = queue().offer(goal);
        if (o.path() != null) offersTaken++;
        return o;
    }

    /** todo 8: a trip searches its own way: what that search uses, to go with the route it finds (null: the count is off). */
    PathMemory.Stamp stamp() {
        return Tuning.i("nav.priceCountdown") == 0 ? null : queue().stampNow();
    }

    /** todo 8: a trip to {@code goal} goes this way, found by its own search: its price is that way's from now on. */
    void walked(Goal goal, io.github.mojolowjo.entropybot.nav.search.Path route, double[] along, PathMemory.Stamp stamp) {
        if (stamp != null && queue().walked(goal, route, along, stamp)) LOG.info("[entropybot] nav pricing: the walk to {} is priced by its own route now", goal);
    }

    /** todo 8: a move of the trip to {@code goal} failed: the way it was priced by is no price any more. */
    void moveFailed(Goal goal, String why) {
        if (queue != null && Tuning.i("nav.priceCountdown") != 0) queue.moveFailed(goal, why);
    }

    // ---- todo 7b: the stretches where a walk failed ----

    private final RouteBlacklist bad = new RouteBlacklist(s -> LOG.info("[entropybot] nav: {}", s),
            (goal, why) -> { if (queue != null) queue.badStretch(goal, why, !why.startsWith("gone")); });

    private static boolean blacklistOn() { return Tuning.i("nav.blacklist") != 0; }

    private static long keepTicks() { return Math.round(Tuning.get("nav.blacklistS") * 20); }   // structural: seconds to ticks

    /**
     * What the walked route and the one before it break or place themselves: no news about a bad stretch (review: a dig that
     * failed took its own bad stretch off again at the next try, and was never not taken).
     */
    private java.util.Set<PathMemory.Cell> planned = java.util.Set.of(), plannedBefore = java.util.Set.of();

    /** What a search to {@code goal} pays more for. */
    void badOn(Goal goal, Favoring f) { bad.price(goal, f); }

    /** The cells of a route as it starts to be walked, for {@link #routeFailed}; null: nav.blacklist 0. */
    PathMemory.Path<io.github.mojolowjo.entropybot.nav.price.PathBuild.Seen> watch(io.github.mojolowjo.entropybot.nav.search.Path route) {
        plannedBefore = planned;
        planned = blacklistOn() ? queue().planned(route) : java.util.Set.of();
        return blacklistOn() && !route.steps().isEmpty() ? queue().watch(route) : null;
    }

    /**
     * The move at {@code index} of a route to {@code goal} failed. A block ahead that changed since the route was made is not
     * the route's fault: said, no bad stretch. True: a bad stretch was made or is not taken any more.
     */
    boolean routeFailed(Goal goal, io.github.mojolowjo.entropybot.nav.search.Path route, PathMemory.Path<io.github.mojolowjo.entropybot.nav.price.PathBuild.Seen> cells, int index, String why) {
        if (!blacklistOn() || cells == null) return false;
        String changed = queue().changedAhead(cells, index);
        if (changed != null) {
            LOG.info("[entropybot] nav: no bad stretch on the way to {}: a block changed since the route was made ({}); {}", goal, changed, why);
            return false;
        }
        return bad.failed(goal, route, index, why, new RouteBlacklist.Limits(Tuning.i("nav.blacklistAhead"), Tuning.get("nav.badStretchTicks"), keepTicks()), Core.INSTANCE.tick());
    }

    /** How a found route goes past the bad stretches of its goal, or null when it has none. */
    String goes(Goal goal, io.github.mojolowjo.entropybot.nav.search.Path route) { return bad.goes(goal, route); }

    /** A move is not taken any more on the way to {@code goal}. */
    boolean blocks(Goal goal) { return bad.blocks(goal); }

    /** Walks toward {@code goal} that failed by their route in this order. */
    int failsToward(Goal goal) { return bad.fails(goal); }

    /** A new order: what failed before is tried again. */
    public void orderStarted() { bad.clear("a new order"); }

    /** A trip to {@code goal} arrived: its kept path is saved as a route. */
    void arrived(Goal goal) {
        if (queue != null) queue.walkEnded(goal);
    }

    /** Our nav's search threads, for the walk's own search too. */
    Executor executor() { return world.executor(); }

    /**
     * Ticks from the feet to the goal by a route of ours, searched off the game thread (off-baritone step 3): infinity when
     * every way was seen and none leads there, NaN when that is not known. Game thread; null with no player.
     */
    public java.util.concurrent.CompletableFuture<Double> ticksTo(io.github.mojolowjo.entropybot.nav.search.goals.Goal goal) {
        LocalPlayer p = Minecraft.getInstance().player;
        BetterBlockPos from = start();
        if (p == null || from == null) return null;
        LiveRoute r = LiveRoute.of(p, Tuning.i("nav.parkour") != 0, true, true, false, 0);
        r.avoid(goal);
        long ms = Tuning.i("nav.searchMs"), failMs = Tuning.i("nav.searchFailMs");
        return java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            var a = r.plan(from, goal, ms, failMs);
            var path = a.getPath().orElse(null);
            if (path != null && goal.isInGoal(path.getDest().x, path.getDest().y, path.getDest().z)) return path.ticksRemainingFrom(0);
            return a.stop() == io.github.mojolowjo.entropybot.nav.search.Stop.EXHAUSTED ? Double.POSITIVE_INFINITY : Double.NaN;
        }, executor());
    }

    /** Where a search starts now (Baritone's pathStart), or null with no player. */
    public BetterBlockPos start() { return world.start(); }

    /** Our walks may end with the feet in x y z: something they walk on under it, room for the body (the game thread; off-baritone 2c). */
    public boolean stands(int x, int y, int z) { return world.stands(x, y, z); }

    /** Why our walks would not break the block at x y z (a fluid beside it, an unsupported falling block ...), or null (the game thread; off-baritone step 4). */
    public String noBreak(int x, int y, int z) { return world.noBreak(x, y, z); }

    /** The live game as the pricing reads it. */
    private final class Live implements PriceWorld {
        private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        private final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "entropybot-nav-price");
            t.setDaemon(true);
            return t;
        });
        /** The game thread's own view (never a search's), its chunk forgotten each tick. */
        private LiveBlockView view;
        private ClientLevel viewOf;
        private long viewTick = -1;

        private static boolean parkour() { return Tuning.i("nav.parkour") != 0; }
        private static boolean hands() { return Tuning.i("nav.hands") != 0; }

        @Override public boolean onGameThread() { return Minecraft.getInstance().isSameThread(); }

        private MoveDriver.Body body(LocalPlayer p) {
            return new MoveDriver.Body(p.getX(), p.getY(), p.getZ(), 0, 0, 0, p.onGround(), false, 0, 0);
        }

        @Override public BetterBlockPos start() {
            LocalPlayer p = Minecraft.getInstance().player;
            return p == null || Minecraft.getInstance().level == null ? null : WalkRules.start(rules(), view(), body(p));
        }

        boolean stands(int x, int y, int z) {
            BlockRules r = rules();
            BlockView v = view();
            return v != null && r.canWalkOn(v, x, y - 1, z) && r.canWalkThrough(v, x, y, z) && r.canWalkThrough(v, x, y + 1, z);
        }

        String noBreak(int x, int y, int z) {
            BlockView v = view();
            return v == null ? "no world" : rules().avoidBreakingWhy(v, x, y, z, v.get0(x, y, z));
        }

        @Override public BetterBlockPos feet() {
            LocalPlayer p = Minecraft.getInstance().player;
            return p == null ? null : body(p).feet();
        }

        @Override public Object world() { return Minecraft.getInstance().level; }

        private Priced priced(BlockView v) {
            LocalPlayer p = Minecraft.getInstance().player;
            BodySnapshot b = LiveRoute.body(p);
            SearchContext c = WalkRules.context(v, b, p.getHealth(), new CostAdvisorHook.Ours(), parkour(), hands(), hands(), io.github.mojolowjo.entropybot.commands.AirLive.budget(p));
            return new Priced(c, PriceStamp.of(c, b, WalkRules.stamp(c)));
        }

        @Override public Priced context() { return priced(new LiveBlockView((ClientLevel) Minecraft.getInstance().player.level())); }

        @Override public PathMemory.Stamp stampNow() { return priced(view()).stamp(); }

        @Override public BlockView view() {
            ClientLevel now = Minecraft.getInstance().level;
            if (view == null || viewOf != now) {
                view = new LiveBlockView(now);
                viewOf = now;
            }
            long t = Core.INSTANCE.tick();
            if (t != viewTick) {
                view.reset();
                viewTick = t;
            }
            return view;
        }

        @Override public BlockRules rules() { return WalkRules.rules(parkour(), hands(), hands()); }

        @Override public void favour(Goal goal, Favoring f) {
            WalkRules.hazards(f);
            badOn(goal, f);
        }

        @Override public boolean ownWay(Goal goal) { return bad.has(goal); }

        @Override public int offRouteBlocks() { return Tuning.i("nav.priceCountdown") == 0 ? 0 : Tuning.i("nav.offRouteBlocks"); }

        @Override public int offRouteTicks() { return Tuning.i("nav.offRouteTicks"); }

        @Override public Executor executor() {
            return r -> pool.execute(() -> {
                long t0 = threads.getCurrentThreadCpuTime();
                try { r.run(); } finally { cpuNs.addAndGet(threads.getCurrentThreadCpuTime() - t0); }
            });
        }

        @Override public Path routesDir() {
            var files = Core.INSTANCE.files();
            ClientLevel now = Minecraft.getInstance().level;
            return files == null || now == null ? null : files.worldRoot().resolve("nav").resolve("routes").resolve(Guard.dimOf(now).replace(':', '_').replace('/', '_'));
        }

        @Override public void debug(String line) { LOG.debug("[entropybot] {}", line); }

        @Override public void say(String line) { LOG.info("[entropybot] {}", line); }
    }
}
