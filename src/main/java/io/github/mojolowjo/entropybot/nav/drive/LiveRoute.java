package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.cost.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.PathCalculationResult;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.LiveBlockView;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * Nav step 9a: plans a route in the live world with our planner (step 6) and answers the pilot's questions about the
 * live cells. The config is Baritone's defaults (9b: break and place on, parkour off unless asked); the body is the
 * player's hotbar, food and effects, and whether the bag holds a block the order can spare ({@link SpareBlocks}). Built on the
 * game thread (it reads the player and the guard's prices), searched off it ({@link #plan}, {@link RouteSearch}). Pure (JUnit: none, the adapter). Loader notes: vanilla {@code LocalPlayer} inventory, food and
 * effects, {@code Level.NETHER}; Fabric the same.
 */
final class LiveRoute {
    final LiveBlockView view;
    final SearchContext context;
    /** Water plugging: the planner's view with pluggable water read as dry (null: the world as it is). */
    final io.github.mojolowjo.entropybot.nav.world.PlugView plugView;

    private LiveRoute(LiveBlockView view, SearchContext context, io.github.mojolowjo.entropybot.nav.world.PlugView plugView) {
        this.view = view;
        this.context = context;
        this.plugView = plugView;
    }

    /**
     * The planner's config: the fork's defaults (9b: break and place on, parkour off), parkour on when asked, breaking and
     * placing each off when the trip may not (a plain walk: both; the trail's pillar places and breaks nothing), and S3's under-water pathing
     * (on while {@code steer.on} is 1, read per trip so {@code aa tune} reaches it).
     */
    static NavConfig config(boolean parkour, boolean breaks, boolean places, boolean underWater) {
        NavConfig d = NavConfig.defaults();
        if (underWater) {                                     // steering S3: the steerer drives water, so the fork's under-water pathing is on (SwimRouteTest)
            NavConfig.Moves m = d.moves();
            d = d.withMoves(new NavConfig.Moves(m.allowSprint(), m.allowParkour(), m.allowParkourPlace(), m.allowParkourAscend(),
                    m.allowDiagonalDescend(), m.allowDiagonalAscend(), m.allowDownward(), m.allowJumpAtBuildLimit(), m.allowVines(),
                    m.allowWalkOnBottomSlab(), m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(),
                    m.allowWaterBucketFall(), m.maxFallHeightNoWater(), m.maxFallHeightBucket(), m.jumpPenalty(),
                    m.walkOnWaterOnePenalty(), true, m.lavaCellCost(), m.strictLiquidCheck(), m.blocksToAvoid()));
        }
        if (parkour) {
            NavConfig.Moves m = d.moves();
            d = d.withMoves(new NavConfig.Moves(m.allowSprint(), true, m.allowParkourPlace(), m.allowParkourAscend(),
                    m.allowDiagonalDescend(), m.allowDiagonalAscend(), m.allowDownward(), m.allowJumpAtBuildLimit(), m.allowVines(),
                    m.allowWalkOnBottomSlab(), m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(),
                    m.allowWaterBucketFall(), m.maxFallHeightNoWater(), m.maxFallHeightBucket(), m.jumpPenalty(),
                    m.walkOnWaterOnePenalty(), m.pathUnderWater(), m.lavaCellCost(), m.strictLiquidCheck(), m.blocksToAvoid()));
        }
        if (!breaks) {
            NavConfig.Breaking b = d.breaking();
            d = d.withBreaking(new NavConfig.Breaking(false, b.allowBreakAnyway(), b.blockBreakAdditionalPenalty(), b.blocksToDisallowBreaking(),
                            b.blocksToAvoidBreaking(), b.avoidBreakingMultiplier(), b.allowBreakNextToWater(), b.allowBreakNextToLava(),
                            b.avoidUpdatingFallingBlocks(), b.considerPotionEffects(), b.useSwordToMine(), b.itemSaver(), b.itemSaverThreshold(),
                            b.autoTool(), b.assumeExternalAutoTool(), b.preferSilkTouch()));
        }
        if (!places) {
            NavConfig.Placing pl = d.placing();
            d = d.withPlacing(new NavConfig.Placing(false, pl.blockPlacementPenalty(), pl.allowPlaceInFluidsSource(), pl.allowPlaceInFluidsFlow()));
        }
        return d;
    }

    /**
     * Water plugging (m0j 2026-11-29): with {@code plug}, the search reads flowing water it could stop by plugging 1 or 2
     * holes as dry ({@code nav.plugSources}, {@code nav.plugCells}); the drivers and hands still see the world as it is.
     */
    static LiveRoute of(LocalPlayer p, boolean parkour, boolean breaks, boolean places, boolean plug, double airWork) {
        LiveBlockView view = new LiveBlockView((net.minecraft.client.multiplayer.ClientLevel) p.level());
        io.github.mojolowjo.entropybot.nav.world.PlugView pv = plug
                ? new io.github.mojolowjo.entropybot.nav.world.PlugView(view, Tuning.i("nav.plugSources"), Tuning.i("nav.plugCells")) : null;
        // front door F2: the guard's prices (keep-out and danger boxes, protected blocks, lava) in our search, as in Baritone's
        SearchContext c = WalkRules.context(pv == null ? view : pv, body(p), p.getHealth(), new io.github.mojolowjo.entropybot.baritone.CostAdvisorHook.Ours(), parkour, breaks, places,
                io.github.mojolowjo.entropybot.commands.AirLive.budget(p));
        c.airWork = airWork;
        return new LiveRoute(view, c, pv);
    }

    /**
     * The body a search reads: the hotbar, food, effects, how well it walks in water (0: the game's 2.2 blocks a second; Baritone
     * took it for as fast as land, which halves the air a dive is priced at) and whether any full block is in the bag.
     */
    static BodySnapshot body(LocalPlayer p) {
        List<ItemStack> bar = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {                                     // structural: the hotbar's 9 slots
            bar.add(p.getInventory().getItem(i).copy());            // a copy: a price's search reads it off the game thread
        }
        var haste = p.getEffect(MobEffects.DIG_SPEED);
        var fatigue = p.getEffect(MobEffects.DIG_SLOWDOWN);
        return new BodySnapshot(bar, p.getInventory().selected, haste == null ? -1 : haste.getAmplifier(),
                fatigue == null ? -1 : fatigue.getAmplifier(), 0,
                (float) p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.WATER_MOVEMENT_EFFICIENCY), p.getFoodData().getFoodLevel(), false, SpareBlocks.any(p),
                p.level().dimension() == Level.NETHER);
    }

    /** The hazard cells as they were when this route was built (game thread). */
    private final Favoring favoring = hazards();

    private static Favoring hazards() {
        Favoring f = Favoring.none();
        WalkRules.hazards(f);
        return f;
    }

    /** todo 7b: the stretches where a walk to {@code goal} failed cost its searches more too (game thread, before the search). */
    void avoid(Goal goal) { NavPricing.INSTANCE.badOn(goal, favoring); }

    private volatile AStarPathFinder finder;
    private volatile boolean cancelled;

    /** Stops the running search, and lets no other of this route start. */
    void cancel() {
        cancelled = true;
        AStarPathFinder f = finder;
        if (f != null) f.cancel();
    }

    /** Plans from the feet to the goal, off the game thread, with the price search's budget (Tuning nav.searchMs, nav.searchFailMs). */
    PathCalculationResult plan(BetterBlockPos feet, Goal goal, long searchMs, long failMs) {
        context.startX = feet.x;                                               // 4-block jumps review 2: none from where it stands
        context.startY = feet.y;
        context.startZ = feet.z;
        // todo 2: a far climb or dig is searched with the price's steering (ClimbGoal, DigDownGoal): armor game 2026-12-21, a
        // walk 53 up "no route (failure, 2002 ms)" four times, its time gone on the flat
        Goal searched = NavPricing.on() ? io.github.mojolowjo.entropybot.nav.search.goals.ClimbGoal.steer(goal, feet, context) : goal;
        if (goal instanceof io.github.mojolowjo.entropybot.nav.search.goals.GoalAir) context.air = null;   // off-baritone step 3: to the nearest air, whatever is left
        AStarPathFinder f = new AStarPathFinder(feet, feet.x, feet.y, feet.z, searched, favoring, context);
        finder = f;
        if (cancelled) f.cancel();
        PathCalculationResult r = f.calculate(searchMs, failMs);
        best = f.bestNode();
        airWhy = f.airWhy();
        return r;
    }

    /** The last search's cost at each cell of the path it found. */
    double[] along(io.github.mojolowjo.entropybot.nav.search.Path p) {
        AStarPathFinder f = finder;
        return io.github.mojolowjo.entropybot.nav.price.PathBuild.along(f::nodeCost, p);
    }

    /** The best cell the last search reached (null: none). */
    volatile BetterBlockPos best;

    /** Why air left the last search without a route (null: it did not). */
    volatile String airWhy;

    /** The cell holds a body: a floor under it, or water in it. */
    boolean floor(BetterBlockPos c) { return context.rules.canWalkOn(view, c.x, c.y - 1, c.z) || BlockRules.isLiquid(view.get0(c.x, c.y, c.z)); }

    /** The move asked again before it starts: null when it is still possible and still lands where planned. */
    String impossible(Step s) {
        MutableMoveResult r = new MutableMoveResult();
        s.move().apply(context, s.src().x, s.src().y, s.src().z, r);
        if (r.cost >= ActionCosts.COST_INF) {
            return "its cells changed (no longer passable)";
        }
        if (r.x != s.dest().x || r.y != s.dest().y || r.z != s.dest().z) {
            return "it now lands at " + r.x + " " + r.y + " " + r.z + " instead of " + s.dest().x + " " + s.dest().y + " " + s.dest().z;
        }
        return null;
    }

    /** The pilot's world: BlockRules on the live view, read fresh each tick (PR 4 review: no stale chunk). */
    MoveDriver.MoveWorld world() {
        view.reset();
        return new MoveDriver.MoveWorld() {
            @Override public boolean canWalkThrough(int x, int y, int z) { return context.rules.canWalkThrough(view, x, y, z); }   // S4: the trip's own rules (flowing water)
            @Override public boolean canWalkOn(int x, int y, int z) { return context.rules.canWalkOn(view, x, y, z); }
            @Override public boolean avoidWalkingInto(int x, int y, int z) { return context.rules.avoidWalkingInto(view.get0(x, y, z)); }
            @Override public boolean isLiquid(int x, int y, int z) { return BlockRules.isLiquid(view.get0(x, y, z)); }
            @Override public boolean isWater(int x, int y, int z) { return BlockRules.isWater(view.get0(x, y, z)); }
            @Override public boolean isReplaceable(int x, int y, int z) { BlockState st = view.get0(x, y, z); return st.isAir() || st.canBeReplaced(); }
            @Override public boolean isClimbable(int x, int y, int z) { return BlockRules.isClimbable(view.get0(x, y, z).getBlock()); }
            @Override public boolean isScaffolding(int x, int y, int z) { return view.get0(x, y, z).is(net.minecraft.world.level.block.Blocks.SCAFFOLDING); }
            @Override public boolean shut(int x, int y, int z, int dx, int dz, boolean into) { return BlockRules.shut(view.get0(x, y, z), dx, dz, into); }
        };
    }
}
