package io.github.mojolowjo.entropybot.sim;

import baritone.Baritone;
import baritone.api.IBaritone;
import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.utils.BetterBlockPos;
import baritone.api.utils.PathCalculationResult;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.CalculationContext;
import baritone.pathing.precompute.PrecomputedData;
import baritone.utils.BlockStateInterface;
import baritone.utils.ToolSet;
import baritone.utils.pathing.BetterWorldBorder;
import baritone.utils.pathing.Favoring;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;

/**
 * sim step 3 (to-do/simulator-plan.md; owner 2026-11-16: "as similar as possible to the real thing"): Baritone's REAL
 * search (the fork's AStarPathFinder and its movements) on the sim's blocks. The context and the block reader are
 * Baritone's own classes with their fields set by reflection, as the fork's own tests do it
 * (bs-vein ClimbGoalTest.MapContext): no Level, no player. Test code only.
 */
public final class SimSearch {
    private SimSearch() {}

    /** The game's registries (blocks and their states), once a JVM ({@link GameBoot}: no Baritone in it). */
    public static void boot() { GameBoot.boot(); }

    private static final IBaritone B = (IBaritone) java.lang.reflect.Proxy.newProxyInstance(SimSearch.class.getClassLoader(),
            new Class[]{IBaritone.class}, (p, m, a) -> null);

    /** Baritone's block reader over the sim's world: a block id is its default state; an id the game does not know is air, counted. */
    static class Bsi extends BlockStateInterface {
        SimWorld world;
        int unknown;
        /** The cells Baritone may not break (the mod's break policy in the game: the main chest, the bot's own stations); null: none. */
        java.util.function.Predicate<int[]> held;

        Bsi() { super((baritone.api.utils.IPlayerContext) null); }      // never run: allocated without a constructor

        @Override public BlockState get0(int x, int y, int z) {
            String id = world.at(x, y, z);
            // ground not known (past the map's edge) and a held cell: solid and unbreakable, never walked through or dug
            if (Scenario.NOT_LOADED.equals(id) || held != null && !SimWorld.AIR.equals(id) && held.test(new int[]{x, y, z})) return Blocks.BEDROCK.defaultBlockState();
            return state(id);
        }
        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }

