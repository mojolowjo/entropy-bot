package io.github.mojolowjo.entropybot.nav.forkjar;

import baritone.api.pathing.calc.IPath;
import baritone.api.pathing.calc.IPathCost;
import baritone.api.pathing.calc.IPricedPath;
import baritone.api.pathing.calc.PathMemory;
import baritone.api.pathing.movement.IMovement;
import baritone.api.utils.BetterBlockPos;
import baritone.behavior.PathBuild;
import baritone.pathing.calc.AStarPathFinder;
import baritone.pathing.movement.Movement;
import baritone.pathing.movement.MovementHelper;
import baritone.pathing.movement.Moves;
import baritone.pathing.precompute.Ternary;
import baritone.utils.BlockStateInterface;
import baritone.utils.pathing.Favoring;
import baritone.utils.pathing.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.moves.MovesMatchForkTest;
import io.github.mojolowjo.entropybot.nav.price.PricingMatchForkTest;
import io.github.mojolowjo.entropybot.nav.rules.RulesMatchForkTest;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.rules.SearchContextTest;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest;
import io.github.mojolowjo.entropybot.nav.world.GridView;
import io.github.mojolowjo.entropybot.sim.Scenario;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.PathComputationType;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Off Baritone, step 9h: the fork's side of the "matches the fork" tests, asked of the fork's jar. {@link ForkPhotoTest}
 * writes its answers down (the photo) and, while the jar is here, checks that the photo is still true. The tests themselves
 * need neither. This whole package goes with the jar (step 9i).
 */
final class ForkSides {
    private ForkSides() {}

    // ---- settings, tools, prices ----

    /** The fork's default of a setting, as our config would hold it. */
    static Function<String, Object> settings() throws Exception {
        Constructor<?> k = baritone.api.Settings.class.getDeclaredConstructor();
        k.setAccessible(true);
        Object settings = k.newInstance();
        return name -> {
            try {
                Field f = settings.getClass().getField(name);
                Object setting = f.get(settings);
                Object def = setting.getClass().getField("defaultValue").get(setting);
                return def instanceof List<?> l ? List.copyOf(l) : def;
            } catch (NoSuchFieldException e) {
                return "no such Baritone setting";
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(name, e);
            }
        };
    }

    static void prices(ForkPhoto.Rows out) throws Exception {
        try (Held h = new Held(NavConfig.defaults())) {
            ForkMirror.Context c = ForkMirror.context(SearchContextTest.pricesContext(), null);
            SearchContextTest.ask(new SearchContextTest.Prices() {
                @Override public double place(int x, int y, int z, BlockState s) { return c.costOfPlacingAt(x, y, z, s); }
                @Override public double breaking(int x, int y, int z, BlockState s) { return c.breakCostMultiplierAt(x, y, z, s); }
                @Override public double bucket() { return c.placeBucketCost(); }
                @Override public double waterWalk() { return c.waterWalkSpeed; }
            }, out);
        }
    }

    /** The fork's global settings set to a config until closed. */
    record Held(Map<String, Object> old) implements AutoCloseable {
        Held(NavConfig cfg) throws Exception { this(ForkMirror.apply(cfg)); }
        @Override public void close() throws Exception { ForkMirror.restore(old); }
    }

    // ---- block rules ----

