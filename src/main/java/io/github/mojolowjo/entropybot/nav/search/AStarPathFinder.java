/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>. *
 * Modified for Entropy Bot 2026-11-27: the fork's version (cost query limits, stop reasons, cost advisor per-cell move
 * prices, lava wading, dimension bounds and border from the context) over SearchContext and MoveCatalog; settings from
 * NavConfig; no slowPath, no printing
 */

package io.github.mojolowjo.entropybot.nav.search;

import io.github.mojolowjo.entropybot.nav.config.NavConfig;
import io.github.mojolowjo.entropybot.nav.cost.ActionCosts;
import io.github.mojolowjo.entropybot.nav.cost.MutableMoveResult;
import io.github.mojolowjo.entropybot.nav.moves.MoveCatalog;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalXZ;
import io.github.mojolowjo.entropybot.nav.search.openset.BinaryHeapOpenSet;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import io.github.mojolowjo.entropybot.nav.util.BetterWorldBorder;
import net.minecraft.tags.FluidTags;

import java.util.Optional;

/**
 * The actual A* pathfinding
 *
 * <p>Entropy Bot (nav step 6): the fork's A*. The order of moves, the tie breaks, the favouring, the advisor's
 * per-cell prices and the lava charge are the fork's, so on the same world it finds the same route at the same cost
 * ({@code SearchMatchForkTest}, the milestone). {@link #costQuery} bounds a search by nodes and cost instead of the
 * clock (pricing a route, and repeatable tests). Pure (JUnit: SearchMatchForkTest). Loader notes: FluidTags (common
 * side, Mojang names).
 *
 * @author leijurv
 */
public final class AStarPathFinder extends AbstractNodeCostSearch {

    private final Favoring favoring;
    private final SearchContext calcContext;
    private int maxNodes = Integer.MAX_VALUE;
    private double maxCost = Double.POSITIVE_INFINITY;
    private Stop stop = Stop.CANCELLED;
    private volatile int lastNodes;
    private volatile int lastEmptyChunk;

    public AStarPathFinder(BetterBlockPos realStart, int startX, int startY, int startZ, Goal goal, Favoring favoring, SearchContext context) {
        super(realStart, startX, startY, startZ, goal, context);
        if (context.config.search().costHeuristic() != GoalXZ.COST_HEURISTIC) {
            throw new IllegalArgumentException("costHeuristic " + context.config.search().costHeuristic() + ": the goals use Baritone's "
                    + GoalXZ.COST_HEURISTIC + " (GoalXZ.COST_HEURISTIC); another heuristic is not supported yet");
        }
        this.favoring = favoring;
        this.calcContext = context;
    }

    /** Fork: stop after {@code maxNodes} opened nodes or when the cheapest open node costs more than {@code maxCost}. */
    public AStarPathFinder costQuery(int maxNodes, double maxCost) {
        this.maxNodes = maxNodes;
        this.maxCost = maxCost;
        return this;
    }

    @Override
    public Stop stop() {
        return stop;
    }

    public int nodesOpened() {
        return lastNodes;
    }

    public int emptyChunkHits() {
        return lastEmptyChunk;
    }

    public int nodesKnown() {
        return mapSize();
    }

    public BetterBlockPos bestNode() {
        PathNode n = bestSoFar[0];
        return n == null ? null : new BetterBlockPos(n.x, n.y, n.z);
    }

