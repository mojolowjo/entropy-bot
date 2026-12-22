package io.github.mojolowjo.entropybot.nav.moves;

import org.junit.jupiter.api.AfterEach;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.cost.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.CostAdvisor;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * nav step 5 check (to-do/nav-steps-1-6.md): every entry of our {@link MoveCatalog} gives the same destination and
 * the same cost, to the last bit, as the fork's {@code Moves} gave from the same cell (its photo: {@link ForkPhoto}). The cells: every cell of a
 * 10x10x10 box in 60 seeded random worlds of awkward blocks (water still and flowing, lava, gravel and sand, ladders,
 * vines, soul sand, magma, slabs, stairs, snow layers, lily pads, carpets, doors, glass, ice, leaves, farmland), under
 * four setups (Baritone's defaults; the fork's water and lava switches; parkour and diagonals on, no sprint, a water
 * bucket; a cost advisor that prices breaks and places).
 */
public class MovesMatchForkTest {

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    static BlockState[] palette() {
        return new BlockState[]{
                Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(),
                Blocks.AIR.defaultBlockState(), Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState(), Blocks.STONE.defaultBlockState(),
                Blocks.DIRT.defaultBlockState(), Blocks.GRAVEL.defaultBlockState(), Blocks.SAND.defaultBlockState(),
                Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState(), Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 2),
                Blocks.LAVA.defaultBlockState(), Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, 4),
                Blocks.LADDER.defaultBlockState(), Blocks.VINE.defaultBlockState(), Blocks.SOUL_SAND.defaultBlockState(), Blocks.MAGMA_BLOCK.defaultBlockState(),
                Blocks.STONE_SLAB.defaultBlockState(), Blocks.STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP),
                Blocks.OAK_STAIRS.defaultBlockState(), Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST),
                Blocks.SNOW.defaultBlockState(), Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 3),
                Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, 6), Blocks.LILY_PAD.defaultBlockState(),
                Blocks.WHITE_CARPET.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState(), Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, true),
                Blocks.IRON_DOOR.defaultBlockState(), Blocks.GLASS.defaultBlockState(), Blocks.ICE.defaultBlockState(), Blocks.OAK_LEAVES.defaultBlockState(),
                Blocks.FARMLAND.defaultBlockState(), Blocks.OAK_FENCE.defaultBlockState(), Blocks.OAK_FENCE_GATE.defaultBlockState(),
                Blocks.COBWEB.defaultBlockState(), Blocks.TORCH.defaultBlockState(), Blocks.SHORT_GRASS.defaultBlockState(), Blocks.BEDROCK.defaultBlockState()};
    }

    static GridView world(long seed) {
        Random r = new Random(seed);
        BlockState[] p = palette();
        GridView g = GridView.flat();
        int airBias = r.nextInt(4); // some worlds open, some packed
        for (int x = -1; x <= 10; x++)
            for (int y = 60; y <= 72; y++)
                for (int z = -1; z <= 10; z++) {
                    BlockState s = r.nextInt(4) < airBias ? Blocks.AIR.defaultBlockState() : p[r.nextInt(p.length)];
                    g.set(x, y, z, s);
                }
        return g;
    }

    public static NavConfig.Moves moves(NavConfig.Moves m, boolean sprint, boolean parkour, boolean diagonals, boolean underWater, double lavaCell) {
        return new NavConfig.Moves(sprint, parkour, parkour, parkour, diagonals, diagonals, m.allowDownward(), parkour /* jump at build limit: the fork reads its world otherwise */,
                m.allowVines(), m.allowWalkOnBottomSlab(), m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(), m.allowWaterBucketFall(),
                m.maxFallHeightNoWater(), m.maxFallHeightBucket(), m.jumpPenalty(), m.walkOnWaterOnePenalty(), underWater, lavaCell, m.strictLiquidCheck(),
                m.blocksToAvoid());
    }

    public record Setup(String name, NavConfig cfg, BodySnapshot body, boolean advisor) {}

    static List<Setup> setups() {
        NavConfig d = NavConfig.defaults();
        BodySnapshot tools = BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_SHOVEL), new ItemStack(Items.IRON_AXE));
        BodySnapshot bucket = new BodySnapshot(tools.hotbar(), 0, -1, -1, 0, 1f, 20, true, true, false);
        BodySnapshot frost = new BodySnapshot(tools.hotbar(), 0, -1, -1, 2, 1f, 20, false, true, false);
        NavConfig.Breaking b = d.breaking();
        NavConfig nextTo = d.withMoves(moves(d.moves(), true, false, false, true, 6.0)).withBreaking(new NavConfig.Breaking(b.allowBreak(), b.allowBreakAnyway(),
                b.blockBreakAdditionalPenalty(), b.blocksToDisallowBreaking(), b.blocksToAvoidBreaking(), b.avoidBreakingMultiplier(), true, true,
                b.avoidUpdatingFallingBlocks(), b.considerPotionEffects(), b.useSwordToMine(), b.itemSaver(), b.itemSaverThreshold(), b.autoTool(),
                b.assumeExternalAutoTool(), b.preferSilkTouch()));
        return List.of(new Setup("defaults", d, tools, false),
                new Setup("fork water/lava switches, frost walker", nextTo, frost, false),
                new Setup("parkour + diagonals, no sprint, bucket", d.withMoves(moves(d.moves(), false, true, true, false, 0)), bucket, false),
                new Setup("parkour + diagonals + sprint, advisor", d.withMoves(moves(d.moves(), true, true, true, false, 0)), tools, true));
    }

    /** Ours: forbids breaking under a falling block (judged in the view it is shown), doubles other breaks, places for 7. */
    static final class OurAdvisor implements CostAdvisor {
        @Override public double breakMultiplier(int x, int y, int z, BlockState s, BlockView v) {
            return v.get0(x, y + 1, z).getBlock() instanceof FallingBlock ? ActionCosts.COST_INF : ((x + z) & 1) == 0 ? 2 : Double.NaN;
        }
        @Override public double placeCost(int x, int y, int z, BlockState s, BlockView v, double d) { return ((x ^ z) & 1) == 0 ? 7 : Double.NaN; }
    }

    /** How many of our moves the fork has: the first ones; ours after them (diagonal jumps, m0j 2026-11-29) have no answer to match. */
    static final int FORK_MOVES = MoveCatalog.values().length - 4;

    /** One side's moves under one setup. */
    public interface Side { Mover under(Setup setup) throws Exception; }

    /** Prices a move of the catalog from a cell of a world; closed when the setup is done with. */
    public interface Mover extends AutoCloseable {
        void world(SearchContext ours) throws Exception;
        /** Move {@code i} from the cell: where it ends (x, y, z) and its cost. */
        void price(int i, int x, int y, int z, int[] dest, double[] cost);
        @Override default void close() throws Exception {}
    }

    static Mover ours(Setup setup) {
        return new Mover() {
            final MoveCatalog[] moves = MoveCatalog.values();
            final MutableMoveResult r = new MutableMoveResult();
            SearchContext c;

            @Override public void world(SearchContext ours) {
                failed();
                c = ours;
            }
            @Override public void price(int i, int x, int y, int z, int[] dest, double[] cost) {
                r.reset();
                moves[i].apply(c, x, y, z, r);
                dest[0] = r.x;
                dest[1] = r.y;
                dest[2] = r.z;
                cost[0] = r.cost;
            }
            private void failed() { if (c != null && c.advisorFailure() != null) throw new AssertionError("advisor failed: " + c.advisorFailure()); }
            @Override public void close() { failed(); }
        };
    }

    static final int WORLDS = 60, SIDE = 10, LOW = 61;

    public static ForkPhoto.Names names() {
        return new ForkPhoto.Names(i -> {
            int cell = i / FORK_MOVES;
            return MoveCatalog.values()[i % FORK_MOVES] + " from " + cell / (SIDE * SIDE) + " " + (LOW + cell / SIDE % SIDE) + " " + cell % SIDE;
        }, "goes", "cost");
    }

    /** Every move from every cell asked of {@code side}: a row per setup and world. */
    public static void ask(Side side, ForkPhoto.Rows out) throws Exception {
        int[] d = new int[3];
        double[] cost = new double[1];
        for (Setup setup : setups()) {
            BlockRules rules = new BlockRules(setup.cfg());
            try (Mover mover = side.under(setup)) {
                for (long seed = 1; seed <= WORLDS; seed++) {
                    GridView g = world(seed * 7919 + setup.name().length());
                    mover.world(new SearchContext(setup.cfg(), rules, g, setup.body(), setup.advisor() ? new OurAdvisor() : null));
                    List<String> answers = new ArrayList<>(SIDE * SIDE * SIDE * FORK_MOVES);
                    for (int x = 0; x < SIDE; x++)
                        for (int y = LOW; y < LOW + SIDE; y++)
                            for (int z = 0; z < SIDE; z++)
                                for (int i = 0; i < FORK_MOVES; i++) {
                                    mover.price(i, x, y, z, d, cost);
                                    // the end as an offset from the cell; a move that never set it leaves 0 0 0
                                    answers.add((d[0] == 0 && d[1] == 0 && d[2] == 0 ? "nowhere" : (d[0] - x) + " " + (d[1] - y) + " " + (d[2] - z)) + "|" + cost[0]);
                                }
                    out.row(setup.name() + ", world " + seed, answers);
                }
            }
        }
    }

    /** The catalog as text, a line per move: its name, offsets and which of them the move works out itself. */
    static List<String> catalog() {
        List<String> out = new ArrayList<>();
        for (MoveCatalog o : List.of(MoveCatalog.values()).subList(0, FORK_MOVES)) {
            out.add(o + " " + o.xOffset + " " + o.yOffset + " " + o.zOffset + " " + o.dynamicXZ + " " + o.dynamicY);
        }
        return out;
    }

    @Test
    void theCatalogIsTheForksMovesInOrder() throws Exception {
        // diagonal jumps (m0j 2026-11-29): our own moves come after the fork's, which stay in the fork's order
        ForkPhoto.compare("move-catalog", new ForkPhoto.Names(i -> "move " + i), out -> out.row("Moves", catalog()));
        assertEquals("[PARKOUR_DIAG_NORTHEAST, PARKOUR_DIAG_NORTHWEST, PARKOUR_DIAG_SOUTHEAST, PARKOUR_DIAG_SOUTHWEST]",
                List.of(MoveCatalog.values()).subList(FORK_MOVES, MoveCatalog.values().length).toString());
    }

    @AfterEach
    void tuned() { Tuning.reset(); }

    @Test
    void landingOnACropBedCostsMore_walkingOnItDoesNot() {
        assertEquals(Tuning.get("nav.trampleTicks"), BlockRules.landing(Blocks.FARMLAND.defaultBlockState()));
        assertEquals(0, BlockRules.landing(Blocks.DIRT.defaultBlockState()));
    }

    @Test
    void everyMovePricesAsTheFork() throws Exception {
        Tuning.set("nav.trampleTicks", 0);                 // on purpose (off-baritone 2g): the fork lands on a crop bed for nothing
        long[] finite = {0};
        ForkPhoto.compare("moves", names(), out -> ask(MovesMatchForkTest::ours, (key, answers) -> {
            for (String a : answers) if (Double.parseDouble(a.substring(a.indexOf('|') + 1)) < ActionCosts.COST_INF) finite[0]++;
            out.row(key, answers);
        }));
        assertTrue(finite[0] > 50_000, "only " + finite[0] + " finite prices: the worlds test too little");
    }
}
