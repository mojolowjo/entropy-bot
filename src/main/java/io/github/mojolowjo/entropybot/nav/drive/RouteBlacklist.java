package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.nav.search.Favoring;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.search.Step;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * todo 7b (m0j 2026-12-16: a walk that fails because of its route makes the bad stretch bad, not the target): the stretches
 * where a planned move failed, each for the goal it failed on the way to. The first failure makes the move and the next cells
 * dear for that goal's searches (its price and its walk alike); the same move failing again is not taken at all. A stretch
 * goes when its time is up, a block near it changed or a new order starts; the count of failures toward the goal stays until
 * its own time is up or the new order. The goal's own cells are never dear, only the move into them.
 * Game thread. Pure (JUnit: RouteBlacklistTest). Loader notes: none.
 */
final class RouteBlacklist {
    /** nav.blacklistAhead, nav.badStretchTicks, nav.blacklistS in ticks. */
    record Limits(int ahead, double dear, long keepTicks) {}

    private record Move(BetterBlockPos from, BetterBlockPos to) {
        @Override public String toString() { return at(from) + " to " + at(to); }
    }

    private static final class Entry {
        final Goal goal;
        final Move move;
        final List<BetterBlockPos> ahead;
        final double dear;
        long made;
        int failed = 1;

        Entry(Goal goal, Move move, List<BetterBlockPos> ahead, double dear, long made) {
            this.goal = goal;
            this.move = move;
            this.ahead = ahead;
            this.dear = dear;
            this.made = made;
        }

        boolean near(int x, int y, int z) {
            if (near(move.from, x, y, z) || near(move.to, x, y, z)) return true;
            for (BetterBlockPos c : ahead) if (near(c, x, y, z)) return true;
            return false;
        }

        private static boolean near(BetterBlockPos c, int x, int y, int z) {
            return Math.abs(c.x - x) <= NEAR && Math.abs(c.y - y) <= NEAR && Math.abs(c.z - z) <= NEAR;
        }
    }

    static final int NEAR = 2;                                                // structural: design 7b, a block within 2 cells of the stretch
    static final int MAX = 64;                                                // structural: a bound, the oldest goes first

    private final List<Entry> entries = new ArrayList<>();                    // oldest first
    private final Map<Goal, List<Long>> fails = new HashMap<>();              // when each walk toward the goal failed
    private final Map<Move, Set<Goal>> movesOf = new HashMap<>();             // measured only: does a move fail for more than one goal
    private final Consumer<String> say;
    /** A goal's stretches changed: what is kept for it is out of date (the goal, why). */
    private final java.util.function.BiConsumer<Goal, String> changed;
    private long made, blocked, expired, near, sharedMoves;

    RouteBlacklist(Consumer<String> say, java.util.function.BiConsumer<Goal, String> changed) {
        this.say = say;
        this.changed = changed;
    }

    /** The move at {@code index} of {@code path} failed on the way to {@code goal}. False: no such move, nothing made. */
    boolean failed(Goal goal, Path path, int index, String why, Limits lim, long now) {
        if (goal == null || path == null || index < 0 || index >= path.steps().size()) return false;
        Step s = path.steps().get(index);
        Move m = new Move(s.src(), s.dest());
        fails.computeIfAbsent(goal, g -> new ArrayList<>()).add(now);
        Set<Goal> of = movesOf.computeIfAbsent(m, k -> new HashSet<>());
        if (of.add(goal) && of.size() > 1) {
            sharedMoves++;
            say.accept("bad stretch: " + m + " failed for " + of.size() + " goals now");
        }
        Entry e = null;
        for (Entry x : entries) if (x.goal.equals(goal) && x.move.equals(m)) e = x;
        String line;
        if (e != null) {
            e.failed++;
            e.made = now;
            entries.remove(e);                                               // the newest again
            entries.add(e);
            blocked++;
            line = m + " failed " + e.failed + " times on the way to " + goal + ", it is not taken any more";
        } else {
            List<BetterBlockPos> ahead = new ArrayList<>();
            for (int i = index; i < path.steps().size() && ahead.size() < lim.ahead(); i++) {
                BetterBlockPos c = path.steps().get(i).dest();
                if (!goal.isInGoal(c.x, c.y, c.z)) ahead.add(c);
            }
            if (entries.size() >= MAX) {
                Entry old = entries.remove(0);
                out(old, "more than " + MAX + " kept");
            }
            entries.add(new Entry(goal, m, List.copyOf(ahead), lim.dear(), now));
            made++;
            line = m + " and " + ahead.size() + " cells ahead cost more on the way to " + goal;
        }
        say.accept("bad stretch: " + line + " (" + why + ")");
        changed.accept(goal, line);
        return true;
    }