    @Override
    protected Optional<Path> calculate0(long primaryTimeout, long failureTimeout) {
        int minY = calcContext.dimensionMinY();
        int height = calcContext.dimensionHeight();
        startNode = getNodeAtPosition(startX, startY, startZ, BetterBlockPos.longHash(startX, startY, startZ));
        startNode.cost = 0;
        startNode.combinedCost = startNode.estimatedCostToGoal;
        AirBudget air = calcContext.air;
        if (air != null) {
            startNode = startWithBreath();
            if (goalOutOfBreath()) {
                stop = Stop.EXHAUSTED;
                return Optional.empty();
            }
        }
        openSet = new BinaryHeapOpenSet();
        openSet.insert(startNode);
        bestHeuristicSoFar = new double[COEFFICIENTS.length];// keep track of the best node by the metric of (estimatedCostToGoal + cost / COEFFICIENTS[i])
        for (int i = 0; i < bestHeuristicSoFar.length; i++) {
            bestHeuristicSoFar[i] = startNode.estimatedCostToGoal;
            bestSoFar[i] = startNode;
        }
        MutableMoveResult res = new MutableMoveResult();
        BetterWorldBorder worldBorder = calcContext.searchBorder();
        long startTime = System.currentTimeMillis();
        long primaryTimeoutTime = startTime + primaryTimeout;
        long failureTimeoutTime = startTime + failureTimeout;
        int numNodes = 0;
        int numEmptyChunk = 0;
        boolean isFavoring = !favoring.isEmpty();
        boolean adds = favoring.adds();
        boolean hasAdvisor = calcContext.advisor != null && calcContext.pricesMoves;
        int timeCheckInterval = 1 << 6;
        NavConfig.Search s = calcContext.config.search();
        int pathingMaxChunkBorderFetch = s.pathingMaxChunkBorderFetch(); // grab all settings beforehand so that changing settings during pathing doesn't cause a crash or unpredictable behavior
        minimumImprovement = s.minimumImprovementRepropagation() ? MIN_IMPROVEMENT : 0;
        MoveCatalog[] allMoves = MoveCatalog.values();
        double lavaCost = calcContext.config.moves().lavaCellCost();
        stop = Stop.EXHAUSTED;
        while (!openSet.isEmpty() && numEmptyChunk < pathingMaxChunkBorderFetch && !cancelRequested) {
            if ((numNodes & (timeCheckInterval - 1)) == 0) { // only call this once every 64 nodes (about half a millisecond)
                long now = System.currentTimeMillis(); // since nanoTime is slow on windows (takes many microseconds)
                if (now - failureTimeoutTime >= 0 || (!failing && now - primaryTimeoutTime >= 0)) {
                    stop = Stop.TIME;
                    break;
                }
            }
            if (numNodes >= maxNodes) {
                stop = Stop.NODES;
                break;
            }
            if (openSet.peekLowestCombinedCost() > maxCost) {
                stop = Stop.COST;
                break;
            }
            PathNode currentNode = openSet.removeLowest();
            mostRecentConsidered = currentNode;
            numNodes++;
            if (goal.isInGoal(currentNode.x, currentNode.y, currentNode.z) && (air == null || !currentNode.under || breathesAfter(currentNode))) {
                if (air != null) {
                    rememberCosts(currentNode);
                }
                stop = Stop.GOAL;
                lastNodes = numNodes;
                lastEmptyChunk = numEmptyChunk;
                return Optional.of(Path.fromNodes(realStart, startNode, currentNode, numNodes, goal, calcContext));
            }
            for (MoveCatalog moves : allMoves) {
                int newX = currentNode.x + moves.xOffset;
                int newZ = currentNode.z + moves.zOffset;
                if ((newX >> 4 != currentNode.x >> 4 || newZ >> 4 != currentNode.z >> 4) && !calcContext.isLoaded(newX, newZ)) {
                    // only need to check if the destination is a loaded chunk if it's in a different chunk than the start of the movement
                    if (!moves.dynamicXZ) { // only increment the counter if the movement would have gone out of bounds guaranteed
                        numEmptyChunk++;
                    }
                    continue;
                }
                if (!moves.dynamicXZ && !worldBorder.entirelyContains(newX, newZ)) {
                    continue;
                }
                if (currentNode.y + moves.yOffset > height || currentNode.y + moves.yOffset < minY) {
                    continue;
                }
                res.reset();
                moves.apply(calcContext, currentNode.x, currentNode.y, currentNode.z, res);
                double actionCost = res.cost;
                if (actionCost >= ActionCosts.COST_INF) {
                    continue;
                }
                if (actionCost <= 0 || Double.isNaN(actionCost)) {
                    throw new IllegalStateException(String.format("%s from %s %s %s calculated implausible cost %s",
                            moves, currentNode.x, currentNode.y, currentNode.z, actionCost));
                }
                // check destination after verifying it's not COST_INF -- some movements return a static IMPOSSIBLE object with COST_INF and destination being 0,0,0 to avoid allocating a new result for every failed calculation
                if (moves.dynamicXZ && !worldBorder.entirelyContains(res.x, res.z)) { // see issue #218
                    continue;
                }
                if (!moves.dynamicXZ && (res.x != newX || res.z != newZ)) {
                    throw new IllegalStateException(String.format("%s from %s %s %s ended at x z %s %s instead of %s %s",
                            moves, currentNode.x, currentNode.y, currentNode.z, res.x, res.z, newX, newZ));
                }
                if (!moves.dynamicY && res.y != currentNode.y + moves.yOffset) {
                    throw new IllegalStateException(String.format("%s from %s %s %s ended at y %s instead of %s",
                            moves, currentNode.x, currentNode.y, currentNode.z, res.y, (currentNode.y + moves.yOffset)));
                }
                long hashCode = BetterBlockPos.longHash(res.x, res.y, res.z);
                if (isFavoring) {
                    // see issue #18
                    actionCost *= favoring.calculate(hashCode);
                }
                if (hasAdvisor) { // fork: the mod's per-cell move price
                    actionCost = MoveCost.applyMove(actionCost, calcContext.moveMultiplier(res.x, res.y, res.z));
                    actionCost = MoveCost.addMove(actionCost, calcContext.moveExtra(res.x, res.y, res.z));
                    if (actionCost >= ActionCosts.COST_INF) {
                        continue;
                    }
                }
                if (adds) { // todo 7b: a stretch where a walk to this goal failed
                    double extra = favoring.extra(BetterBlockPos.longHash(currentNode.x, currentNode.y, currentNode.z), hashCode);
                    if (extra == Double.POSITIVE_INFINITY) {
                        continue;
                    }
                    actionCost += extra;
                }
                if (lavaCost > 0) { // fork (LavaWade): each lava cell the body ends in costs lavaCellCost
                    actionCost = MoveCost.lavaCharge(actionCost, lavaCost,
                            calcContext.get(res.x, res.y, res.z).getFluidState().is(FluidTags.LAVA),
                            calcContext.get(res.x, res.y + 1, res.z).getFluidState().is(FluidTags.LAVA));
                }
                PathNode neighbor = getNodeAtPosition(res.x, res.y, res.z, hashCode);
                double tentativeCost = currentNode.cost + actionCost;
                if (air == null) {
                    reach(neighbor, currentNode, tentativeCost);
                } else {
                    reachWithBreath(neighbor, currentNode, actionCost);
                }
            }
        }
        lastNodes = numNodes;
        lastEmptyChunk = numEmptyChunk;
        if (cancelRequested) {
            stop = Stop.CANCELLED;
            return Optional.empty();
        }
        if (numEmptyChunk > 0) {
            stop = Stop.CHUNKS;
        }
        return bestSoFar(numNodes);
    }

