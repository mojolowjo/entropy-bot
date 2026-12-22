package io.github.mojolowjo.entropybot.nav.price;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.moves.MoveShape;
import io.github.mojolowjo.entropybot.nav.price.PathBuild.Seen;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.AStarPathFinder;
import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest.NamedGoal;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest.ScenarioView;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import io.github.mojolowjo.entropybot.sim.Scenario;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Nav step 7's check: on the routes of the step 6 milestone (every 4th sim world, its goals, defaults and parkour + advisor),
 * our pricing pieces give what the fork's gave (its photo: {@link ForkPhoto}). Per route: (1) every move's cells (MoveShape;
 * the fork's Movement objects: toBreakAll in order, placeAt, getValidPositions in iteration order); (2) the kept path built
 * from the segment (PathBuild: cells, costs along, each move's positions, every watched cell with its last move, its read as
 * Seen and its planned break or place); (3) the path memory over that path (PathMemory): an ask from every 3rd cell, from two
 * blocks off the path, and after a watched cell changes, each decision's kind, price, index, cells and drop reason. The
 * fork's PricedPath itself needed a running Baritone; these are the parts it was built from.
 */
public class PricingMatchForkTest {

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    public static String txt(int x, int y, int z) { return x + " " + y + " " + z; }

    /** What one side made of a route. */
    public interface Route {
        int cells();
        /** (1) a text per move: what it breaks, where it places, which cells are valid on it. */
        List<String> moves();
        /** (2) the kept path: cells, costs along, segments and positions, watched cells. */
        String build();
        /** (3) a text per ask of the memory, the last one after a watched cell changed. */
        List<String> asks();
    }

    /** One side: its route to the goal under {@code cfg} (our context over the world given); null: no path. */
    public interface Side { Route route(Scenario s, ScenarioView v, NamedGoal g, NavConfig cfg, SearchContext ours) throws Exception; }

    public static ForkPhoto.Names names() {
        // a row's answers are its moves (three parts), its one build (four) or its asks; the row's key says which
        return new ForkPhoto.Names(i -> "#" + i);
    }

    /** Every route asked of {@code side}: rows for its length, its moves, its build and its asks. */
    public static void ask(Side side, ForkPhoto.Rows out) throws Exception {
        BlockRules goalRules = new BlockRules(NavConfig.defaults());
        for (java.nio.file.Path file : SearchMatchForkTest.worlds()) {
            Scenario s = Scenario.read(file);
            ScenarioView view = new ScenarioView(s);
            for (int setup = 0; setup < 2; setup++) {
                NavConfig cfg = setup == 0 ? NavConfig.defaults() : SearchMatchForkTest.parkourConfig();
                BlockRules rules = new BlockRules(cfg);
                for (NamedGoal g : SearchMatchForkTest.goals(s, view, goalRules)) {
                    String where = file.getFileName() + (setup == 0 ? " defaults " : " parkour+advisor ") + g.name();
                    Route r = side.route(s, view, g, cfg, new SearchContext(cfg, rules, view, SearchMatchForkTest.body(),
                            setup == 0 ? null : new SearchMatchForkTest.OurAdvisor()));
                    out.row(where + " cells", List.of(r == null ? "no path" : "" + r.cells()));
                    if (r == null || r.cells() < 2) continue;
                    out.row(where + " moves", r.moves());
                    out.row(where + " build", List.of(r.build()));
                    out.row(where + " asks", r.asks());
                }
            }
        }
    }

    /** The asks' numbers, the same for both sides. */
    public static final int FRESH_MS = 6000, HOLD_MS = 1200, OFF = 16, NEAR = 4;

    /** Where the memory is asked from: every 3rd cell of the path, then two blocks beside its middle. */
    public static List<int[]> askedFrom(List<int[]> path) {
        List<int[]> at = new ArrayList<>();
        for (int i = 0; i < path.size(); i += 3) at.add(path.get(i));
        int[] mid = path.get(path.size() / 2);
        at.add(new int[]{mid[0] + 2, mid[1], mid[2]});
        return at;
    }

    /** What a changed cell becomes: glass (or air, for glass). */
    public static BlockState changed(BlockState was) { return was.is(Blocks.GLASS) ? Blocks.AIR.defaultBlockState() : Blocks.GLASS.defaultBlockState(); }

    static String seen(Seen s) { return s == null ? "null" : s.bits() + "/" + s.block(); }

    static String decision(PathMemory.Decision<Object> d) {
        StringBuilder c = new StringBuilder();
        if (d.cells() != null) for (PathMemory.Cell x : d.cells()) c.append(x.text()).append(';');
        return d.kind() + " " + d.answer() + " i" + d.index() + " [" + c + "] " + d.dropped();
    }

    static Route ours(Scenario s, ScenarioView view, NamedGoal g, NavConfig cfg, SearchContext c) {
        BetterBlockPos start = new BetterBlockPos(s.feet[0], s.feet[1], s.feet[2]);
        AStarPathFinder of = new AStarPathFinder(start, start.x, start.y, start.z, g.ours(), Favoring.none(), c)
                .costQuery(SearchMatchForkTest.MAX_NODES, Double.POSITIVE_INFINITY);
        Path op = of.calculate(SearchMatchForkTest.NO_CLOCK_MS, SearchMatchForkTest.NO_CLOCK_MS).getPath().orElse(null);
        if (op == null) return null;
        Map<PathMemory.Cell, BlockState> changed = new HashMap<>();
        PathBuild.CellFacts facts = KeptAnswers.facts(c.rules, view);
        Function<PathMemory.Cell, Seen> read = q -> PathBuild.classify(changed.getOrDefault(q, view.get0(q.x(), q.y(), q.z())), q.x(), q.y(), q.z(), true, facts);
        return new Route() {
            final PathBuild.Built<Seen> b = op.positions().size() < 2 ? null
                    : PathBuild.build(List.of(op), List.of(PathBuild.along(of::nodeCost, op)), List.of(PathBuild.snapshot(op, read)));

            /** The watched cells by their text: the map itself has another order in every JVM. */
            private List<PathMemory.Cell> watched() { return b.path().watched().keySet().stream().sorted(java.util.Comparator.comparing(PathMemory.Cell::text)).toList(); }

            @Override public int cells() { return op.positions().size(); }

            @Override public List<String> moves() {
                List<String> out = new ArrayList<>();
                for (Step st : op.steps()) {
                    MoveShape sh = MoveShape.of(st.move(), st.src(), st.dest());
                    List<String> breaks = new ArrayList<>(), valid = new ArrayList<>();
                    for (BetterBlockPos p : sh.breaks()) breaks.add(txt(p.x, p.y, p.z));
                    for (BetterBlockPos p : sh.valid()) valid.add(txt(p.x, p.y, p.z));
                    out.add("breaks " + breaks + "|places " + (sh.place() == null ? "none" : txt(sh.place().x, sh.place().y, sh.place().z)) + "|valid " + valid);
                }
                return out;
            }

            @Override public String build() {
                StringBuilder cells = new StringBuilder(), cum = new StringBuilder(), w = new StringBuilder();
                for (PathMemory.Cell q : b.cells()) cells.append(q.text()).append(';');
                for (int i = 0; i < b.path().size(); i++) cum.append(b.path().cum(i)).append(';');
                for (PathMemory.Cell q : watched()) {
                    PathMemory.Watch<Seen> x = b.path().watched().get(q);
                    w.append(q.text()).append('=').append(x.lastMove()).append(',').append(seen(x.was())).append(',').append(x.breaks()).append(',').append(x.places()).append(';');
                }
                return "cells " + cells + "|cum " + cum + "|segOf " + java.util.Arrays.toString(b.segOf()) + " posOf " + java.util.Arrays.toString(b.posOf()) + "|watch " + w;
            }

            @Override public List<String> asks() {
                PathMemory<String, Object, Seen> m = new PathMemory<>();
                IPricedPath.Limits lim = new IPricedPath.Limits(FRESH_MS, HOLD_MS, OFF, NEAR);
                PathMemory.Stamp stamp = new PathMemory.Stamp(Map.of("canSprint", true), Map.of(), Map.of());
                PathMemory.Cell from = new PathMemory.Cell(start.x, start.y, start.z);
                Function<int[], PathMemory.Now<Seen>> now = p -> new PathMemory.Now<>(new PathMemory.Cell(p[0], p[1], p[2]),
                        op.getGoal() != null && op.getGoal().isInGoal(p[0], p[1], p[2]), "w", () -> stamp, 1, () -> PathBuild.blocks(read::apply));
                int[] at0 = {start.x, start.y, start.z};
                m.ask("G", now.apply(at0), lim);
                m.started("G", from, "run");
                m.landed("G", "run", IPathCost.Answer.complete(b.path().total()), b.path(), from, "w", stamp, 1, null);
                List<int[]> cells = new ArrayList<>();
                for (BetterBlockPos p : op.positions()) cells.add(new int[]{p.x, p.y, p.z});
                List<String> out = new ArrayList<>();
                for (int[] p : askedFrom(cells)) out.add(decision(m.ask("G", now.apply(p), lim)));
                // a watched cell of a later move changes: the memory judges it at the next ask
                List<PathMemory.Cell> keys = watched();
                if (keys.isEmpty()) return out;
                PathMemory.Cell q = keys.get((keys.size() * 2) / 3);
                changed.put(q, changed(view.get0(q.x(), q.y(), q.z())));
                out.add("after " + q.text() + " changed: " + decision(m.ask("G", now.apply(at0), lim)));
                return out;
            }
        };
    }

    @Test
    void ourPricingPiecesGiveTheForksOnTheMilestoneRoutes() throws Exception {
        int[] routes = {0};
        ForkPhoto.Seen seen = ForkPhoto.compare("pricing", names(), out -> ask(PricingMatchForkTest::ours, (key, answers) -> {
            if (key.endsWith(" build")) routes[0]++;
            out.row(key, answers);
        }));
        System.out.println("[nav step 7] " + routes[0] + " routes, " + seen.answers() + " answers compared");
        assertTrue(routes[0] >= 200, "too few routes to test much: " + routes[0]);
    }
}
