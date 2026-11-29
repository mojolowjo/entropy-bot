package io.github.mojolowjo.entropybot.baritone;

import io.github.mojolowjo.entropybot.Quiet;

import baritone.pathing.movement.CalculationContext;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.guard.BreakPolicy;
import io.github.mojolowjo.entropybot.guard.BreakPolicy.Intent;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.guard.MixinFlags;
import io.github.mojolowjo.entropybot.guard.PolicyRuntime;
import io.github.mojolowjo.entropybot.guard.PolicyStats;
import io.github.mojolowjo.entropybot.guard.StripSearch;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Mining plan 3.4: the policy's costs into Baritone's A*. Preferred: the fork hook, our Baritone's
 * {@code CalculationContext.costAdvisor} ({@code baritone.pathing.movement.CostAdvisor}: begin / breakMultiplier /
 * placeCost), filled with {@link Direct} (implements the interface: a plain call per ask), or with a {@link Proxy} when the
 * jar lacks that interface (an older or stock Baritone). Fallback: the
 * mixin on {@code breakCostMultiplierAt} / {@code costOfPlacingAt} (GuardMixinCalculationContext), which calls the same
 * two methods here with no token. The ready line, {@code check} and {@code fence rules} say which one runs.
 *
 * <p>Pathfinder thread: snapshot reads and {@code bsi} only; never throws (a throw would make the move impossible in
 * the fork, and is swallowed by the mixin). {@code Double.NaN} = no opinion: Baritone's own rule.
 */
public final class CostAdvisorHook {
    private static final Logger LOG = LogUtils.getLogger();
    private static final double COST_INF = baritone.api.pathing.movement.ActionCosts.COST_INF; // game fact: Baritone ActionCosts.COST_INF, the price of an impossible move

    /**
     * What one calculation holds fixed: captured on the thread that builds the context. AREAS: the areas policy (its
     * keep-out and danger boxes, an immutable snapshot) and the bot's cell at the start (a bot already inside a
     * keep-out box walks out by the shortest way: that box is dear, not impassable, for this calculation).
     */
    public record Token(BreakPolicy.Snapshot snapshot, Intent intent, String dim, BreakPolicy.Where me,
                        io.github.mojolowjo.entropybot.guard.Policy areas, int[] at, int lavaReach, double lavaPenalty,
                        StripSearch.Said said, String noBreakBy) {
        public Token(BreakPolicy.Snapshot snapshot, Intent intent, String dim, BreakPolicy.Where me) {
            this(snapshot, intent, dim, me, null, null, 0, 0, null, null);
        }

        /** The token has keep-out or danger boxes to price (moveMultiplier). */
        boolean boxes() { return areas != null && !(areas.keepOut.isEmpty() && areas.danger.isEmpty()); }
    }

    private static volatile boolean fork, moveHook;
    /** AREAS (owner's default 10.7): the move multiplier inside a danger area; {@code fence danger <n>} sets it. */
    private static volatile double dangerMultiplier = io.github.mojolowjo.entropybot.guard.MoveRules.defaultDanger();

    private CostAdvisorHook() {}

    public static boolean fork() { return fork; }

    /** AREAS: the fork's CostAdvisor has moveMultiplier (keep-out is pathed around); false = command-level keep-out only. */
    public static boolean moveHook() { return moveHook; }

    public static double dangerMultiplier() { return dangerMultiplier; }

    /** Bounds 1..64 (1 = no cost); the old value when out of bounds. */
    public static double setDangerMultiplier(double m) {
        dangerMultiplier = io.github.mojolowjo.entropybot.guard.MoveRules.danger(m, dangerMultiplier);
        return dangerMultiplier;
    }

