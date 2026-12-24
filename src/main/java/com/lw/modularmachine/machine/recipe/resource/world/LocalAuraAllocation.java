package com.lw.modularmachine.machine.recipe.resource.world;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.NavigableSet;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Exact allocation across output anchors coupled by current or earlier limits.
 */
final class LocalAuraAllocation {

    record Node(BlockPos position, long capacity, long claimSpace, long reservedSpace) {}

    record Reservation(long increase, long headroom) {}

    private LocalAuraAllocation() {}

    static long[] allocateReserved(List<Node> nodes, Function<BlockPos, Reservation> reservations, long requested) {
        var plan = new Planning(nodes, reservations, requested);
        while (!plan.step()) {}
        return plan.result();
    }

    static long[] allocate(List<Node> nodes, long requested) {
        return allocateReserved(nodes, ignored -> null, requested);
    }

    static List<BlockPos> takeComponent(NavigableSet<BlockPos> remaining, Predicate<BlockPos> reserved) {
        var component = new ArrayList<BlockPos>(4);
        component.add(remaining.pollFirst());
        for (int index = 0; index < component.size(); index++) {
            var position = component.get(index);
            for (var direction : Direction.values()) {
                var neighbor = position.relative(direction);
                if (remaining.remove(neighbor)) {
                    component.add(neighbor);
                }
                if (reserved.test(neighbor)) {
                    // Previous selectors couple candidates two blocks apart even when
                    // the candidates do not affect each other's radius-one readings.
                    for (var other : Direction.values()) {
                        var coupled = neighbor.relative(other);
                        if (remaining.remove(coupled)) {
                            component.add(coupled);
                        }
                    }
                }
            }
        }
        return component;
    }

    /**
     * One step evaluates one active subset or one binary-search bound. A component
     * contains one candidate per chunk, connected at distance at most two through a
     * shared radius-one limit, so it still spans at most four chunks. Earlier
     * anchors may be arbitrarily numerous but contribute only subset upper bounds.
     */
    static final class Planning {

        private final int size;
        private final long requested;
        private final long[] capacities = new long[4];
        private final long[] mandatory = new long[16];
        private final long[] claimLimits;
        private final int[] neighborhoods;
        private final long[] best;
        private long[] limits;
        private long[] candidate;
        private int active = 1;
        private long bestTotal;
        private long low;
        private long high;
        private boolean searching;
        private boolean complete;

        Planning(List<Node> nodes, Function<BlockPos, Reservation> reservations, long requested) {
            size = nodes.size();
            if (size > 4) {
                throw new IllegalStateException("A coupled radius-one aura component cannot span more than four chunks");
            }
            best = new long[size];
            claimLimits = new long[size];
            neighborhoods = new int[size];
            // Native aura amounts and drain spots are ints. Bounding each candidate
            // also keeps exact subset elimination well inside the long range.
            long maximum = 0;
            for (int index = 0; index < size; index++) {
                capacities[index] = Math.max(0, Math.min(Integer.MAX_VALUE, nodes.get(index).capacity()));
                maximum += capacities[index];
            }
            this.requested = Math.max(0, Math.min(requested, maximum));
            Arrays.fill(mandatory, maximum);
            mandatory[0] = 0;
            for (int index = 0; index < 4; index++) {
                mandatory[1 << index] = capacities[index];
            }
            var indices = new HashMap<BlockPos, Integer>();
            for (int index = 0; index < size; index++) {
                indices.put(nodes.get(index).position(), index);
            }
            var prior = new HashSet<BlockPos>();
            for (int index = 0; index < size; index++) {
                var node = nodes.get(index);
                long nearby = nearbyIncrease(node.position(), reservations);
                int mask = neighborhood(node.position(), indices);
                neighborhoods[index] = mask;
                claimLimits[index] = Math.min(maximum, node.claimSpace() - nearby);
                constrain(mandatory, mask, node.reservedSpace() - nearby);
                prior.add(node.position());
                for (var direction : Direction.values()) {
                    prior.add(node.position().relative(direction));
                }
            }
            for (var position : prior) {
                var reservation = reservations.apply(position);
                if (reservation != null) {
                    constrain(
                            mandatory,
                            neighborhood(position, indices),
                            reservation.headroom() - nearbyIncrease(position, reservations));
                }
            }
            complete = this.requested == 0;
        }