        BlockState state(String id) {
            if (id == null || id.equals(SimWorld.AIR)) return Blocks.AIR.defaultBlockState();
            ResourceLocation rl = ResourceLocation.tryParse(id);
            var b = rl == null ? null : BuiltInRegistries.BLOCK.getOptional(rl).orElse(null);
            if (b == null) { unknown++; return Blocks.AIR.defaultBlockState(); }
            return b.defaultBlockState();
        }
    }

    /** The tool as a speed: Baritone's destruction time, hardness x 30 / {@code speed} for a harvestable block (speed 1: by hand x 100). */
    static class Tool extends ToolSet {
        double speed = 1;
        /** The sim's own dig seconds of a block id (the bag's tools); null: by {@link #speed}. */
        java.util.function.ToDoubleFunction<String> digSecs;

        Tool() { super(null); }

        @Override public double getStrVsBlock(BlockState state) {
            float h = state.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
            if (h < 0) return -1;
            if (h == 0) return 1;
            if (digSecs != null) {
                double s = digSecs.applyAsDouble(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
                return s <= 0 ? 1 : 1 / (s * 20);                  // game fact: 20 ticks a second
            }
            return speed <= 1 ? 1 / (h * 100.0) : 1 / (h * 30.0 / speed);
        }
    }

    static class Context extends CalculationContext {
        Context() { super(null); }

        @Override public int dimensionMinY() { return -64; }
        @Override public int dimensionHeight() { return 384; }
        @Override public int minBuildHeight() { return -64; }
        @Override public BetterWorldBorder searchBorder() { return new BetterWorldBorder(new WorldBorder()); }
    }

    private static Object unsafe() throws Exception {
        Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        f.setAccessible(true);
        return f.get(null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> c) throws Exception {
        Object u = unsafe();
        return (T) u.getClass().getMethod("allocateInstance", Class.class).invoke(u, c);
    }

    private static void set(Object o, String name, Object value) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(o, value);
                return;
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    /**
     * The walk's context on {@code world}: placing allowed when {@code throwaway} (the bag has filler to spare), priced at
     * {@code placeCost} (the mod's walk.placePenalty); breaking allowed, by the tool's speed.
     */
    static CalculationContext context(SimWorld world, boolean throwaway, double placeCost, double toolSpeed) throws Exception {
        return context(world, throwaway, placeCost, toolSpeed, null, null);
    }

    /** As above with the sim's own dig seconds per block ({@code digSecs}) and the cells not to break ({@code held}). */
    static CalculationContext context(SimWorld world, boolean throwaway, double placeCost, double toolSpeed,
                                      java.util.function.ToDoubleFunction<String> digSecs, java.util.function.Predicate<int[]> held) throws Exception {
        boot();
        Bsi bsi = allocate(Bsi.class);
        bsi.world = world;
        bsi.held = held;
        set(bsi, "isPassableBlockPos", new BlockPos.MutableBlockPos());
        Constructor<?> w = Class.forName("baritone.utils.BlockStateInterfaceAccessWrapper").getDeclaredConstructor(BlockStateInterface.class);
        w.setAccessible(true);
        set(bsi, "access", w.newInstance(bsi));
        set(bsi, "worldBorder", new BetterWorldBorder(new WorldBorder()));
        Tool tool = allocate(Tool.class);
        tool.speed = toolSpeed;
        tool.digSecs = digSecs;
        Context c = allocate(Context.class);
        var s = Baritone.settings();
        set(c, "precomputedData", new PrecomputedData());
        set(c, "safeForThreadedUse", true);
        set(c, "baritone", B);
        set(c, "bsi", bsi);
        set(c, "toolSet", tool);
        set(c, "hasThrowaway", throwaway);
        set(c, "hasWaterBucket", false);
        set(c, "canSprint", true);
        set(c, "placeBlockCost", placeCost);
        set(c, "allowBreak", true);
        set(c, "allowBreakAnyway", new ArrayList<>());
        set(c, "allowParkour", false);
        set(c, "allowParkourPlace", false);
        set(c, "allowJumpAtBuildLimit", false);
        set(c, "allowParkourAscend", false);
        set(c, "assumeWalkOnWater", false);
        set(c, "frostWalker", 0);
        set(c, "allowDiagonalDescend", s.allowDiagonalDescend.value);
        set(c, "allowDiagonalAscend", s.allowDiagonalAscend.value);
        set(c, "allowDownward", s.allowDownward.value);
        set(c, "minFallHeight", 3);
        set(c, "maxFallHeightNoWater", s.maxFallHeightNoWater.value);
        set(c, "maxFallHeightBucket", s.maxFallHeightBucket.value);
        set(c, "waterWalkSpeed", baritone.api.pathing.movement.ActionCosts.WALK_ONE_IN_WATER_COST);
        set(c, "breakBlockAdditionalCost", s.blockBreakAdditionalPenalty.value);
        set(c, "backtrackCostFavoringCoefficient", s.backtrackCostFavoringCoefficient.value);
        set(c, "jumpPenalty", s.jumpPenalty.value);
        set(c, "walkOnWaterOnePenalty", s.walkOnWaterOnePenalty.value);
        set(c, "allowWalkOnMagmaBlocks", s.allowWalkOnMagmaBlocks.value);
        set(c, "worldBorder", new BetterWorldBorder(new WorldBorder()));
        set(c, "pricesMoves", false);
        return c;
    }

    /**
     * One search with a node budget in place of the clock (the same game twice gives the same path): the fork's cost
     * query, {@code maxNodes} opened nodes; out of nodes, Baritone's own best-so-far segment as in the game. Null: none.
     */
    static IPath search(CalculationContext c, int[] from, Goal goal, int maxNodes) {
        BetterBlockPos start = new BetterBlockPos(from[0], from[1], from[2]);
        AStarPathFinder f = new AStarPathFinder(start, start.x, start.y, start.z, goal, new Favoring(null, c), c);
        f.costQuery(maxNodes, Double.POSITIVE_INFINITY);
        PathCalculationResult r = f.calculate(NO_CLOCK_MS, NO_CLOCK_MS);
        return r.getPath().orElse(null);
    }

    static final long NO_CLOCK_MS = 600_000;     // sim: a search ends by its node budget, never by the wall clock

    /** One search from {@code from} (the feet) as the game's first segment runs it: Baritone's own timeouts. Null path: none found. */
    static IPath search(CalculationContext c, int[] from, Goal goal) {
        BetterBlockPos start = new BetterBlockPos(from[0], from[1], from[2]);
        AStarPathFinder f = new AStarPathFinder(start, start.x, start.y, start.z, goal, new Favoring(null, c), c);
        PathCalculationResult r = f.calculate(Baritone.settings().primaryTimeoutMS.value, Baritone.settings().failureTimeoutMS.value);
        return r.getPath().orElse(null);
    }
}