    static RulesMatchForkTest.Asker rules(NavConfig cfg) throws Exception {
        Held held = new Held(cfg);
        return new RulesMatchForkTest.Asker() {
            ForkMirror.Context c;
            BlockStateInterface b;

            @Override public void world(GridView g, SearchContext ours) throws Exception {
                c = ForkMirror.context(ours, null);
                b = c.bsi;
            }
            @Override public Object[] ask(int x, int y, int z, BlockState at) {
                return new Object[]{MovementHelper.canWalkThrough(b, x, y, z), MovementHelper.canWalkOn(b, x, y, z), MovementHelper.canWalkThroughBlockState(at).name(),
                        MovementHelper.canWalkOnBlockState(at).name(), MovementHelper.fullyPassableBlockState(at).name(), MovementHelper.avoidBreaking(b, x, y, z, at),
                        MovementHelper.avoidBreakingWhy(b, x, y, z, at), MovementHelper.avoidWalkingInto(at), MovementHelper.isReplaceable(x, y, z, at, b),
                        MovementHelper.canPlaceAgainst(b, x, y, z), MovementHelper.isFlowing(x, y, z, at, b), MovementHelper.isWater(at), MovementHelper.isLava(at),
                        MovementHelper.isLiquid(at), MovementHelper.isBlockNormalCube(at),
                        "" + MovementHelper.isTransparent(at.getBlock()) + MovementHelper.isClimbable(at.getBlock()) + MovementHelper.isBottomSlab(at),
                        MovementHelper.canWalkThrough(c, x, y, z), MovementHelper.canWalkOn(c, x, y, z), MovementHelper.fullyPassable(c, x, y, z),
                        MovementHelper.mustBeSolidToWalkOn(c, x, y, z, at), MovementHelper.canUseFrostWalker(c, at), MovementHelper.getMiningDurationTicks(c, x, y, z, true)};
            }
            @Override public void close() throws Exception { held.close(); }
        };
    }

    static void kept(ForkPhoto.Rows out) throws Exception {
        final int x = RulesMatchForkTest.X, y = RulesMatchForkTest.Y, z = RulesMatchForkTest.Z;
        Object owner = new Object();
        try (Held h = new Held(NavConfig.defaults())) {
            baritone.pathing.movement.KeepCells.hold(owner, new BlockPos(x, y, z));
            ForkMirror.Bsi b = ForkMirror.bsi(RulesMatchForkTest.keptWorld());
            BlockState stone = Blocks.STONE.defaultBlockState();
            RulesMatchForkTest.keptRow(out, MovementHelper.avoidBreaking(b, x, y, z, stone), MovementHelper.avoidBreakingWhy(b, x, y, z, stone),
                    MovementHelper.avoidBreaking(b, x + 1, y, z, stone));
        } finally {
            baritone.pathing.movement.KeepCells.release(owner);
        }
    }

    static void falling(ForkPhoto.Rows out) throws Exception {
        final int x = RulesMatchForkTest.X, y = RulesMatchForkTest.Y, z = RulesMatchForkTest.Z;
        baritone.pathing.movement.CostAdvisor a = new baritone.pathing.movement.CostAdvisor() {
            @Override public Object begin() { return null; }
            @Override public double breakMultiplier(Object t, int x, int y, int z, BlockState s, BlockStateInterface v) {
                return v.get0(x, y + 1, z).getBlock() instanceof FallingBlock ? RulesMatchForkTest.FORBIDDEN : 2;
            }
            @Override public double placeCost(Object t, int x, int y, int z, BlockState s, BlockStateInterface v, double d) { return Double.NaN; }
        };
        try (Held h = new Held(NavConfig.defaults())) {
            ForkMirror.Context c = ForkMirror.context(RulesMatchForkTest.fallingContext(RulesMatchForkTest.fallingWorld()), a);
            BlockState dirt = Blocks.DIRT.defaultBlockState();
            RulesMatchForkTest.fallingRow(out, MovementHelper.getMiningDurationTicksUnderBroken(c, x, y, z, dirt), MovementHelper.getMiningDurationTicks(c, x, y, z, dirt, false));
        }
    }

    // ---- moves ----

    static List<String> catalog() {
        List<String> out = new ArrayList<>();
        for (Moves m : Moves.values()) out.add(m.name() + " " + m.xOffset + " " + m.yOffset + " " + m.zOffset + " " + m.dynamicXZ + " " + m.dynamicY);
        return out;
    }

    /** MovesMatchForkTest's advisor in the fork's shape. */
    static final class MovesAdvisor implements baritone.pathing.movement.CostAdvisor {
        @Override public Object begin() { return null; }
        @Override public double breakMultiplier(Object t, int x, int y, int z, BlockState s, BlockStateInterface v) {
            return v.get0(x, y + 1, z).getBlock() instanceof FallingBlock ? ActionCosts.COST_INF : ((x + z) & 1) == 0 ? 2 : Double.NaN;
        }
        @Override public double placeCost(Object t, int x, int y, int z, BlockState s, BlockStateInterface v, double d) {
            return ((x ^ z) & 1) == 0 ? 7 : Double.NaN;
        }
    }

