package io.github.mojolowjo.entropybot.commands;

import baritone.api.pathing.calc.IPathCost;
import baritone.api.pathing.calc.IPricedPath;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalGetToBlock;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * todo 2, the seam: our nav's pricing ({@code nav/price}, a port of the fork's) spoken to as the fork's {@link IPricedPath},
 * so {@link LivePathPrice} keeps one set of rules (first-answer clock, holds, sweep, lava, pickaxe breaks) whichever nav
 * prices. Goals and answers are carried over one for one; the reasons are the same words on both sides (NavPricedPathTest).
 * Only the asking half: {@link #walk} is never true (our pilot takes the kept path itself, NavPricing#offer), and no first
 * segment is offered to the stand, which only Baritone could walk. Pure (JUnit: NavPricedPathTest). Loader notes: none.
 */
final class NavPricedPath implements IPricedPath {
    private final Supplier<io.github.mojolowjo.entropybot.nav.price.IPricedPath> ours;

    NavPricedPath(Supplier<io.github.mojolowjo.entropybot.nav.price.IPricedPath> ours) { this.ours = ours; }

    /** Our goal for the fork's: the three kinds a walk is priced with. */
    static io.github.mojolowjo.entropybot.nav.search.goals.Goal goal(Goal g) {
        if (g == null) return null;
        if (g instanceof GoalGetToBlock b) return new io.github.mojolowjo.entropybot.nav.search.goals.GoalGetToBlock(b.getGoalPos());
        if (g instanceof GoalBlock b) return new io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock(b.getGoalPos());
        if (g instanceof baritone.api.pathing.goals.GoalYLevel l) return new io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel(l.level, l.level);
        throw new IllegalArgumentException("no walk is priced with a " + g.getClass().getSimpleName());
    }

    /** The fork's answer for ours. */
    static IPathCost.Answer answer(io.github.mojolowjo.entropybot.nav.price.IPathCost.Answer a) {
        if (a == null) return null;
        if (a.noPath) return IPathCost.Answer.none(a.reason);
        return (a.complete ? IPathCost.Answer.complete(a.ticks) : IPathCost.Answer.about(a.ticks)).withPath(a.path);
    }

    static io.github.mojolowjo.entropybot.nav.price.IPricedPath.Limits limits(Limits l) {
        return new io.github.mojolowjo.entropybot.nav.price.IPricedPath.Limits(l.keepTicks(), l.noPathKeepTicks(), l.maxSegments(), l.maxRunning(),
                l.reserveForRunning(), l.researchMinTicks(), l.queueKeepTicks());
    }

    @Override public CompletableFuture<IPathCost.Answer> price(Goal goal, int keepTicks, int maxSegments) {
        return ours.get().price(goal(goal), keepTicks, maxSegments).thenApply(NavPricedPath::answer);
    }

    @Override public CompletableFuture<IPathCost.Answer> price(Goal goal, Limits limits) {
        return ours.get().price(goal(goal), limits(limits)).thenApply(NavPricedPath::answer);
    }

    @Override public boolean walk(Goal goal) { return false; }

    @Override public String walkWhy() { return "our nav's priced path is walked by our pilot, not by Baritone"; }

    @Override public void runningGoal(Goal goal) { ours.get().runningGoal(goal(goal)); }

    @Override public void orderStarted() { ours.get().orderStarted(); }

    @Override public long queueLandings() { return ours.get().queueLandings(); }

    @Override public int firstAnswersPending() { return ours.get().firstAnswersPending(); }

    @Override public SearchCalc lastCalc(Goal goal) {
        var c = ours.get().lastCalc(goal(goal));
        return c == null ? null : new SearchCalc(c.stop(), c.answer(), c.nodesOpened(), c.best(), c.start(), c.segStart(), goal, c.segments(), c.exhausted(), c.budget());
    }

    @Override public List<String> drainDrops() { return ours.get().drainDrops(); }

    @Override public long landingOf(Goal goal) { return ours.get().landingOf(goal(goal)); }

    @Override public int pending() { return ours.get().pending(); }

    @Override public boolean cancel(Goal goal) { return ours.get().cancel(goal(goal)); }

    @Override public String failure(Goal goal) { return ours.get().failure(goal(goal)); }

    @Override public long[] askCounts() { return ours.get().askCounts(); }

    @Override public long[] searchCounts() { return ours.get().searchCounts(); }

    @Override public long[] joinCounts() { return ours.get().joinCounts(); }

    @Override public long[] routeCounts() { return ours.get().routeCounts(); }

    @Override public long[] cpuCounts() { return ours.get().cpuCounts(); }

    @Override public void forget() { ours.get().forget(); }

    /** The kept path's cells to {@code goal}; empty when none is kept. */
    List<BlockPos> keptCells(Goal goal) {
        List<BlockPos> out = new ArrayList<>();
        for (var seg : ours.get().keptSegments(goal(goal))) out.addAll(seg.positions());
        return out;
    }
}