    /**
     * Once Baritone is loaded: the fork hook when this Baritone has it, else the mixin fallback. Returns the kind.
     * Loader note: our Baritone fork's {@code CalculationContext.costAdvisor} (static, public) is found by reflection
     * because the mod compiles against the stock jar; the Proxy answers whatever methods the fork's interface
     * declares, so an older fork without {@code moveMultiplier} simply never asks (reported, never silent).
     */
    public static String install() {
        PolicyRuntime pr = PolicyRuntime.INSTANCE;
        try {
            Field f = CalculationContext.class.getField("costAdvisor");
            Class<?> iface = f.getType();
            // CPU item 5: the direct advisor (a plain call per ask, the fork says "direct"); the Proxy only when this
            // Baritone lacks the interface the mod compiled against (said once here, rule 7)
            Object adv = null;
            try {
                Object d = new Direct();
                if (iface.isInstance(d)) adv = d;
            } catch (LinkageError e) {
                LOG.info("[entropybot] rules: this Baritone has no CostAdvisor interface to implement ({}) - using the reflective Proxy, slower per ask", e.toString());
            }
            if (adv == null) {
                InvocationHandler h = (proxy, method, args) -> dispatch(method, args);
                adv = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface}, h);
            }
            f.set(null, adv);
            directAdvisor = !Proxy.isProxyClass(adv.getClass());
            fork = true;
            boolean mh;
            try { iface.getMethod("moveMultiplier", Object.class, int.class, int.class, int.class); mh = true; } catch (NoSuchMethodException e) { mh = false; }
            moveHook = mh;
            pr.setHook(mh ? "fork" : "fork-nomove");
            LOG.info("[entropybot] rules: cost advisor installed ({})", pr.hookText());
        } catch (NoSuchFieldException e) {
            fork = false;
            pr.setHook(MixinFlags.astarApplied ? "mixin" : "none");
            LOG.info("[entropybot] rules: this Baritone has no CostAdvisor hook - {}", pr.hookText());
        } catch (Throwable t) {
            fork = false;
            pr.setHook(MixinFlags.astarApplied ? "mixin" : "none");
            LOG.warn("[entropybot] rules: installing the cost advisor failed ({}) - {}", t.toString(), pr.hookText());
        }
        return pr.hook();
    }

    private static volatile boolean directAdvisor;

    /** CPU item 5: the installed advisor implements the fork's CostAdvisor (no Proxy). */
    public static boolean directAdvisor() { return directAdvisor; }

    /** The rules epoch: the policy snapshot's identity (replaced only when areas, protect boxes or the server flag change). */
    static long rulesEpochNow() { return System.identityHashCode(PolicyRuntime.INSTANCE.snapshot()); }

    /**
     * CPU item 5: the fork's {@code CostAdvisor} implemented directly, so A* calls it with no reflection or boxing. Loaded
     * only from {@link #install} under a LinkageError guard (a stock or older jar lacks the interface). Same answers as
     * the Proxy's {@link #dispatch}; never throws (a throw would make the move impossible).
     */
    public static final class Direct implements baritone.pathing.movement.CostAdvisor {
        @Override public Object begin() {
            try { return CostAdvisorHook.begin(); } catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor begin: " + t); return null; }
        }

        @Override public double breakMultiplier(Object token, int x, int y, int z, BlockState state, baritone.utils.BlockStateInterface bsi) {
            try { return CostAdvisorHook.breakMultiplier(token, x, y, z, state, stateAt(bsi)); }
            catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor breakMultiplier: " + t); return COST_INF; }
        }

        @Override public double placeCost(Object token, int x, int y, int z, BlockState current, baritone.utils.BlockStateInterface bsi, double baritoneCost) {
            try { return CostAdvisorHook.placeCost(token, x, y, z, current, stateAt(bsi), baritoneCost); }
            catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor placeCost: " + t); return COST_INF; }
        }

        @Override public double moveMultiplier(Object token, int x, int y, int z) {
            try { return CostAdvisorHook.moveMultiplier(token, x, y, z); }
            catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor moveMultiplier: " + t); return COST_INF; }
        }

        @Override public double moveExtra(Object token, int x, int y, int z, baritone.utils.BlockStateInterface bsi) {
            try { return CostAdvisorHook.moveExtra(token, x, y, z, stateAt(bsi)); }
            catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor moveExtra: " + t); return COST_INF; }
        }

        @Override public boolean pricesMoves(Object token) {
            return token instanceof Token tk && (tk.boxes() || tk.lavaPenalty() > 0);
        }

        @Override public long rulesEpoch() {
            try { return rulesEpochNow(); } catch (Throwable t) { PolicyRuntime.INSTANCE.stats.error("advisor rulesEpoch: " + t); return 0; }
        }

        @Override public String toString() { return "EntropyBot cost advisor (direct)"; }
    }

    /**
     * Front door F2: the same policy prices for our own route search ({@code nav/rules/CostAdvisor}), so our routes go
     * round keep-out and danger boxes and price protected blocks as Baritone's do. One per search part: the token is taken
     * when it is built, as the fork takes one per calculation. F2 review: the token pins Intent.TRAVEL (our trip is a
     * travel, whatever the job's intent on this thread) and takes no strip-search set (a nav part must not consume the
     * strip probe's summary); a token that cannot be built is counted and leaves a null token (every answer NaN, as
     * Direct). A throw while pricing is handed to {@code SearchContext} as a RuntimeException (an Error wrapped), which
     * prices the cell COST_INF and keeps the first failure for the trip's "no route" reason.
     */
    public static final class Ours implements io.github.mojolowjo.entropybot.nav.rules.CostAdvisor {
        private final Token token = travelToken();

        private static Token travelToken() {
            try {
                Token t = begin(false);
                return new Token(t.snapshot(), Intent.TRAVEL, t.dim(), t.me(), t.areas(), t.at(), t.lavaReach(), t.lavaPenalty(), null, t.noBreakBy());
            } catch (Throwable e) {
                PolicyRuntime.INSTANCE.stats.error("our advisor begin: " + e);
                Quiet.warn("CostAdvisorHook.Ours: no policy token, our search plans without the guard's prices this part", e);
                return null;
            }
        }

        private static RuntimeException wrap(Throwable e) {
            return e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }

        private static PolicyRuntime.StateAt at(io.github.mojolowjo.entropybot.nav.world.BlockView v) {
            return new PolicyRuntime.StateAt() {
                @Override public BlockState at(int x, int y, int z) { return v.get0(x, y, z); }
                @Override public boolean loaded(int x, int z) { return v.isLoaded(x, z); }
            };
        }

        @Override public double breakMultiplier(int x, int y, int z, BlockState state, io.github.mojolowjo.entropybot.nav.world.BlockView view) {
            try { return CostAdvisorHook.breakMultiplier(token, x, y, z, state, at(view)); } catch (Throwable e) { throw wrap(e); }
        }

        @Override public double placeCost(int x, int y, int z, BlockState state, io.github.mojolowjo.entropybot.nav.world.BlockView view, double defaultCost) {
            try { return CostAdvisorHook.placeCost(token, x, y, z, state, at(view), defaultCost); } catch (Throwable e) { throw wrap(e); }
        }

        @Override public double moveMultiplier(int x, int y, int z) {
            try { return CostAdvisorHook.moveMultiplier(token, x, y, z); } catch (Throwable e) { throw wrap(e); }
        }

        @Override public double moveExtra(int x, int y, int z, io.github.mojolowjo.entropybot.nav.world.BlockView view) {
            try { return CostAdvisorHook.moveExtra(token, x, y, z, at(view)); } catch (Throwable e) { throw wrap(e); }
        }

        @Override public boolean pricesMoves() { return token != null && (token.boxes() || token.lavaPenalty() > 0); }

        @Override public long rulesEpoch() { return rulesEpochNow(); }

        @Override public String toString() { return "EntropyBot cost advisor (our search)"; }
    }

    private static Object dispatch(Method m, Object[] a) {
        try {
            switch (m.getName()) {
                case "begin": return begin();
                case "breakMultiplier":
                    return breakMultiplier(a[0], (Integer) a[1], (Integer) a[2], (Integer) a[3], (BlockState) a[4], stateAt(a[5]));
                case "placeCost":
                    return placeCost(a[0], (Integer) a[1], (Integer) a[2], (Integer) a[3], (BlockState) a[4], stateAt(a[5]), (Double) a[6]);
                case "moveMultiplier":
                    return moveMultiplier(a[0], (Integer) a[1], (Integer) a[2], (Integer) a[3]);
                case "moveExtra":          // lava distance (0.39.z40): extra ticks of a move near lava
                    return moveExtra(a[0], (Integer) a[1], (Integer) a[2], (Integer) a[3], stateAt(a[4]));
                case "pricesMoves":        // review 4: no keep-out or danger box and no lava price = the A* loop never asks per node
                    return a[0] instanceof Token tk && (tk.boxes() || tk.lavaPenalty() > 0);
                // 0.39.z57 (path memory): the break rules' epoch - the policy snapshot is replaced only when the owner's areas,
                // protect boxes or the server flag change (PolicyRuntime.tick), so its identity is the epoch; a kept priced path
                // is dropped when it moves. A Long: the fork's method returns long (an Integer would not unbox)
                case "rulesEpoch": return rulesEpochNow();
                case "toString": return "EntropyBot cost advisor";
                case "hashCode": return System.identityHashCode(CostAdvisorHook.class);
                case "equals": return a != null && a.length == 1 && a[0] != null && Proxy.isProxyClass(a[0].getClass());
                default: return null;
            }
        } catch (Throwable t) {
            PolicyRuntime.INSTANCE.stats.error("advisor " + m.getName() + ": " + t);
            return m.getReturnType() == double.class ? COST_INF : null;
        }
    }

    private static PolicyRuntime.StateAt stateAt(Object bsi) {
        if (bsi instanceof baritone.utils.BlockStateInterface b) return PolicyRuntime.StateAt.of(b);
        return (x, y, z) -> null;
    }

    /** The token for one calculation: the snapshot, the intent on this thread, the dimension, where the bot is. */
    public static Token begin() {
        return begin(true);
    }

    /** F2 review: {@code strip} false (our search) leaves the strip probe's said set and summary alone. */
    static Token begin(boolean strip) {
        PolicyRuntime pr = PolicyRuntime.INSTANCE;
        String dim = null;
        int[] at = null;
        try {
            var lv = Minecraft.getInstance().level;
            if (lv != null) dim = Guard.dimOf(lv);
            var p = Minecraft.getInstance().player;
            if (p != null) at = new int[]{p.getBlockX(), p.getBlockY(), p.getBlockZ()};
        } catch (Throwable caught) { Quiet.warn("CostAdvisorHook.begin failed, carrying on with the fallback", caught); }
        io.github.mojolowjo.entropybot.guard.Policy areas = null;
        try { areas = Guard.INSTANCE.core.policy(); } catch (Throwable caught) { Quiet.warn("CostAdvisorHook.begin failed, carrying on with the fallback", caught); }
        int reach = 0;
        double pen = 0;
        try {
            reach = io.github.mojolowjo.entropybot.guard.LavaNear.reach();
            pen = io.github.mojolowjo.entropybot.guard.LavaNear.penalty();
        } catch (RuntimeException caught) { Quiet.warn("CostAdvisorHook.begin: the lava Tuning could not be read, no lava price this calculation", caught); }
        // 0.39.z77 mineintent: while a strip runs with its probe on, the search carries its own said set (one line per cell);
        // 0.39.z77 strip 4: the last search's summary line is said as this one starts
        return new Token(pr.snapshot(), pr.intentNow(), dim, pr.where(), areas, at, reach, pen,
                strip ? StripSearch.INSTANCE.forSearch(l -> LOG.info("[entropybot] {}", l)) : null, pr.noBreakBy());
    }

    /**
     * 0.39.z77 mineintent: a refused cell during a strip's search, said once per cell per search behind the strip's probe
     * (StripSearch; off by default); returns COST_INF. Pathfinder thread: the line goes to the log only.
     */
    private static double refused(Token t, int x, int y, int z, BlockState state, Intent in, String action, String rule, String reason) {
        StripSearch ss = StripSearch.INSTANCE;
        if (!ss.probing()) return COST_INF;
        try {
            String block = state == null ? null : net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            String l = ss.refuse(t == null ? null : t.said(), x, y, z, block, in, action, rule, reason, COST_INF);
            if (l != null) LOG.info("[entropybot] {}", l);
        } catch (RuntimeException e) {
            PolicyRuntime.INSTANCE.stats.error("advisor strip refuse probe: " + e);
        }
        return COST_INF;
    }

    /**
     * Lava distance (0.39.z40, {@link io.github.mojolowjo.entropybot.guard.LavaNear}): the extra ticks of a move whose feet
     * end at x y z within the token's reach of lava (the fork's {@code CostAdvisor.moveExtra}, added after the move
     * multiplier); NaN = none. Pathfinder thread: Baritone's BlockStateInterface only.
     */
    public static double moveExtra(Object token, int x, int y, int z, PolicyRuntime.StateAt at) {
        if (!(token instanceof Token t) || t.lavaPenalty() <= 0) return Double.NaN;
        double e = io.github.mojolowjo.entropybot.guard.LavaNear.ticks(lava(at), x, y, z, t.lavaReach(), t.lavaPenalty());
        return e > 0 ? e : Double.NaN;
    }

    /** The lava test over a state source (null state: not lava). */
    static io.github.mojolowjo.entropybot.guard.LavaNear.Lava lava(PolicyRuntime.StateAt at) {
        return (x, y, z) -> {
            BlockState b = at.at(x, y, z);
            return b != null && PolicyRuntime.fluidOf(b) == BreakPolicy.Fluid.LAVA;
        };
    }

    /**
     * AREAS (AREAS_PLAN 3): the multiplier on a move ending with the feet at x y z: COST_INF inside a keep-out box
     * (feet or head cell), {@link #dangerMultiplier} inside a danger box, NaN elsewhere. A bot that starts inside a
     * keep-out box (the owner drew it around it) gets that box priced like danger instead, so it walks out by the
     * shortest way. Early-out when the policy holds no such boxes; lock-free (immutable snapshot in the token).
     */
    public static double moveMultiplier(Object token, int x, int y, int z) {
        Token t = token instanceof Token tk ? tk : null;
        if (t == null) return Double.NaN;
        double m = io.github.mojolowjo.entropybot.guard.MoveRules.moveMultiplier(t.areas(), t.dim(), t.at(), x, y, z, dangerMultiplier);
        return m >= io.github.mojolowjo.entropybot.guard.MoveRules.COST_INF ? COST_INF : m;
    }

    /**
     * The break multiplier for the fork hook (token from {@link #begin}) and the mixin fallback (token null: the live
     * intent and snapshot, {@code dim} supplied). NaN = Baritone's own; COST_INF = forbidden.
     */
    public static double breakMultiplier(Object token, int x, int y, int z, BlockState state, PolicyRuntime.StateAt at) {
        return breakMultiplier(token, null, x, y, z, state, at);
    }

    public static double breakMultiplier(Object token, String dimIfNoToken, int x, int y, int z, BlockState state, PolicyRuntime.StateAt at) {
        return breakMultiplier(token, dimIfNoToken, x, y, z, state, at, BreakSite.COST);
    }

    /**
     * job-review-leftovers (8, sent back): {@code site} is where a deny is counted: the break site for Baritone's break
     * cost, the place site when {@link #placeNeedsRefusedBreak} asks for a place, so a refused place is counted once.
     */
    private static double breakMultiplier(Object token, String dimIfNoToken, int x, int y, int z, BlockState state, PolicyRuntime.StateAt at, BreakSite bs) {
        PolicyRuntime pr = PolicyRuntime.INSTANCE;
        String site = bs.site();
        if (!PolicyRuntime.LIVE) return Double.NaN;
        Token t = token instanceof Token tk ? tk : null;
        Intent in = t != null ? t.intent() : pr.intentNow();
        String dim = t != null ? t.dim() : dimIfNoToken;
        BreakPolicy.Snapshot s = t != null ? t.snapshot() : pr.snapshot();
        BreakPolicy.Where me = t != null ? t.me() : pr.where();
        // review sent back again (5): asked for a place, the probe line says "place" (not a refused break) and every deny is
        // counted once at the place site (placeCost counted the ask; no second ask here)
        String verb = bs.verb();
        if (in == null || in == Intent.NONE) {
            bs.earlyDeny(pr.stats, "walking only");
            return refused(t, x, y, z, state, in, verb, "walking only", null);   // the route map's context
        }
        // job-climb: a walk run with breaks off (the trail's pillar leg, PolicyRuntime.noBreaks) refuses every break for its run
        String nb = t != null ? t.noBreakBy() : pr.noBreakBy();
        if (nb != null) {
            bs.earlyDeny(pr.stats, "a no-break run: " + nb);
            return refused(t, x, y, z, state, in, verb, "no breaks", "a no-break run: " + nb);
        }
        // STRUCTURE_BLOCKS (RULES 16): every intent's path refuses the cell BreakPolicy refuses for a structure block
        // (Baritone's blocksToDisallowBreaking stays empty: block types never refuse by themselves, this hook does per cell);
        // a null snapshot refuses here too ("no snapshot", BreakPolicy.pathStructure), never NaN or open
        BreakPolicy.Verdict sv = pr.structureVerdict(s, dim, at, x, y, z);
        if (!sv.allowed()) {
            pr.stats.deny(site, sv.reason());
            return refused(t, x, y, z, state, in, verb, sv.rule(), sv.reason());
        }
        // 0.39.z77 keepout (RULES 16): a keep-out / no-break cell is refused for every intent, MINE included (MINE never
        // asks pr.judge below); the snapshot is non-null here (pathStructure refused a null one)
        BreakPolicy.Verdict kv = BreakPolicy.pathProtect(s, dim, x, y, z);
        if (!kv.allowed()) {
            pr.stats.deny(site, kv.reason());
            return refused(t, x, y, z, state, in, verb, kv.rule(), kv.reason());
        }
        // lava distance (0.39.z40): a break that opens lava onto the bot (lava in the cell or at a face: the fork burrow's test)
        // is refused for every intent, unless the bot starts this calculation in lava (the reflex's dig-out leg)
        var lava = lava(at);
        if (io.github.mojolowjo.entropybot.guard.LavaNear.opensLava(lava, x, y, z)
                && !(t != null && t.at() != null && (lava.at(t.at()[0], t.at()[1], t.at()[2]) || lava.at(t.at()[0], t.at()[1] + 1, t.at()[2])))) {
            pr.stats.deny(site, "the break opens lava");
            return refused(t, x, y, z, state, in, verb, "lava", "the break opens lava");
        }
        if (dim == null) {
            if (in != Intent.TRAVEL) return Double.NaN;
            bs.earlyDeny(pr.stats, "no dimension, fail closed for travel");
            return refused(t, x, y, z, state, in, verb, "no dimension", "fail closed for travel");
        }
        double wet = wetMult(at, x, y, z);                                        // wetbreak: 1 dry, 5 beside water, 25 deep
        switch (in) {
            case TRAVEL -> {
                // review sent back again (5): for a place, placeCost asked already: the judge counts its deny only (no second ask)
                BreakPolicy.Verdict v = pr.judge(site, bs.judgeAsks(),BreakPolicy.Action.BREAK, in, dim, x, y, z, pr.facts(at, dim, x, y, z, false), me, s);
                return v.allowed() ? v.multiplier() * wet : refused(t, x, y, z, state, in, verb, v.rule(), v.reason());
            }
            case MINE -> {
                // phase 1: mining keeps Baritone's rules, except the owner's: no digging down from in the water
                bs.mineAsk(pr.stats);   // a place probe was asked by placeCost already
                BlockState up = at.at(x, y + 1, z);
                if (up != null && PolicyRuntime.fluidOf(up) == BreakPolicy.Fluid.WATER) {
                    // aa-costs: in the water, the drowning risk of the cell (DrownRisk): no air to come back = never, else
                    // a cost; from dry ground a cell under water stays forbidden (it floods the tunnel), as before
                    // aa-water (1f): the risk from this cell's own depth below the water surface and the air now
                    if (me == null || !me.inWater()) {
                        pr.stats.deny(site, "digging down from in the water");
                        return refused(t, x, y, z, state, in, verb, "water", "digging down from in the water");
                    }
                    int depth = 1 + PolicyRuntime.waterColumn(at, x, y + 1, z);
                    double m = io.github.mojolowjo.entropybot.guard.DrownRisk.breakMult(depth, me.air(), me.pickTier());
                    if (Double.isInfinite(m)) {
                        pr.stats.deny(site, "digging down from in the water");
                        return refused(t, x, y, z, state, in, verb, "drown risk", "digging down from in the water");
                    }
                    return m;                                                // its own drowning price (no double count)
                }
                return wet == 1 ? Double.NaN : wet;
            }
            default -> { return wet == 1 ? Double.NaN : wet; }                        // DIG_OUT, BUILD, RESTORE: as today, plus the water
        }
    }

    /**
     * job-refusal-fact: a place into {@code current} (a block that is not air and not replaceable) needs it broken first,
     * and {@link #breakMultiplier} (the one break decision) refuses that break. Air, a replaceable block or not read
     * (null): no break needed, false.
     */
    static boolean placeNeedsRefusedBreak(Object token, String dimIfNoToken, int x, int y, int z, BlockState current, PolicyRuntime.StateAt at) {
        if (current == null || current.isAir() || current.canBeReplaced()) return false;
        return breakMultiplier(token, dimIfNoToken, x, y, z, current, at, BreakSite.PLACE) >= COST_INF;
    }

    /**
     * wetbreak: the water the bot breaks {@code x y z} from. Water beside or above the cell = the bot stands in it;
     * deep = water under that water too (it floats). Never throws (no world = dry).
     */
    static double wetMult(PolicyRuntime.StateAt at, int x, int y, int z) {
        try {
            int[][] side = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}};
            for (int[] d : side) {
                if (!water(at, x + d[0], y + d[1], z + d[2])) continue;
                boolean deep = water(at, x + d[0], y + d[1] - 1, z + d[2]);
                return io.github.mojolowjo.entropybot.guard.DrownRisk.wetBreakMult(true, deep);
            }
        } catch (RuntimeException caught) { Quiet.warn("CostAdvisorHook.wetMult failed, carrying on with the fallback", caught); }
        return 1;
    }

    private static boolean water(PolicyRuntime.StateAt at, int x, int y, int z) {
        BlockState b = at.at(x, y, z);
        return b != null && PolicyRuntime.fluidOf(b) == BreakPolicy.Fluid.WATER;
    }

    /**
     * Placing (the owner's rule, aa372): every placement costs, travel x3, and a placement into a cell the bot dug
     * itself about nothing ({@link BreakPolicy.Costs#REFILL}), so A* prefers pillaring up its own shaft or refilling its
     * staircase to digging a new way. TRAVEL takes the policy's whole verdict (COST_INF where the rule set places
     * nothing: the click veto would refuse it too); MINE / DIG_OUT / BUILD keep Baritone's cost except for the refill.
     */
    public static double placeCost(Object token, int x, int y, int z, BlockState current, PolicyRuntime.StateAt at, double baritoneCost) {
        return placeCost(token, null, x, y, z, current, at, baritoneCost);
    }

    public static double placeCost(Object token, String dimIfNoToken, int x, int y, int z, BlockState current, PolicyRuntime.StateAt at, double baritoneCost) {
        PolicyRuntime pr = PolicyRuntime.INSTANCE;
        pr.stats.ask(PolicyStats.SITE_ASTAR_PLACE);
        if (!PolicyRuntime.LIVE) return Double.NaN;
        Token t = token instanceof Token tk ? tk : null;
        Intent in = t != null ? t.intent() : pr.intentNow();
        if (in == null || in == Intent.NONE) {
            pr.stats.deny(PolicyStats.SITE_ASTAR_PLACE, "walking only");     // review sent back again (5): asked, so counted
            return refused(t, x, y, z, current, in, "place", "walking only", null);
        }
        if (in == Intent.RESTORE) return Double.NaN;
        try {
            String dim = t != null ? t.dim() : dimIfNoToken;
            BreakPolicy.Snapshot s = t != null ? t.snapshot() : pr.snapshot();
            BreakPolicy.Where me = t != null ? t.me() : pr.where();
            // review sent back (5): a travel place refused here was asked above, so its deny is counted too
            if ((dim == null || s == null) && in == Intent.TRAVEL) pr.stats.deny(PolicyStats.SITE_ASTAR_PLACE, "no dimension or snapshot, fail closed for travel");
            if (dim == null || s == null) return in == Intent.TRAVEL ? refused(t, x, y, z, current, in, "place", "no dimension or snapshot", "fail closed for travel") : Double.NaN;
            // job-refusal-fact (worlds run 3 w072, the fork's MovementPillar: it prices only this place at its feet cell, then
            // clicks the rail there): a place into a cell that holds a block first needs that block broken; when that break
            // is refused the place is refused too, so the plan and the click agree. Review: it asks the one break decision
            // (breakMultiplier: the no-break run, structure, keep-out, lava, the intent's judge), no second copy (rules 11, 16)
            // job-review-leftovers (8, sent back): breakMultiplier said the refused cell and counted its deny at the place
            // site (not the break site: nothing is broken); only a no-break run's refusal counts nothing there, so it is
            // counted here: every refused place once
            // review sent back again (5): breakMultiplier counts every such deny once at the place site itself
            if (placeNeedsRefusedBreak(token, dimIfNoToken, x, y, z, current, at)) return COST_INF;
            BreakPolicy.Verdict v = BreakPolicy.judge(s, new BreakPolicy.Ask(BreakPolicy.Action.PLACE, in, dim, x, y, z, pr.placeFacts(at, dim, x, y, z), me));
            // the click veto (Guard.vetoPolicyPlace) asks the same policy with the same intent, so a deny here is a deny there
            if (!v.allowed()) { pr.stats.deny(PolicyStats.SITE_ASTAR_PLACE, v.reason()); return refused(t, x, y, z, current, in, "place", v.rule(), v.reason()); }
            double wet = 1;
            // aa-water (1f): placing into a water cell while I am in the water costs its drowning risk (cell depth, air now)
            if (me != null && me.inWater() && current != null && PolicyRuntime.fluidOf(current) == BreakPolicy.Fluid.WATER) {
                wet = io.github.mojolowjo.entropybot.guard.DrownRisk.placeMult(PolicyRuntime.waterColumn(at, x, y, z), me.air());
                if (Double.isInfinite(wet)) { pr.stats.deny(PolicyStats.SITE_ASTAR_PLACE, "placing under water: no air to come back"); return refused(t, x, y, z, current, in, "place", "drown risk", "placing under water: no air to come back"); }
            }
            return baritoneCost * v.multiplier() * wet;
        } catch (Throwable e) {
            // review: the mixin fallback swallows a throw (Baritone's cost would apply: fail open); travel fails closed
            pr.stats.error("advisor placeCost: " + e);
            return in == Intent.TRAVEL ? COST_INF : Double.NaN;
        }
    }
}
