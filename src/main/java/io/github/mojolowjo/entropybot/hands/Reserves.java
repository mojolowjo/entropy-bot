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
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Entropy Bot 2026-12-22 (off-baritone step 5): the fork's Reserves (fork-only class, written from the 1.11.3-entropy jar)
 */

package io.github.mojolowjo.entropybot.hands;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Blocks and items that are spoken for. The eight rules:
 * <ol>
 * <li>A reservation is a set of items, an amount, and who holds it. It can also be "all of it".</li>
 * <li>Three kinds: will be used up, only has to be there, and part of the order.</li>
 * <li>An item nobody reserved is free to use.</li>
 * <li>An item reserved as "all of it" is never free.</li>
 * <li>How many are free is how many can go without any reservation coming up short, when several share the same
 * items.</li>
 * <li>Reservations that count by worth, such as fuel, take the best items first and leave building blocks for
 * last.</li>
 * <li>A plan is possible only when every reservation can be met at once.</li>
 * <li>Free building blocks are added up over all kinds, to answer "can I climb 20 blocks".</li>
 * </ol>
 *
 * <p>Pure (JUnit: ReservesTest). Loader notes: none, plain Java.
 */
public final class Reserves {
    /** The amount of a reservation that holds all of its items. */
    public static final int WHOLE = -1;                                             // structural: a marker, not a count

    private Reserves() {
    }

    /** Whether any reservation names the item. */
    public static <I> boolean reserved(List<Reserve<I>> reserves, I item) {
        for (Reserve<I> reserve : reserves) {
            if (reserve.members.contains(item)) {
                return true;
            }
        }
        return false;
    }

    /** Whether the bag meets every reservation at once. */
    public static <I> boolean feasible(List<Reserve<I>> reserves, Map<I, Integer> bag) {
        Met<I> met = met(reserves, bag, null);
        if (met.plain != met.plainNeed) {
            return false;
        }
        for (int i = 0; i < met.weighted.length; i++) {
            if (met.weighted[i] < met.weightedNeed[i]) {
                return false;
            }
        }
        return true;
    }

    /** How many of the item can go without any reservation being met less well than now. */
    public static <I> int spare(List<Reserve<I>> reserves, Map<I, Integer> bag, I item) {
        int have = count(bag, item);
        if (have <= 0 || heldWhole(reserves).contains(item)) {
            return 0;
        }
        if (!reserved(reserves, item)) {
            return have;
        }
        boolean anyWeighted = false;
        for (Reserve<I> reserve : reserves) {
            anyWeighted |= !reserve.whole() && reserve.units > 0 && reserve.weighted();
        }
        if (!anyWeighted) {
            Map<I, Integer> open = new HashMap<>(bag);
            for (I held : heldWhole(reserves)) {
                open.remove(held);
            }
            List<Reserve<I>> plain = plainOf(reserves);
            return plainSpare(plain, open, item, plainFlow(plain, open));
        }
        // By worth: search for the most that can be taken out while everything stays as well met as before.
        Met<I> before = met(reserves, bag, null);
        Map<I, Integer> trial = new HashMap<>(bag);
        int low = 0;
        int high = have;
        while (low < high) {
            int middle = low + high + 1 >>> 1;
            trial.put(item, have - middle);
            if (met(reserves, trial, null).atLeast(before)) {
                low = middle;
            } else {
                high = middle - 1;
            }
        }
        return low;
    }