    static MovesMatchForkTest.Mover moves(MovesMatchForkTest.Setup setup) throws Exception {
        Held held = new Held(setup.cfg());
        return new MovesMatchForkTest.Mover() {
            final Moves[] moves = Moves.values();
            final MutableMoveResult r = new MutableMoveResult();
            ForkMirror.Context c;

            @Override public void world(SearchContext ours) throws Exception { c = ForkMirror.context(ours, setup.advisor() ? new MovesAdvisor() : null); }
            @Override public void price(int i, int x, int y, int z, int[] dest, double[] cost) {
                r.reset();
                moves[i].apply(c, x, y, z, r);
                dest[0] = r.x;
                dest[1] = r.y;
                dest[2] = r.z;
                cost[0] = r.cost;
            }
            @Override public void close() throws Exception { held.close(); }
        };
    }

    // ---- search ----

    /** SearchMatchForkTest's advisor in the fork's shape. */
    static final class SearchAdvisor implements baritone.pathing.movement.CostAdvisor {
        @Override public Object begin() { return null; }
        @Override public double breakMultiplier(Object t, int x, int y, int z, BlockState s, BlockStateInterface v) {
            return v.get0(x, y + 1, z).getBlock() instanceof FallingBlock ? ActionCosts.COST_INF : ((x + z) & 3) == 0 ? 3 : Double.NaN;
        }
        @Override public double placeCost(Object t, int x, int y, int z, BlockState s, BlockStateInterface v, double d) {
            return ((x ^ z) & 1) == 0 ? 9 : Double.NaN;
        }
        @Override public double moveMultiplier(Object t, int x, int y, int z) { return ((x * 7 + z) & 7) == 0 ? 1.5 : Double.NaN; }
        @Override public double moveExtra(Object t, int x, int y, int z, BlockStateInterface v) { return y < 60 ? 2 : Double.NaN; }
    }

    /** The fork's goal of the same name as SearchMatchForkTest.goals gives. */
    static baritone.api.pathing.goals.Goal goal(Scenario s, String name) {
        int fx = s.feet[0], fy = s.feet[1], fz = s.feet[2];
        String[] w = name.split(" ");
        return switch (w[0]) {
            case "block" -> new baritone.api.pathing.goals.GoalBlock(Integer.parseInt(w[1]), Integer.parseInt(w[2]), Integer.parseInt(w[3]));
            case "y" -> new baritone.api.pathing.goals.GoalYLevel(Integer.parseInt(w[1]));
            case "near" -> new baritone.api.pathing.goals.GoalNear(new BlockPos(fx + 20, fy, fz - 20), 3);
            case "xz" -> new baritone.api.pathing.goals.GoalXZ(fx - 200, fz + 150);
            default -> throw new IllegalArgumentException("a goal the fork's side does not know: " + name);
        };
    }

    private static AStarPathFinder finder(Scenario s, String goal, ForkMirror.Context c, IPath favoured) {
        BetterBlockPos start = new BetterBlockPos(s.feet[0], s.feet[1], s.feet[2]);
        AStarPathFinder f = new AStarPathFinder(start, start.x, start.y, start.z, goal(s, goal), new Favoring(favoured, c), c);
        f.costQuery(SearchMatchForkTest.MAX_NODES, Double.POSITIVE_INFINITY);
        return f;
    }