    private BinaryHeapOpenSet openSet;
    private double[] bestHeuristicSoFar;
    private boolean failing = true;
    private double minimumImprovement;

    /** A cheaper way to this node, if it is one: Baritone's relaxation. */
    private void reach(PathNode neighbor, PathNode from, double tentativeCost) {
        if (neighbor.cost - tentativeCost > minimumImprovement) {
            neighbor.previous = from;
            neighbor.cost = tentativeCost;
            neighbor.combinedCost = tentativeCost + neighbor.estimatedCostToGoal;
            if (neighbor.isOpen()) {
                openSet.update(neighbor);
            } else {
                openSet.insert(neighbor);//dont double count, dont insert into open set if it's already there
            }
            for (int i = 0; i < COEFFICIENTS.length; i++) {
                double heuristic = neighbor.estimatedCostToGoal + neighbor.cost / COEFFICIENTS[i];
                if (bestHeuristicSoFar[i] - heuristic > minimumImprovement) {
                    bestHeuristicSoFar[i] = heuristic;
                    bestSoFar[i] = neighbor;
                    if (failing && getDistFromStartSq(neighbor) > MIN_DIST_PATH * MIN_DIST_PATH) {
                        failing = false;
                    }
                }
            }
        }
    }

    // ---- off-baritone step 3: the search counts air (only with SearchContext.air; rules in Breath and AirBudget) ----