    /** How many throwaway blocks are free, added up over all the kinds; reservations use other items first. */
    public static <I> int spareThrowaway(List<Reserve<I>> reserves, Map<I, Integer> bag, Collection<I> throwaway) {
        Set<I> held = heldWhole(reserves);
        Set<I> blocks = new LinkedHashSet<>(throwaway);
        long total = 0L;
        for (I block : blocks) {
            if (!held.contains(block)) {
                total += Math.max(0, count(bag, block));
            }
        }
        Met<I> met = met(reserves, bag, blocks::contains);
        Map<I, Integer> rest = new HashMap<>(met.left);
        long plainAll = plainFlow(plainOf(reserves), rest);
        for (I block : blocks) {
            rest.put(block, 0);
        }
        long plainOthers = plainFlow(plainOf(reserves), rest);
        // What the plain reservations cannot get from other items, plus what the weighted ones had to take.
        long used = plainAll - plainOthers + met.weightedTookAvoided;
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, total - used));
    }

    /** The candidates of which at least one is free, in the order given. */
    public static <I> Set<I> withSpare(List<Reserve<I>> reserves, Map<I, Integer> bag, Collection<I> candidates) {
        Set<I> out = new LinkedHashSet<>();
        for (I candidate : candidates) {
            if (spare(reserves, bag, candidate) >= 1) {
                out.add(candidate);
            }
        }
        return out;
    }

    private static <I> int count(Map<I, Integer> bag, I item) {
        Integer n = bag.get(item);
        return n == null ? 0 : n;
    }

    private static <I> Set<I> heldWhole(List<Reserve<I>> reserves) {
        Set<I> held = new LinkedHashSet<>();
        for (Reserve<I> reserve : reserves) {
            if (reserve.whole()) {
                held.addAll(reserve.members);
            }
        }
        return held;
    }

    /** The counted reservations where every item is worth 1. */
    private static <I> List<Reserve<I>> plainOf(List<Reserve<I>> reserves) {
        List<Reserve<I>> out = new ArrayList<>();
        for (Reserve<I> reserve : reserves) {
            if (!reserve.whole() && !reserve.weighted() && reserve.units > 0) {
                out.add(reserve);
            }
        }
        return out;
    }

    /**
     * Meets the reservations from the bag: each weighted one in turn takes what the plain ones can do without, items
     * not to be avoided first and then the heaviest; the plain ones share what is left.
     */
    private static <I> Met<I> met(List<Reserve<I>> reserves, Map<I, Integer> bag, Predicate<I> avoid) {
        Map<I, Integer> left = new HashMap<>();
        for (Map.Entry<I, Integer> entry : bag.entrySet()) {
            if (entry.getValue() != null && entry.getValue() > 0) {
                left.put(entry.getKey(), entry.getValue());
            }
        }
        for (I held : heldWhole(reserves)) {
            left.remove(held);
        }
        List<Reserve<I>> plain = plainOf(reserves);
        List<Reserve<I>> weighted = new ArrayList<>();
        for (Reserve<I> reserve : reserves) {
            if (!reserve.whole() && reserve.weighted() && reserve.units > 0) {
                weighted.add(reserve);
            }
        }
        Met<I> met = new Met<>();
        met.weighted = new long[weighted.size()];
        met.weightedNeed = new long[weighted.size()];
        for (int index = 0; index < weighted.size(); index++) {
            Reserve<I> reserve = weighted.get(index);
            long unmet = reserve.units;
            met.weightedNeed[index] = reserve.units;
            while (unmet > 0L) {
                long flow = plainFlow(plain, left);
                I pick = null;
                boolean pickAvoided = true;
                int pickWeight = 0;
                int pickFree = 0;
                for (I member : reserve.members) {
                    int free = plainSpare(plain, left, member, flow);
                    if (free > 0) {
                        boolean avoided = avoid != null && avoid.test(member);
                        int weight = reserve.weightOf(member);
                        if (pick == null || (avoided != pickAvoided ? !avoided : weight > pickWeight)) {
                            pick = member;
                            pickAvoided = avoided;
                            pickWeight = weight;
                            pickFree = free;
                        }
                    }
                }
                if (pick == null) {
                    break;
                }
                int take = (int) Math.min(pickFree, (unmet + pickWeight - 1L) / pickWeight);
                left.put(pick, count(left, pick) - take);
                unmet -= (long) take * pickWeight;
                if (pickAvoided && avoid != null) {
                    met.weightedTookAvoided += take;
                }
            }
            met.weighted[index] = reserve.units - Math.max(0L, unmet);
        }
        met.plain = plainFlow(plain, left);
        for (Reserve<I> reserve : plain) {
            met.plainNeed += reserve.units;
        }
        met.left = left;
        return met;
    }

    /** How many of the item can go without the plain reservations getting less than {@code flow}. */
    private static <I> int plainSpare(List<Reserve<I>> plain, Map<I, Integer> bag, I item, long flow) {
        int have = count(bag, item);
        if (have <= 0) {
            return 0;
        }
        if (!reserved(plain, item)) {
            return have;
        }
        bag.put(item, 0);
        long without = plainFlow(plain, bag);
        bag.put(item, have);
        return (int) Math.max(0L, have - (flow - without));
    }

    /**
     * The most units the plain reservations can get from the bag at once: a maximum flow from the source through
     * the reservations and their items to the sink (shortest augmenting paths).
     */
    private static <I> long plainFlow(List<Reserve<I>> plain, Map<I, Integer> bag) {
        if (plain.isEmpty()) {
            return 0L;
        }
        List<I> items = new ArrayList<>();
        Map<I, Integer> itemIndex = new HashMap<>();
        for (Reserve<I> reserve : plain) {
            for (I member : reserve.members) {
                if (count(bag, member) > 0 && !itemIndex.containsKey(member)) {
                    itemIndex.put(member, items.size());
                    items.add(member);
                }
            }
        }
        if (items.isEmpty()) {
            return 0L;
        }
        // Nodes: the reservations, then the items, then source and sink.
        int reserveCount = plain.size();
        int nodes = reserveCount + items.size() + 2;
        int source = nodes - 2;
        int sink = nodes - 1;
        long[][] capacity = new long[nodes][nodes];
        long unlimited = 0L;
        for (int r = 0; r < reserveCount; r++) {
            capacity[source][r] = plain.get(r).units;
            unlimited += plain.get(r).units;
        }
        for (int r = 0; r < reserveCount; r++) {
            for (I member : plain.get(r).members) {
                Integer k = itemIndex.get(member);
                if (k != null) {
                    capacity[r][reserveCount + k] = unlimited;
                }
            }
        }
        for (int k = 0; k < items.size(); k++) {
            capacity[reserveCount + k][sink] = count(bag, items.get(k));
        }
        long flow = 0L;
        int[] previous = new int[nodes];
        int[] queue = new int[nodes];
        while (true) {
            Arrays.fill(previous, -1);
            previous[source] = source;
            int head = 0;
            int tail = 0;
            queue[tail++] = source;
            while (head < tail && previous[sink] == -1) {
                int from = queue[head++];
                for (int to = 0; to < nodes; to++) {
                    if (previous[to] == -1 && capacity[from][to] > 0L) {
                        previous[to] = from;
                        queue[tail++] = to;
                    }
                }
            }
            if (previous[sink] == -1) {
                return flow;
            }
            long push = Long.MAX_VALUE;
            for (int node = sink; node != source; node = previous[node]) {
                push = Math.min(push, capacity[previous[node]][node]);
            }
            for (int node = sink; node != source; node = previous[node]) {
                capacity[previous[node]][node] -= push;
                capacity[node][previous[node]] += push;
            }
            flow += push;
        }
    }

    /** Will be used up, only has to be there, or part of the order. */
    public enum Kind {
        CONSUME,
        REQUIRE,
        ORDER
    }

    /** How well a bag meets the reservations. */
    private static final class Met<I> {
        long plain;
        long plainNeed;
        long[] weighted;
        long[] weightedNeed;
        long weightedTookAvoided;
        Map<I, Integer> left;

        boolean atLeast(Met<I> other) {
            if (plain < other.plain) {
                return false;
            }
            for (int i = 0; i < weighted.length; i++) {
                if (weighted[i] < other.weighted[i]) {
                    return false;
                }
            }
            return true;
        }
    }

    /** One reservation: a word for it, the items that count, their worth, the amount, kind, step and owner. */
    public static final class Reserve<I> {
        public final String word;
        public final List<I> members;
        public final Map<I, Integer> weight;
        public final int units;
        public final Kind kind;
        public final int step;
        public final String owner;

        /**
         * Repeated members are kept once; a null weight map means every item is worth 1, a null kind CONSUME and a
         * null owner "". Throws on an amount below 0 other than {@link Reserves#WHOLE} or a weight below 1.
         */
        public Reserve(String word, List<I> members, Map<I, Integer> weight, int units, Kind kind, int step, String owner) {
            if (units < 0 && units != WHOLE) {
                throw new IllegalArgumentException("reserve " + word + ": units " + units + " (0 or more, or WHOLE)");
            }
            this.word = Objects.requireNonNull(word, "word");
            this.members = List.copyOf(new LinkedHashSet<>(Objects.requireNonNull(members, "members")));
            Map<I, Integer> copy = new LinkedHashMap<>();
            if (weight != null) {
                for (Map.Entry<I, Integer> entry : weight.entrySet()) {
                    if (entry.getValue() == null || entry.getValue() < 1) {
                        throw new IllegalArgumentException("reserve " + word + ": weight of " + entry.getKey() + " is "
                                + entry.getValue() + " (1 or more)");
                    }
                    copy.put(entry.getKey(), entry.getValue());
                }
            }
            this.weight = Collections.unmodifiableMap(copy);
            this.units = units;
            this.kind = kind == null ? Kind.CONSUME : kind;
            this.step = step;
            this.owner = owner == null ? "" : owner;
        }

        /** A reservation where every item is worth 1. */
        public static <I> Reserve<I> of(String word, List<I> members, int units, Kind kind, int step, String owner) {
            return new Reserve<>(word, members, null, units, kind, step, owner);
        }

        /** All of one item (CONSUME, no step). */
        public static <I> Reserve<I> whole(String word, I item, String owner) {
            return new Reserve<>(word, List.of(item), null, WHOLE, Kind.CONSUME, -1, owner);
        }

        /** What one of the item is worth towards the amount; 1 unless set. */
        public int weightOf(I item) {
            Integer w = weight.get(item);
            return w == null ? 1 : w;
        }

        /** Whether this holds all of its items. */
        public boolean whole() {
            return units == WHOLE;
        }

        /** Whether any member is worth other than 1. */
        public boolean weighted() {
            for (I member : members) {
                if (weightOf(member) != 1) {
                    return true;
                }
            }
            return false;
        }

        /** Equal when every field is equal. */
        @Override
        public boolean equals(Object o) {
            return o instanceof Reserve<?> other
                    && units == other.units
                    && step == other.step
                    && word.equals(other.word)
                    && members.equals(other.members)
                    && weight.equals(other.weight)
                    && kind == other.kind
                    && owner.equals(other.owner);
        }

        /** Over the same fields as {@link #equals}. */
        @Override
        public int hashCode() {
            return Objects.hash(word, members, weight, units, kind, step, owner);
        }

        /** The word, the amount or "all", and the owner in brackets when there is one. */
        @Override
        public String toString() {
            return word + " " + (whole() ? "all" : String.valueOf(units)) + (owner.isEmpty() ? "" : " (" + owner + ")");
        }
    }
}