        boolean step() {
            if (complete) {
                return true;
            }
            if (!searching) {
                if (active == 1 << size) {
                    complete = true;
                    return true;
                }
                limits = mandatory.clone();
                long maximum = 0;
                for (int index = 0; index < size; index++) {
                    if ((active & 1 << index) != 0) {
                        maximum += capacities[index];
                        constrain(limits, neighborhoods[index], claimLimits[index]);
                    } else {
                        limits[1 << index] = 0;
                    }
                }
                low = Math.max(bestTotal + 1, Integer.bitCount(active));
                high = Math.min(requested, maximum);
                candidate = low <= high ? feasible(limits, active, low) : null;
                if (candidate == null) {
                    active++;
                    return false;
                }
                searching = true;
            } else if (low < high) {
                long middle = low + (high - low + 1) / 2;
                var allocation = feasible(limits, active, middle);
                if (allocation == null) {
                    high = middle - 1;
                } else {
                    low = middle;
                    candidate = allocation;
                }
            }
            if (low == high) {
                System.arraycopy(candidate, 0, best, 0, size);
                bestTotal = low;
                active++;
                searching = false;
                complete = bestTotal == requested;
            }
            return complete;
        }

        long[] result() {
            if (!complete) {
                throw new IllegalStateException("Aura allocation is incomplete");
            }
            return best.clone();
        }
    }

    private static int neighborhood(BlockPos position, HashMap<BlockPos, Integer> indices) {
        int mask = 0;
        var center = indices.get(position);
        if (center != null) {
            mask |= 1 << center;
        }
        for (var direction : Direction.values()) {
            var index = indices.get(position.relative(direction));
            if (index != null) {
                mask |= 1 << index;
            }
        }
        return mask;
    }

    private static void constrain(long[] limits, int mask, long limit) {
        limits[mask] = Math.min(limits[mask], limit);
    }

    private static long nearbyIncrease(BlockPos position, Function<BlockPos, Reservation> reservations) {
        long increase = 0;
        for (var direction : Direction.values()) {
            var reservation = reservations.apply(position.relative(direction));
            if (reservation != null) {
                increase += reservation.increase();
            }
        }
        return increase;
    }

    /**
     * Fix the total and eliminate the fourth variable into three-variable subset
     * intervals. Eliminating the third leaves only x, y, x+y and x-y bounds;
     * eliminating y then gives an exact integer interval for x, including parity.
     */
    private static long[] feasible(long[] constraints, int active, long total) {
        var limits = constraints.clone();
        for (int index = 0; index < 4; index++) {
            if ((active & 1 << index) != 0) {
                constrain(limits, 15 ^ 1 << index, total - 1);
            }
        }
        var lower = new long[8];
        var upper = new long[8];
        for (int mask = 0; mask < 8; mask++) {
            lower[mask] = Math.max(0, total - limits[15 ^ mask]);
            upper[mask] = Math.min(total, limits[mask]);
            if (lower[mask] > upper[mask]) {
                return null;
            }
        }
        var boundsLow = new long[] { lower[1], lower[2], lower[3], -total };
        var boundsHigh = new long[] { upper[1], upper[2], upper[3], total };
        for (int left = 0; left < 4; left++) {
            for (int right = 0; right < 4; right++) {
                int x = (right & 1) - (left & 1);
                int y = (right >> 1) - (left >> 1);
                long bound = upper[4 | right] - lower[4 | left];
                if (!restrictPair(boundsLow, boundsHigh, x, y, bound)) {
                    return null;
                }
            }
        }
        long[] lowerY = { boundsLow[1], boundsLow[2], -boundsHigh[3] };
        long[] upperY = { boundsHigh[1], boundsHigh[2], -boundsLow[3] };
        int[] slopes = { 0, -1, 1 };
        long minimumX = boundsLow[0];
        long maximumX = boundsHigh[0];
        for (int left = 0; left < 3; left++) {
            for (int right = 0; right < 3; right++) {
                int coefficient = slopes[left] - slopes[right];
                long bound = upperY[right] - lowerY[left];
                if (coefficient > 0) {
                    maximumX = Math.min(maximumX, Math.floorDiv(bound, coefficient));
                } else if (coefficient < 0) {
                    minimumX = Math.max(minimumX, -Math.floorDiv(-bound, coefficient));
                } else if (bound < 0) {
                    return null;
                }
            }
        }
        if (minimumX > maximumX) {
            return null;
        }
        long x = minimumX;
        long y = Math.max(lowerY[0], Math.max(lowerY[1] - x, lowerY[2] + x));
        long z = Math.max(lower[4], Math.max(lower[5] - x, Math.max(lower[6] - y, lower[7] - x - y)));
        return new long[] { x, y, z, total - x - y - z };
    }

    private static boolean restrictPair(long[] lower, long[] upper, int x, int y, long bound) {
        if (x == 0 && y == 0) {
            return bound >= 0;
        }
        int index = x == 0 ? 1 : y == 0 ? 0 : x == y ? 2 : 3;
        boolean positive = x == 0 ? y > 0 : x > 0;
        if (positive) {
            upper[index] = Math.min(upper[index], bound);
        } else {
            lower[index] = Math.max(lower[index], -bound);
        }
        return lower[index] <= upper[index];
    }
}