    /** Under water a cell has one node per level of breath left ({@code nav.airBuckets}); with air over the head it is one node. */
    private PathNode startWithBreath() {
        PathNode start = getNodeAtPosition(startX, startY, startZ, BetterBlockPos.longHash(startX, startY, startZ));
        look(start);
        start.breath = Breath.atStart(calcContext, startX, startY, startZ);
        start.noAirYet = start.under;
        if (start.under) {
            start.byBreath = new PathNode[calcContext.airLevels];
            start.byBreath[level(start.breath)] = start;
        }
        return start;
    }

    private void look(PathNode n) {
        if (!n.looked) {
            n.looked = true;
            n.under = Breath.under(calcContext.bsi, n.x, n.y, n.z);
        }
    }

    private int level(double breath) {
        double full = calcContext.air.full();
        return full <= 0 ? 0 : Math.min(calcContext.airLevels - 1, (int) (breath / full * calcContext.airLevels));
    }

    /** The move to {@code cell}, as it comes and, before a dive, after filling up first (the wait is part of the price). */
    private void reachWithBreath(PathNode cell, PathNode from, double ticks) {
        AirBudget air = calcContext.air;
        look(cell);
        if (!cell.under && !from.under) {
            if (cell.cost - (from.cost + ticks) > minimumImprovement) {
                cell.breath = Math.min(air.full(), from.breath + air.gained(ticks));
            }
            reach(cell, from, from.cost + ticks);
            return;
        }
        dive(cell, from, ticks, from.breath, 0);
        if (!from.under && from.breath < air.full()) {
            dive(cell, from, ticks, air.full(), air.fillTicks(air.full() - from.breath));
        }
    }

    private void dive(PathNode cell, PathNode from, double ticks, double breath, double wait) {
        double swim = Breath.ticks(calcContext, ticks), left = breath - swim, cost = from.cost + wait + ticks, dive = (from.under ? from.dive : 0) + swim;
        if (left < 0) {
            if (dive > longestDive) {
                longestDive = dive;
                longestBreath = breath + (from.under ? from.dive : 0);
            }
            return;
        }
        PathNode n = cell.under ? atBreath(cell, left, cost) : cell;
        if (n == null) {
            return;
        }
        if (n.cost - cost > minimumImprovement) {
            n.breath = left;
            n.dive = cell.under ? dive : 0;
            n.noAirYet = cell.under && from.noAirYet;
        }
        reach(n, from, cost);
    }

    /** The cell's node for this much breath; null when it was reached before no dearer and with more breath. */
    private PathNode atBreath(PathNode cell, double left, double cost) {
        if (cell.byBreath == null) {
            cell.byBreath = new PathNode[calcContext.airLevels];
        }
        int l = level(left);
        for (int i = l + 1; i < cell.byBreath.length; i++) {
            if (cell.byBreath[i] != null && cell.byBreath[i].cost <= cost) {
                return null;
            }
        }
        PathNode n = cell.byBreath[l];
        // cells were already reached from this node with the breath it had: a cheaper way with less keeps out of their history
        if (n == null || !n.isOpen() && left < n.breath && n.cost - cost > minimumImprovement) {
            n = new PathNode(cell.x, cell.y, cell.z, goal);
            n.looked = true;
            n.under = true;
            cell.byBreath[l] = n;
        }
        return n;
    }