    /** What a search to {@code goal} pays more for. */
    void price(Goal goal, Favoring f) {
        for (Entry e : entries) {
            if (!e.goal.equals(goal)) continue;
            f.addMove(BetterBlockPos.longHash(e.move.from), BetterBlockPos.longHash(e.move.to), e.failed > 1 ? Double.POSITIVE_INFINITY : e.dear);
            for (BetterBlockPos c : e.ahead) f.add(BetterBlockPos.longHash(c), e.dear / e.ahead.size());
        }
    }

    /** Some stretch is bad on the way to {@code goal}. */
    boolean has(Goal goal) {
        for (Entry e : entries) if (e.goal.equals(goal)) return true;
        return false;
    }

    /** Some move is not taken on the way to {@code goal}. */
    boolean blocks(Goal goal) {
        for (Entry e : entries) if (e.failed > 1 && e.goal.equals(goal)) return true;
        return false;
    }

    /** Walks toward {@code goal} that failed by their route, in this order and not too long ago. */
    int fails(Goal goal) {
        List<Long> at = fails.get(goal);
        return at == null ? 0 : at.size();
    }

    /** How a found route goes: null when nothing is bad for its goal. */
    String goes(Goal goal, Path path) {
        Set<BetterBlockPos> bad = new HashSet<>();
        Set<Move> moves = new HashSet<>();
        for (Entry e : entries) {
            if (!e.goal.equals(goal)) continue;
            bad.addAll(e.ahead);
            moves.add(e.move);
        }
        if (moves.isEmpty()) return null;
        int cells = 0, same = 0;
        for (Step s : path.steps()) {
            if (bad.contains(s.dest())) cells++;
            if (moves.contains(new Move(s.src(), s.dest()))) same++;
        }
        return cells + same == 0 ? "route avoided " + bad.size() + " cells of " + moves.size() + " bad stretch" + (moves.size() == 1 ? "" : "es")
                : "route still goes over " + cells + " cells of a bad stretch" + (same > 0 ? ", the failed move too" : "") + " (no cheaper way)";
    }

    void blockChanged(int x, int y, int z) {
        if (entries.isEmpty()) return;
        remove(e -> e.near(x, y, z), "a block changed at " + x + " " + y + " " + z, false);
    }

    void tick(long now, long keepTicks) {
        if (!entries.isEmpty()) remove(e -> now - e.made > keepTicks, "its time is up", true);
        if (!fails.isEmpty()) {
            for (Collection<Long> at : fails.values()) at.removeIf(t -> now - t > keepTicks);
            fails.values().removeIf(List::isEmpty);
        }
    }

    /** A new order, another world, or switched off: every stretch and count goes. */
    void clear(String why) {
        remove(e -> true, why, true);
        fails.clear();
        movesOf.clear();
    }

    private void remove(java.util.function.Predicate<Entry> which, String why, boolean time) {
        List<Entry> gone = new ArrayList<>();
        for (Iterator<Entry> it = entries.iterator(); it.hasNext(); ) {
            Entry e = it.next();
            if (!which.test(e)) continue;
            it.remove();
            gone.add(e);
        }
        for (Entry e : gone) {
            if (time) expired++;
            else near++;
            out(e, why);
        }
    }

    private void out(Entry e, String why) {
        say.accept("bad stretch gone: " + e.move + " on the way to " + e.goal + ": " + why);
        changed.accept(e.goal, "gone, " + why);
    }

    /** "bad stretches 2 (made 5, not taken again 1, gone by time 1, by a block near 2; moves that failed for more than one goal 0)". */
    String status() {
        return "bad stretches " + entries.size() + " (made " + made + ", not taken again " + blocked + ", gone by time " + expired + ", by a block near " + near
                + "; moves that failed for more than one goal " + sharedMoves + ")";
    }

    private static String at(BetterBlockPos c) { return c.x + " " + c.y + " " + c.z; }
}
