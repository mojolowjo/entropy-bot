package io.github.mojolowjo.entropybot.nav.rules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * nav step 4 check (to-do/nav-steps-1-6.md): on the same cells, every planning answer of our {@link BlockRules} and
 * {@link SearchContext} equals what the fork's {@code MovementHelper} /
 * {@code CalculationContext} answered (its photo: {@link ForkPhoto}). The cells: every
 * block in the registry (up to 12 of its states each) in eight neighbourhoods (open ground, water above, water and
 * lava beside, an unsupported falling block beside, stacked on itself, a low ceiling, next to a deep snow pile, a
 * cached-only column), read at the cell, above and below it, under three configs (Baritone's defaults; the fork's
 * water, lava and under-water switches on; walk-on-water, walk-on-lava, strict liquids and the block lists changed).
 */
public class RulesMatchForkTest {

    public static final int X = 0, Y = 64, Z = 0, SKETCH_X = 200;

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    static List<BlockState> sampleStates() {
        List<BlockState> out = new ArrayList<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            List<BlockState> all = b.getStateDefinition().getPossibleStates();
            int step = Math.max(1, all.size() / 12);
            for (int i = 0; i < all.size(); i += step) out.add(all.get(i));
            out.add(b.defaultBlockState());
        }
        return out;
    }

    /** The neighbourhoods: each puts the sampled state at the cell (cx Y Z) and its surroundings. */
    static List<BiConsumer<GridView, BlockState>> setups() {
        BlockState WATER = Blocks.WATER.defaultBlockState();
        BlockState LAVA = Blocks.LAVA.defaultBlockState();
        BlockState FLOWING_WATER = Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 3);
        return List.of(
                (g, s) -> g.set(X, Y, Z, s),
                (g, s) -> g.set(X, Y, Z, s).set(X, Y + 1, Z, WATER),
                (g, s) -> g.set(X, Y, Z, s).set(X + 1, Y, Z, WATER).set(X - 1, Y, Z, LAVA).set(X, Y, Z + 1, FLOWING_WATER),
                (g, s) -> g.set(X, Y, Z, s).set(X + 1, Y, Z, Blocks.SAND.defaultBlockState()).set(X + 1, Y - 1, Z, Blocks.AIR.defaultBlockState())
                        .set(X, Y + 1, Z, Blocks.GRAVEL.defaultBlockState()),
                (g, s) -> g.set(X, Y, Z, s).set(X, Y + 1, Z, s).set(X, Y - 1, Z, s),
                (g, s) -> g.set(X, Y, Z, s).set(X, Y + 2, Z, Blocks.STONE.defaultBlockState()),
                (g, s) -> g.set(X, Y, Z, s).set(X + 1, Y - 1, Z, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 7))
                        .set(X, Y - 1, Z, Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 8)),
                (g, s) -> g.set(SKETCH_X, Y, Z, s));
    }

    static List<NavConfig> configs() {
        NavConfig d = NavConfig.defaults();
        NavConfig.Moves m = d.moves();
        NavConfig.Breaking b = d.breaking();
        NavConfig forkSwitches = d.withMoves(new NavConfig.Moves(m.allowSprint(), m.allowParkour(), m.allowParkourPlace(), m.allowParkourAscend(),
                        m.allowDiagonalDescend(), m.allowDiagonalAscend(), m.allowDownward(), m.allowJumpAtBuildLimit(), m.allowVines(),
                        m.allowWalkOnBottomSlab(), m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(), m.allowWaterBucketFall(),
                        m.maxFallHeightNoWater(), m.maxFallHeightBucket(), m.jumpPenalty(), m.walkOnWaterOnePenalty(),
                        true, 5.0, m.strictLiquidCheck(), m.blocksToAvoid()))
                .withBreaking(new NavConfig.Breaking(b.allowBreak(), b.allowBreakAnyway(), b.blockBreakAdditionalPenalty(), b.blocksToDisallowBreaking(),
                        b.blocksToAvoidBreaking(), b.avoidBreakingMultiplier(), true, true, b.avoidUpdatingFallingBlocks(), b.considerPotionEffects(),
                        b.useSwordToMine(), b.itemSaver(), b.itemSaverThreshold(), b.autoTool(), b.assumeExternalAutoTool(), b.preferSilkTouch()));
        NavConfig odd = d.withMoves(new NavConfig.Moves(false, true, true, false, true, true, false, true, true,
                        false, true, true, true, false, 5, 30, 1.0, 1.0, false, 0.0, true, List.of(Blocks.COBBLESTONE, Blocks.TRIPWIRE)))
                .withBreaking(new NavConfig.Breaking(false, List.of(Blocks.DIRT), 3.0, List.of(Blocks.GRAVEL), b.blocksToAvoidBreaking(), 4.0,
                        false, false, false, b.considerPotionEffects(), b.useSwordToMine(), b.itemSaver(), b.itemSaverThreshold(), b.autoTool(),
                        b.assumeExternalAutoTool(), b.preferSilkTouch()));
        return List.of(d, forkSwitches, odd);
    }

    /** The questions of one cell, in order: the parts of an answer. */
    static final String[] QUESTIONS = {"canWalkThrough", "canWalkOn", "canWalkThroughBlockState", "canWalkOnBlockState", "fullyPassableBlockState",
            "avoidBreaking", "avoidBreakingWhy", "avoidWalkingInto", "isReplaceable", "canPlaceAgainst", "isFlowing", "isWater", "isLava", "isLiquid",
            "isBlockNormalCube", "isTransparent+isClimbable+isBottomSlab", "ctx canWalkThrough", "ctx canWalkOn", "ctx fullyPassable",
            "mustBeSolidToWalkOn", "canUseFrostWalker", "getMiningDurationTicks"};

    public static ForkPhoto.Names names() { return new ForkPhoto.Names(i -> "dy " + (i - 1), QUESTIONS); }

    /** One side's rules under one config. */
    public interface Side { Asker under(NavConfig cfg) throws Exception; }

    /** Answers {@link #QUESTIONS} for a cell of a world; closed when the config is done with. */
    public interface Asker extends AutoCloseable {
        /** The world the next cells are in, with our context over it. */
        void world(GridView g, SearchContext ours) throws Exception;
        Object[] ask(int x, int y, int z, BlockState at);
        @Override default void close() throws Exception {}
    }

    static Asker ours(NavConfig cfg) {
        return new Asker() {
            GridView g;
            SearchContext c;

            @Override public void world(GridView g, SearchContext ours) { this.g = g; this.c = ours; }
            @Override public Object[] ask(int x, int y, int z, BlockState at) {
                BlockRules r = c.rules;
                return new Object[]{r.canWalkThrough(g, x, y, z), r.canWalkOn(g, x, y, z), r.canWalkThroughBlockState(at).name(), r.canWalkOnBlockState(at).name(),
                        BlockRules.fullyPassableBlockState(at).name(), r.avoidBreaking(g, x, y, z, at), r.avoidBreakingWhy(g, x, y, z, at), r.avoidWalkingInto(at),
                        BlockRules.isReplaceable(x, y, z, at, g), BlockRules.canPlaceAgainst(g, x, y, z), BlockRules.isFlowing(x, y, z, at, g), BlockRules.isWater(at),
                        BlockRules.isLava(at), BlockRules.isLiquid(at), BlockRules.isBlockNormalCube(at),
                        "" + BlockRules.isTransparent(at.getBlock()) + BlockRules.isClimbable(at.getBlock()) + BlockRules.isBottomSlab(at),
                        BlockRules.canWalkThrough(c, x, y, z), BlockRules.canWalkOn(c, x, y, z), BlockRules.fullyPassable(c, x, y, z),
                        BlockRules.mustBeSolidToWalkOn(c, x, y, z, at), BlockRules.canUseFrostWalker(c, at), BlockRules.getMiningDurationTicks(c, x, y, z, true)};
            }
        };
    }

    /** Every cell asked of {@code side}: a row per config, neighbourhood and block state, an answer per height. */
    public static void ask(Side side, ForkPhoto.Rows out) throws Exception {
        BodySnapshot body = BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_SHOVEL), new ItemStack(Items.IRON_AXE));
        body = new BodySnapshot(body.hotbar(), 0, -1, -1, 2, 1f, 20, false, true, false); // frost walker II
        List<BlockState> states = sampleStates();
        List<NavConfig> configs = configs();
        List<BiConsumer<GridView, BlockState>> setups = setups();
        for (NavConfig cfg : configs) {
            BlockRules rules = new BlockRules(cfg);
            try (Asker asker = side.under(cfg)) {
                for (BiConsumer<GridView, BlockState> setup : setups) {
                    for (BlockState s : states) {
                        if (s.is(Blocks.HONEY_BLOCK) || s.is(Blocks.SCAFFOLDING) || (s.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock
                                && !s.getValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN)
                                && s.getValue(net.minecraft.world.level.block.TrapDoorBlock.HALF) == net.minecraft.world.level.block.state.properties.Half.TOP
                                && s.getFluidState().isEmpty())) {
                            continue;                                          // ours on purpose (m0j 2026-11-30 edge lanes): honey walked on, scaffolding climbed, a shut top trapdoor walked on
                        }
                        GridView g = GridView.flat().liveWithin(100);
                        setup.accept(g, s);
                        asker.world(g, new SearchContext(cfg, rules, g, body, null));
                        int cx = g.get0(SKETCH_X, Y, Z) == s && s != Blocks.AIR.defaultBlockState() ? SKETCH_X : X;
                        List<String> answers = new ArrayList<>(3);
                        for (int dy = -1; dy <= 1; dy++) {
                            StringBuilder a = new StringBuilder();
                            for (Object o : asker.ask(cx, Y + dy, Z, g.get0(cx, Y + dy, Z))) a.append(a.isEmpty() ? "" : "|").append(o);
                            answers.add(a.toString());
                        }
                        out.row("cfg#" + configs.indexOf(cfg) + " setup#" + setups.indexOf(setup) + " " + s, answers);
                    }
                }
            }
        }
    }

    @Test
    void everyRuleAnswersAsTheFork() throws Exception {
        ForkPhoto.Seen seen = ForkPhoto.compare("rules", names(), out -> ask(RulesMatchForkTest::ours, out));
        assertTrue(seen.answers() * QUESTIONS.length > 100_000, "compared only " + seen);
    }

    /** The world of the kept cell: a stone at (X Y Z) that a running job is for. */
    public static GridView keptWorld() { return GridView.flat().set(X, Y, Z, Blocks.STONE.defaultBlockState()); }

    /** The kept cell's answers in a row: may it be broken, why, and the same of the cell beside it. */
    public static void keptRow(ForkPhoto.Rows out, boolean avoid, String why, boolean beside) throws Exception {
        out.row("a stone the job keeps", List.of(avoid + "|" + why + "|" + beside));
    }

    public static ForkPhoto.Names keptNames() { return new ForkPhoto.Names(i -> "", "avoidBreaking", "avoidBreakingWhy", "avoidBreaking beside it"); }

    @Test
    void keptCellIsNeverBrokenLikeTheFork() throws Exception {
        GridView g = keptWorld();
        BlockRules rules = new BlockRules(NavConfig.defaults(), (x, y, z) -> x == X && y == Y && z == Z);
        BlockState stone = Blocks.STONE.defaultBlockState();
        assertTrue(rules.avoidBreaking(g, X, Y, Z, stone));
        ForkPhoto.compare("rules-kept", keptNames(), out -> keptRow(out, rules.avoidBreaking(g, X, Y, Z, stone), rules.avoidBreakingWhy(g, X, Y, Z, stone),
                rules.avoidBreaking(g, X + 1, Y, Z, stone)));
    }

    /** Dirt under sand. */
    public static GridView fallingWorld() {
        return GridView.flat().set(X, Y, Z, Blocks.DIRT.defaultBlockState()).set(X, Y + 1, Z, Blocks.SAND.defaultBlockState());
    }

    public static final double FORBIDDEN = 1_000_000;

    /** Our context over the falling block's world: the advisor forbids breaking any block with a falling block above it (in the view it is shown). */
    public static SearchContext fallingContext(GridView g) {
        NavConfig cfg = NavConfig.defaults();
        CostAdvisor a = new CostAdvisor() {
            @Override public double breakMultiplier(int x, int y, int z, BlockState s, io.github.mojolowjo.entropybot.nav.world.BlockView v) {
                return v.get0(x, y + 1, z).getBlock() instanceof net.minecraft.world.level.block.FallingBlock ? FORBIDDEN : 2;
            }
            @Override public double placeCost(int x, int y, int z, BlockState s, io.github.mojolowjo.entropybot.nav.world.BlockView v, double d) { return Double.NaN; }
        };
        return new SearchContext(cfg, new BlockRules(cfg), g, BodySnapshot.holding(new ItemStack(Items.IRON_SHOVEL)), a);
    }

    public static void fallingRow(ForkPhoto.Rows out, double underBroken, double withSand) throws Exception {
        out.row("dirt under sand", List.of(underBroken + "|" + withSand));
    }

    public static ForkPhoto.Names fallingNames() { return new ForkPhoto.Names(i -> "", "ticks with the sand already broken", "ticks with the sand"); }

    @Test
    void miningUnderABrokenFallingBlockAsksTheAdvisorAsTheFork() throws Exception {
        SearchContext ours = fallingContext(fallingWorld());
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        double o = BlockRules.getMiningDurationTicksUnderBroken(ours, X, Y, Z, dirt), sand = BlockRules.getMiningDurationTicks(ours, X, Y, Z, dirt, false);
        assertTrue(o < FORBIDDEN, "judged with the sand already broken: " + o);
        assertEquals(FORBIDDEN, sand, "seen with the sand: forbidden");
        ForkPhoto.compare("rules-falling", fallingNames(), out -> fallingRow(out, o, sand));
        assertNull(ours.advisorFailure());
    }
}
