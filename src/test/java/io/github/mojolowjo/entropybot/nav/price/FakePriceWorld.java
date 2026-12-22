package io.github.mojolowjo.entropybot.nav.price;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.rules.BlockRules;
import io.github.mojolowjo.entropybot.nav.rules.BodySnapshot;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.world.BlockView;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * A PriceWorld over a test BlockView: the start and feet set by the test, the searches run inline (or held until
 * {@link #runHeld} when {@link #hold} is set), the lines kept. Test helper (nav step 7).
 */
public final class FakePriceWorld implements PriceWorld {
    final BlockView view;
    NavConfig config = NavConfig.defaults();
    BodySnapshot body = BodySnapshot.bare();
    public BetterBlockPos start;
    public Object world = "world";
    java.nio.file.Path routesDir;
    public boolean hold;
    final ArrayDeque<Runnable> held = new ArrayDeque<>();
    public final List<String> debug = new ArrayList<>(), said = new ArrayList<>();
    int contexts;
    /** todo 8: the running walk's count, off unless a test sets it. */
    public int offBlocks, offTicks;
    /** todo 2: the context this world gives (null: the plain one of {@link #config} and {@link #body}), its rules and favouring. */
    public java.util.function.Supplier<SearchContext> maker;
    public BlockRules made;
    public java.util.function.Consumer<io.github.mojolowjo.entropybot.nav.search.Favoring> favour = f -> {};

    public FakePriceWorld(BlockView view, BetterBlockPos start) {
        this.view = view;
        this.start = start;
    }

    @Override public boolean onGameThread() { return true; }
    @Override public BetterBlockPos start() { return start; }
    @Override public BetterBlockPos feet() { return start; }
    @Override public Object world() { return world; }
    @Override public BlockView view() { return view; }
    @Override public BlockRules rules() { return made != null ? made : new BlockRules(config); }
    @Override public void favour(io.github.mojolowjo.entropybot.nav.search.goals.Goal goal, io.github.mojolowjo.entropybot.nav.search.Favoring f) { favour.accept(f); bad.accept(goal, f); }
    @Override public boolean ownWay(io.github.mojolowjo.entropybot.nav.search.goals.Goal goal) { return own.test(goal); }
    /** todo 7b: what each goal's searches pay more for, and which goals have a way of their own. */
    public java.util.function.BiConsumer<io.github.mojolowjo.entropybot.nav.search.goals.Goal, io.github.mojolowjo.entropybot.nav.search.Favoring> bad = (g, f) -> {};
    public java.util.function.Predicate<io.github.mojolowjo.entropybot.nav.search.goals.Goal> own = g -> false;
    @Override public int offRouteBlocks() { return offBlocks; }
    @Override public int offRouteTicks() { return offTicks; }
    @Override public java.nio.file.Path routesDir() { return routesDir; }
    @Override public void debug(String line) { debug.add(line); }
    @Override public void say(String line) { said.add(line); }

    @Override
    public Priced context() {
        contexts++;
        SearchContext c = maker != null ? maker.get() : new SearchContext(config, rules(), view, body, null);
        return new Priced(c, PriceStamp.of(c, body));
    }

    @Override
    public PathMemory.Stamp stampNow() {
        return context().stamp();
    }

    @Override
    public Executor executor() {
        return r -> {
            if (hold) held.add(r);
            else r.run();
        };
    }

    /** Runs the held searches (they land at the next tick). */
    public void runHeld() {
        while (!held.isEmpty()) held.poll().run();
    }
}
