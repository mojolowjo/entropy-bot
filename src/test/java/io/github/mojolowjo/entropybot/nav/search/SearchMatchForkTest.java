package io.github.mojolowjo.entropybot.nav.search;

import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.CostAdvisor;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalNear;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalXZ;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalYLevel;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.util.BetterWorldBorder;
import io.github.mojolowjo.entropybot.nav.world.BlockView;
import io.github.mojolowjo.entropybot.sim.Scenario;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * nav step 6, the milestone (to-do/nav-steps-1-6.md): on the sim's real game worlds (the 100 cubes Tester 2 saved,
 * 65 x 65 x 65 around each spawn, every block state as the game had it), our A* finds the same route at the same cost
 * as the fork's A* did (its photo: {@link ForkPhoto}): the same result kind, the same stop reason, the same cells in the same order, the same step
 * prices, the same node count. Both sides saw the same world and priced digging with the same tool (ours). Each search is bounded by nodes, not the clock, so it is repeatable. Two setups: Baritone's
 * defaults; and parkour and diagonals on with a cost advisor and the first search's path favoured (backtracking).
 */
public class SearchMatchForkTest {

    public static final int MAX_NODES = 20_000;
    public static final long NO_CLOCK_MS = 600_000;

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    /** A scenario cube as a BlockView: the saved states; a cell the file holds none for is bedrock (as sim/SimSearch). */
    public static final class ScenarioView extends BlockView {
        private final Scenario s;
        private final BlockState[] cells;

        public ScenarioView(Scenario s) {
            super(new BetterWorldBorder(new WorldBorder()), -64, 384);
            this.s = s;
            Map<String, BlockState> parsed = new HashMap<>();
            cells = new BlockState[s.size()];
            for (int y = 0; y < s.sy; y++) for (int z = 0; z < s.sz; z++) for (int x = 0; x < s.sx; x++) {
                String id = s.blockAt(s.x0 + x, s.y0 + y, s.z0 + z);
                cells[s.index(s.x0 + x, s.y0 + y, s.z0 + z)] = parsed.computeIfAbsent(id, ScenarioView::parse);
            }
        }