    static SearchMatchForkTest.Side search() {
        return new SearchMatchForkTest.Side() {
            IPath last;

            @Override public SearchMatchForkTest.Answer search(Scenario s, SearchMatchForkTest.NamedGoal g, NavConfig cfg, SearchContext ours, boolean favour) throws Exception {
                try (Held h = new Held(cfg)) {
                    AStarPathFinder f = finder(s, g.name(), ForkMirror.context(ours, ours.advisor == null ? null : new SearchAdvisor()), favour ? last : null);
                    baritone.api.utils.PathCalculationResult r = f.calculate(SearchMatchForkTest.NO_CLOCK_MS, SearchMatchForkTest.NO_CLOCK_MS);
                    IPath p = last = r.getPath().orElse(null);
                    List<String> cells = new ArrayList<>();
                    List<Double> steps = new ArrayList<>();
                    if (p != null) {
                        for (BetterBlockPos b : p.positions()) cells.add(b.x + " " + b.y + " " + b.z);
                        for (IMovement m : p.movements()) steps.add(m.getCost());
                    }
                    return new SearchMatchForkTest.Answer(r.getType().name(), f.stop().name(), cells, steps, p == null ? Double.NaN : p.ticksRemainingFrom(0), f.nodesOpened());
                }
            }
        };
    }

    // ---- pricing ----

    /** The fork's facts: MovementHelper over the fork's view of the same cells (its settings applied by ForkMirror). */
    private static PathBuild.CellFacts facts(BlockStateInterface bsi) {
        return new PathBuild.CellFacts() {
            @Override public boolean walkThrough(BlockState s, int x, int y, int z) { return MovementHelper.canWalkThrough(bsi, x, y, z, s); }
            @Override public boolean fullyPassable(BlockState s, int x, int y, int z) {
                Ternary t = MovementHelper.fullyPassableBlockState(s);
                return t == Ternary.YES || t == Ternary.MAYBE && s.isPathfindable(PathComputationType.LAND);
            }
            @Override public boolean walkOn(BlockState s, int x, int y, int z) { return MovementHelper.canWalkOn(bsi, x, y, z, s); }
            @Override public boolean avoidWalkingInto(BlockState s) { return MovementHelper.avoidWalkingInto(s); }
        };
    }

    private static String seen(PathBuild.Seen s) { return s == null ? "null" : s.bits() + "/" + s.block(); }

    private static String decision(PathMemory.Decision<Object> d) {
        StringBuilder c = new StringBuilder();
        if (d.cells() != null) for (PathMemory.Cell x : d.cells()) c.append(x.text()).append(';');
        return d.kind() + " " + d.answer() + " i" + d.index() + " [" + c + "] " + d.dropped();
    }

    static PricingMatchForkTest.Route route(Scenario s, SearchMatchForkTest.ScenarioView view, SearchMatchForkTest.NamedGoal g, NavConfig cfg, SearchContext ours) throws Exception {
        // everything the fork reads its settings for is worked out here, while they are held
        try (Held h = new Held(cfg)) {
            AStarPathFinder f = finder(s, g.name(), ForkMirror.context(ours, ours.advisor == null ? null : new SearchAdvisor()), null);
            IPath p = f.calculate(SearchMatchForkTest.NO_CLOCK_MS, SearchMatchForkTest.NO_CLOCK_MS).getPath().orElse(null);
            if (p == null) return null;
            int n = p.positions().size();
            if (n < 2) return new Made(n, null, null, null);
            Map<PathMemory.Cell, BlockState> changed = new HashMap<>();
            PathBuild.CellFacts facts = facts(ForkMirror.bsi(view));
            Function<PathMemory.Cell, PathBuild.Seen> read = c -> PathBuild.classify(changed.getOrDefault(c, view.get0(c.x(), c.y(), c.z())), c.x(), c.y(), c.z(), true, facts);
            PathBuild.Built<PathBuild.Seen> b = PathBuild.build(List.of(p), List.of(PathBuild.along(f::nodeCost, p)), List.of(PathBuild.snapshot(p, read)));
            return new Made(n, moves(p), build(b), asks(p, b, view, changed, read));
        }
    }

    record Made(int cells, List<String> moves, String build, List<String> asks) implements PricingMatchForkTest.Route {}

