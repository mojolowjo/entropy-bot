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
 * player's hotbar, food and effects, and a full block anywhere in the bag counts as a throwaway (the fork reads its
 * acceptableThrowawayItems list; ours reads the item's block shape, no name list). The search runs on the game thread with a small budget (a 9a test verb
 * plans tens of blocks). Pure (JUnit: none, the adapter). Loader notes: vanilla {@code LocalPlayer} inventory, food and
 * effects, {@code Level.NETHER}; Fabric the same.
 */
final class LiveRoute {
    /** The search's budget on the game thread. */
    static final long PRIMARY_MS = 200, FAILURE_MS = 1000;              // structural: a test verb's search budget on the game thread
    static final int MAX_NODES = 200_000;                                // structural: the same budget in nodes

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
     * The planner's config: the fork's defaults (9b: break and place on, parkour off), parkour on when asked, and 9c's
     * "walk" (break and place off: the lane course and the route checker's plain trips), and S3's under-water pathing
     * (on while {@code steer.on} is 1, read per trip so {@code aa tune} reaches it).
     */
    static NavConfig config(boolean parkour, boolean walk, boolean underWater) {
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
        if (walk) {
            NavConfig.Breaking b = d.breaking();
            NavConfig.Placing pl = d.placing();
            d = d.withBreaking(new NavConfig.Breaking(false, b.allowBreakAnyway(), b.blockBreakAdditionalPenalty(), b.blocksToDisallowBreaking(),
                            b.blocksToAvoidBreaking(), b.avoidBreakingMultiplier(), b.allowBreakNextToWater(), b.allowBreakNextToLava(),
                            b.avoidUpdatingFallingBlocks(), b.considerPotionEffects(), b.useSwordToMine(), b.itemSaver(), b.itemSaverThreshold(),
                            b.autoTool(), b.assumeExternalAutoTool(), b.preferSilkTouch()))
                    .withPlacing(new NavConfig.Placing(false, pl.blockPlacementPenalty(), pl.allowPlaceInFluidsSource(), pl.allowPlaceInFluidsFlow()));
        }
        return d;
    }

    /** The four configs and the rules built for each (the search context wants rules built for its own config). */
    private static final NavConfig[] CONFIGS = new NavConfig[8];                // structural: parkour x walk x under water
    private static final BlockRules[] RULESETS = new BlockRules[8];
    static {
        for (int i = 0; i < 8; i++) {                                         // structural: parkour x walk x under water
            CONFIGS[i] = config((i & 1) != 0, (i & 2) != 0, (i & 4) != 0);
            RULESETS[i] = new BlockRules(CONFIGS[i], BlockRules.Cells.NONE, (i & 4) != 0);   // S4: steering swims flowing water too
        }
    }

    static LiveRoute of(LocalPlayer p, boolean parkour, boolean walk) {
        return of(p, parkour, walk, false);
    }

    /**
     * Water plugging (m0j 2026-11-29): with {@code plug}, the search reads flowing water it could stop by plugging 1 or 2
     * holes as dry ({@code nav.plugSources}, {@code nav.plugCells}); the drivers and hands still see the world as it is.
     */
    static LiveRoute of(LocalPlayer p, boolean parkour, boolean walk, boolean plug) {
        LiveBlockView view = new LiveBlockView((net.minecraft.client.multiplayer.ClientLevel) p.level());
        io.github.mojolowjo.entropybot.nav.world.PlugView pv = plug
                ? new io.github.mojolowjo.entropybot.nav.world.PlugView(view, Tuning.i("nav.plugSources"), Tuning.i("nav.plugCells")) : null;
        List<ItemStack> bar = new ArrayList<>(9);
        for (int i = 0; i < 9; i++) {                                     // structural: the hotbar's 9 slots
            bar.add(p.getInventory().getItem(i));
        }
        var haste = p.getEffect(MobEffects.DIG_SPEED);
        var fatigue = p.getEffect(MobEffects.DIG_SLOWDOWN);
        boolean throwaway = false;
        for (int i = 0; i < 36 && !throwaway; i++) {                       // structural: the player inventory's 36 slots
            throwaway = DriveLive.fullBlock(p.getInventory().getItem(i));
        }
        BodySnapshot body = new BodySnapshot(bar, p.getInventory().selected, haste == null ? -1 : haste.getAmplifier(),
                fatigue == null ? -1 : fatigue.getAmplifier(), 0, 1f, p.getFoodData().getFoodLevel(), false, throwaway,
                p.level().dimension() == Level.NETHER);
        int k = (parkour ? 1 : 0) | (walk ? 2 : 0) | (Tuning.i("steer.on") != 0 ? 4 : 0);   // structural: the CONFIGS index bits
        // front door F2: the guard's prices (keep-out and danger boxes, protected blocks, lava) in our search, as in Baritone's
        SearchContext c = new SearchContext(CONFIGS[k], RULESETS[k], pv == null ? view : pv, body, new io.github.mojolowjo.entropybot.baritone.CostAdvisorHook.Ours());
        // judgment step 4: no planned drop may leave under judge.keepHp (the task stack is the one brain, m0j 2026-12-16)
        c.maxFallHeightNoWater = io.github.mojolowjo.entropybot.aa.judge.DeathLine.maxDrop(c.maxFallHeightNoWater, p.getHealth());
        if (parkour && Tuning.i("nav.longJump") != 0) c.parkourReach = 5;     // 4-block jumps (m0j 2026-11-29): a 4-air gap
        if (parkour && Tuning.i("nav.diagJump") != 0) c.diagJump = true;      // diagonal jumps (m0j 2026-11-29)
        return new LiveRoute(view, c, pv);
    }

    /** Plans from the feet to the goal. */
    PathCalculationResult plan(BetterBlockPos feet, Goal goal) {
        context.startX = feet.x;                                               // 4-block jumps review 2: none from where it stands
        context.startY = feet.y;
        context.startZ = feet.z;
        AStarPathFinder f = new AStarPathFinder(feet, feet.x, feet.y, feet.z, goal, hazards(), context).costQuery(MAX_NODES, Double.POSITIVE_INFINITY);
        return f.calculate(PRIMARY_MS, FAILURE_MS);
    }

    /** Judgment step 6a: the cells where hearts went with no known cause, and their neighbours, cost judge.hazardCost times more. */
    static Favoring hazards() {
        var cells = io.github.mojolowjo.entropybot.aa.judge.HazardCells.get();
        if (cells.isEmpty()) return Favoring.none();
        Favoring f = Favoring.none();
        double k = Tuning.get("judge.hazardCost");
        java.util.Set<Long> done = new java.util.HashSet<>();
        for (var h : cells)
            for (int dx = -1; dx <= 1; dx++)                // structural: the cell and its 26 neighbours
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++) {
                        long hash = io.github.mojolowjo.entropybot.nav.util.BetterBlockPos.longHash(h.x() + dx, h.y() + dy, h.z() + dz);
                        if (done.add(hash)) f.multiply(hash, k);
                    }
        return f;
    }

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