        static BlockState parse(String id) {
            if (Scenario.NOT_LOADED.equals(id)) return Blocks.BEDROCK.defaultBlockState();
            try {
                return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), id, false).blockState();
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
                throw new IllegalStateException("a saved block state the game cannot read: " + id, e);
            }
        }

        @Override public BlockState get0(int x, int y, int z) {
            int i = s.index(x, y, z);
            return i < 0 ? Blocks.BEDROCK.defaultBlockState() : cells[i];
        }
        @Override public boolean isLoaded(int x, int z) { return true; }
        @Override public boolean worldContainsLoadedChunk(int x, int z) { return true; }
    }

    /** A goal and its name; the fork's side makes its own goal from the name (nav/forkjar/ForkSides). */
    public record NamedGoal(String name, Goal ours) {}

    public static List<NamedGoal> goals(Scenario s, ScenarioView v, BlockRules rules) {
        List<NamedGoal> out = new ArrayList<>();
        int fx = s.feet[0], fy = s.feet[1], fz = s.feet[2];
        Random r = new Random(fx * 31L + fz * 17L + fy);
        int found = 0;
        for (int tries = 0; tries < 4000 && found < 5; tries++) {
            int x = fx + r.nextInt(57) - 28, z = fz + r.nextInt(57) - 28, y = fy + r.nextInt(21) - 10;
            if (rules.canWalkOn(v, x, y - 1, z) && rules.canWalkThrough(v, x, y, z) && rules.canWalkThrough(v, x, y + 1, z)) {
                out.add(new NamedGoal("block " + x + " " + y + " " + z, new GoalBlock(x, y, z)));
                found++;
            }
        }
        out.add(new NamedGoal("y " + (fy - 12), new GoalYLevel(fy - 12)));
        out.add(new NamedGoal("y " + (fy + 9), new GoalYLevel(fy + 9)));
        out.add(new NamedGoal("near", new GoalNear(new net.minecraft.core.BlockPos(fx + 20, fy, fz - 20), 3)));
        out.add(new NamedGoal("xz far", new GoalXZ(fx - 200, fz + 150)));
        return out;
    }

    public static final class OurAdvisor implements CostAdvisor {
        @Override public double breakMultiplier(int x, int y, int z, BlockState s, BlockView v) {
            return v.get0(x, y + 1, z).getBlock() instanceof FallingBlock ? ActionCosts.COST_INF : ((x + z) & 3) == 0 ? 3 : Double.NaN;
        }
        @Override public double placeCost(int x, int y, int z, BlockState s, BlockView v, double d) { return ((x ^ z) & 1) == 0 ? 9 : Double.NaN; }
        @Override public double moveMultiplier(int x, int y, int z) { return ((x * 7 + z) & 7) == 0 ? 1.5 : Double.NaN; }
        @Override public double moveExtra(int x, int y, int z, BlockView v) { return y < 60 ? 2 : Double.NaN; }
    }

    public static NavConfig parkourConfig() {
        NavConfig d = NavConfig.defaults();
        NavConfig.Moves m = d.moves();
        return d.withMoves(new NavConfig.Moves(true, true, true, true, true, true, m.allowDownward(), true /* the fork reads its world otherwise */,
                m.allowVines(), m.allowWalkOnBottomSlab(), m.allowWalkOnMagmaBlocks(), m.assumeWalkOnWater(), m.assumeWalkOnLava(), m.allowWaterBucketFall(),
                m.maxFallHeightNoWater(), m.maxFallHeightBucket(), m.jumpPenalty(), m.walkOnWaterOnePenalty(), m.pathUnderWater(), m.lavaCellCost(),
                m.strictLiquidCheck(), m.blocksToAvoid()));
    }

    /** One search's end. */
    public record Answer(String type, String stop, List<String> cells, List<Double> stepCosts, double ticks, int nodes) {
        /** The answer's parts as the photo keeps them ({@link #names}). */
        String parts() { return type + "|" + stop + "|" + String.join(",", cells) + "|" + stepCosts + "|" + ticks + "|" + nodes; }
    }

    static Answer ours(PathCalculationResult r, AStarPathFinder f) {
        List<String> cells = new ArrayList<>();
        List<Double> steps = new ArrayList<>();
        Path p = r.getPath().orElse(null);
        if (p != null) {
            for (BetterBlockPos b : p.positions()) cells.add(b.x + " " + b.y + " " + b.z);
            for (Step s : p.steps()) steps.add(s.cost());
        }
        return new Answer(r.getType().name(), f.stop().name(), cells, steps, p == null ? Double.NaN : p.ticksRemainingFrom(0), f.nodesOpened());
    }

    public static ForkPhoto.Names names() { return new ForkPhoto.Names(i -> i == 0 ? "defaults" : "parkour+advisor", "end", "stop", "cells", "step costs", "ticks", "nodes"); }

    /** One side's searches in one world. */
    public interface Side {
        /** The search under {@code cfg}, our context over the world given (an advisor in it: the side uses its own of the same rule). {@code favour}: the path of the side's own last search is favoured. */
        Answer search(Scenario s, NamedGoal g, NavConfig cfg, SearchContext ours, boolean favour) throws Exception;
    }

    static Side ours() {
        return new Side() {
            Path last;

            @Override public Answer search(Scenario s, NamedGoal g, NavConfig cfg, SearchContext c, boolean favour) {
                BetterBlockPos start = new BetterBlockPos(s.feet[0], s.feet[1], s.feet[2]);
                Favoring f = favour ? new Favoring(last == null ? null : last.positions(), cfg.search().backtrackCostFavoringCoefficient()) : Favoring.none();
                AStarPathFinder a = new AStarPathFinder(start, start.x, start.y, start.z, g.ours(), f, c).costQuery(MAX_NODES, Double.POSITIVE_INFINITY);
                PathCalculationResult r = a.calculate(NO_CLOCK_MS, NO_CLOCK_MS);
                last = r.getPath().orElse(null);
                if (r.failure() != null) throw new AssertionError(g.name() + ": the search failed: " + r.failure());
                if (c.advisorFailure() != null) throw new AssertionError(g.name() + ": advisor failed: " + c.advisorFailure());
                return SearchMatchForkTest.ours(r, a);
            }
        };
    }

    /** Every 4th world of the sim: 25 worlds, all biomes of the batch. */
    public static List<java.nio.file.Path> worlds() throws Exception {
        java.nio.file.Path dir = java.nio.file.Path.of(SearchMatchForkTest.class.getResource("/scenarios/worlds").toURI());
        List<java.nio.file.Path> files, out = new ArrayList<>();
        try (var st = Files.list(dir)) {
            files = st.filter(f -> f.toString().endsWith(".json.gz")).sorted().toList();
        }
        assertTrue(files.size() >= 100, "the sim's worlds: " + files.size());
        for (int i = 0; i < files.size(); i += 4) out.add(files.get(i));
        return out;
    }

    public static BodySnapshot body() {
        return BodySnapshot.holding(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_SHOVEL), new ItemStack(Items.IRON_AXE));
    }

    /** Every search asked of {@code side}: a row per world and goal, an answer per setup. */
    public static void ask(Side side, ForkPhoto.Rows out) throws Exception {
        NavConfig d = NavConfig.defaults(), pk = parkourConfig();
        BlockRules dRules = new BlockRules(d), pkRules = new BlockRules(pk);
        for (java.nio.file.Path file : worlds()) {
            Scenario s = Scenario.read(file);
            ScenarioView view = new ScenarioView(s);
            for (NamedGoal g : goals(s, view, dRules)) {
                String one = side.search(s, g, d, new SearchContext(d, dRules, view, body(), null), false).parts();
                // setup 2: parkour, diagonals, advisor, the first path favoured
                String two = side.search(s, g, pk, new SearchContext(pk, pkRules, view, body(), new OurAdvisor()), true).parts();
                out.row(file.getFileName() + " " + g.name(), List.of(one, two));
            }
        }
    }

    @Test
    void ourSearchFindsTheForksRoutesOnTheSimWorlds() throws Exception {
        Map<String, Integer> kinds = new TreeMap<>();
        ForkPhoto.Seen seen = ForkPhoto.compare("search", names(), out -> ask(ours(), (key, answers) -> {
            for (int i = 0; i < answers.size(); i++) kinds.merge(names().at().apply(i) + " " + answers.get(i).split("\\|")[0], 1, Integer::sum);
            out.row(key, answers);
        }));
        System.out.println("[nav milestone] " + seen.answers() + " searches compared, kinds " + kinds);
        assertTrue(kinds.getOrDefault("defaults SUCCESS_TO_GOAL", 0) >= 50, "too few searches reach their goal to test much: " + kinds);
    }
}