    private double longestDive, longestBreath;
    private String goalRefused;
    private final java.util.Map<BetterBlockPos, Double> waysOut = new java.util.HashMap<>();
    /** Goals under water whose nearest air is looked for in one search; past this only the way back they came by counts. */
    private static final int GOALS_FLOODED = 64;                               // structural: a goal is a cell and its neighbours; a whole level under the sea stops here

    /** A goal under water is one only when the breath left covers the work there and the way to air after it. */
    private boolean breathesAfter(PathNode n) {
        double back = n.noAirYet ? Double.POSITIVE_INFINITY : n.dive, work = calcContext.airWork;
        if (work + back <= n.breath) {
            return true;
        }
        BetterBlockPos at = new BetterBlockPos(n.x, n.y, n.z);
        if (waysOut.size() < GOALS_FLOODED || waysOut.containsKey(at)) {
            back = Math.min(back, waysOut.computeIfAbsent(at, k -> Breath.toAir(calcContext, k.x, k.y, k.z, calcContext.air.full())));
        }
        if (work + back <= n.breath) {
            return true;
        }
        goalRefused = "at " + at + " the work and the way back to air need " + (Double.isInfinite(back) ? "more than a full breath" : AirBudget.s(work + back)) + ", "
                + AirBudget.s(n.breath) + " is left on arrival";
        return false;
    }

    /** Every cell of a one-block goal is open water too deep for one breath there and back: no search can find a route. */
    private boolean goalOutOfBreath() {
        if (!(goal instanceof io.github.mojolowjo.entropybot.nav.search.goals.HasGoalPos h)) {
            return false;
        }
        int x = h.getGoalPos().getX(), y = h.getGoalPos().getY(), z = h.getGoalPos().getZ();
        double full = calcContext.air.full(), least = Double.POSITIVE_INFINITY;
        boolean any = false;
        for (int dx = -2; dx <= 2; dx++) {                                     // structural: a cell, its neighbours and a ring that must not be goal
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    if (!goal.isInGoal(x + dx, y + dy, z + dz)) {
                        continue;
                    }
                    int cx = x + dx, cy = y + dy, cz = z + dz;
                    if (Math.abs(dx) == 2 || Math.abs(dy) == 3 || Math.abs(dz) == 2 || !calcContext.isLoaded(cx, cz)
                            || !calcContext.rules.canWalkThrough(calcContext.bsi, cx, cy, cz) || !Breath.under(calcContext.bsi, cx, cy, cz)) {
                        return false;                                          // another way in may be dry or dug: the search says
                    }
                    any = true;
                    least = Math.min(least, Breath.toAir(calcContext, cx, cy, cz, full));
                }
            }
        }
        if (!any || 2 * least + calcContext.airWork <= full) {                 // structural: down and up again
            return false;
        }
        goalRefused = Double.isInfinite(least) ? "the goal is more than a full breath from air"
                : "the goal needs " + AirBudget.s(2 * least + calcContext.airWork) + " of air (" + AirBudget.s(least) + " down, " + AirBudget.s(calcContext.airWork) + " there, the same up)";
        return true;
    }

    /** The start of {@link #airWhy}: the planner's reason too. */
    public static final String NO_AIR = "no route within the air budget";

    /** Why there is no route when air is what stopped a search that saw every way; else null. */
    public String airWhy() {
        if (calcContext.air == null || stop != Stop.EXHAUSTED || goalRefused == null && longestDive == 0) {
            return null;
        }
        return NO_AIR + ": " + (goalRefused != null ? goalRefused + ", budget " + AirBudget.s(calcContext.air.full())
                : "over " + AirBudget.s(longestDive) + " under water without air, budget " + AirBudget.s(longestBreath));
    }
}