    private static List<String> moves(IPath path) {
        List<String> out = new ArrayList<>();
        for (IMovement im : path.movements()) {
            Movement m = (Movement) im;
            List<String> breaks = new ArrayList<>(), valid = new ArrayList<>();
            for (BlockPos p : m.toBreakAll()) breaks.add(PricingMatchForkTest.txt(p.getX(), p.getY(), p.getZ()));
            for (BetterBlockPos p : m.getValidPositions()) valid.add(PricingMatchForkTest.txt(p.x, p.y, p.z));
            out.add("breaks " + breaks + "|places " + (m.placeAt() == null ? "none" : PricingMatchForkTest.txt(m.placeAt().x, m.placeAt().y, m.placeAt().z)) + "|valid " + valid);
        }
        return out;
    }

    /** The watched cells by their text: the map itself has another order in every JVM. */
    private static List<PathMemory.Cell> watched(PathBuild.Built<PathBuild.Seen> b) {
        return b.path().watched().keySet().stream().sorted(java.util.Comparator.comparing(PathMemory.Cell::text)).toList();
    }

    private static String build(PathBuild.Built<PathBuild.Seen> b) {
        StringBuilder cells = new StringBuilder(), cum = new StringBuilder(), w = new StringBuilder();
        for (PathMemory.Cell c : b.cells()) cells.append(c.text()).append(';');
        for (int i = 0; i < b.path().size(); i++) cum.append(b.path().cum(i)).append(';');
        for (PathMemory.Cell c : watched(b)) {
            PathMemory.Watch<PathBuild.Seen> x = b.path().watched().get(c);
            w.append(c.text()).append('=').append(x.lastMove()).append(',').append(seen(x.was())).append(',').append(x.breaks()).append(',').append(x.places()).append(';');
        }
        return "cells " + cells + "|cum " + cum + "|segOf " + java.util.Arrays.toString(b.segOf()) + " posOf " + java.util.Arrays.toString(b.posOf()) + "|watch " + w;
    }

    private static List<String> asks(IPath path, PathBuild.Built<PathBuild.Seen> b, SearchMatchForkTest.ScenarioView view, Map<PathMemory.Cell, BlockState> changed,
                                     Function<PathMemory.Cell, PathBuild.Seen> read) {
        PathMemory<String, Object, PathBuild.Seen> m = new PathMemory<>();
        IPricedPath.Limits lim = new IPricedPath.Limits(PricingMatchForkTest.FRESH_MS, PricingMatchForkTest.HOLD_MS, PricingMatchForkTest.OFF, PricingMatchForkTest.NEAR);
        PathMemory.Stamp stamp = new PathMemory.Stamp(Map.of("canSprint", true), Map.of(), Map.of());
        BetterBlockPos s0 = path.getSrc();
        PathMemory.Cell from = new PathMemory.Cell(s0.x, s0.y, s0.z);
        Function<int[], PathMemory.Now<PathBuild.Seen>> now = p -> new PathMemory.Now<>(new PathMemory.Cell(p[0], p[1], p[2]),
                path.getGoal() != null && path.getGoal().isInGoal(p[0], p[1], p[2]), "w", () -> stamp, 1, () -> PathBuild.blocks(read::apply));
        int[] at0 = {s0.x, s0.y, s0.z};
        m.ask("G", now.apply(at0), lim);
        m.started("G", from, "run");
        m.landed("G", "run", IPathCost.Answer.complete(b.path().total()), b.path(), from, "w", stamp, 1, null);
        List<int[]> cells = new ArrayList<>();
        for (BetterBlockPos p : path.positions()) cells.add(new int[]{p.x, p.y, p.z});
        List<String> out = new ArrayList<>();
        for (int[] p : PricingMatchForkTest.askedFrom(cells)) out.add(decision(m.ask("G", now.apply(p), lim)));
        List<PathMemory.Cell> keys = watched(b);
        if (keys.isEmpty()) return out;
        PathMemory.Cell c = keys.get((keys.size() * 2) / 3);
        changed.put(c, PricingMatchForkTest.changed(view.get0(c.x(), c.y(), c.z())));
        out.add("after " + c.text() + " changed: " + decision(m.ask("G", now.apply(at0), lim)));
        return out;
    }
}
