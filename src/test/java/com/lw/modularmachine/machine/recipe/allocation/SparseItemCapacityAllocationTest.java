package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SparseItemCapacityAllocationTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @FunctionalInterface
    private interface Flow {

        long allocated(int row, int supply);
    }

    @Test
    void anAugmentingPathCycleIsCancelledWithoutChangingItsPayment() {
        long[] supply = { 4, 7, 4 };
        long[] demand = { 6, 6 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var allocation = solve(supply, demand, matches, 1);
        assertTrue(allocation.cycleCancellationCount() > 0);
        assertForestWitness(allocation, supply, demand, matches);
    }

    @Test
    void zeroBudgetDoesNotInspectMatchesOrAdvanceACancellation() {
        int[] comparisons = { 0 };
        var allocation = new SparseItemCapacityAllocation(new long[] { 4, 7, 4 }, new long[] { 6, 6 }, (row, slot) -> {
            comparisons[0]++;
            return row == 0 || slot < 2;
        });
        assertFalse(allocation.complete());
        assertEquals(0, allocation.advance(0));
        assertEquals(0, comparisons[0]);
        assertThrows(IllegalArgumentException.class, () -> allocation.advance(-1));
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
        for (int work = 0; work < 100_000 && !allocation.complete(); work++) {
            assertEquals(1, allocation.advance(1));
            int previousComparisons = comparisons[0];
            int previousEdges = allocation.positiveEdgeCount();
            int previousCancellations = allocation.cycleCancellationCount();
            assertEquals(0, allocation.advance(0));
            assertEquals(previousComparisons, comparisons[0]);
            assertEquals(previousEdges, allocation.positiveEdgeCount());
            assertEquals(previousCancellations, allocation.cycleCancellationCount());
            assertTrue(allocation.maximumPositiveEdgeCount() <= 8);
        }
        assertTrue(allocation.complete());
        assertTrue(allocation.feasible());
        assertTrue(allocation.cycleCancellationCount() > 0);
        assertEquals(0, allocation.advance(1));
        assertForestWitness(allocation, new long[] { 4, 7, 4 }, new long[] { 6, 6 }, (row, slot) -> row == 0 || slot < 2);
    }

    @Test
    void seededCapacityGraphsAgreeWithIndependentReferenceFlow() {
        var random = new Random(0x5f0ae57L);
        for (int sample = 0; sample < 600; sample++) {
            int rowCount = 1 + random.nextInt(5);
            int slotCount = 1 + random.nextInt(5);
            var supply = new long[slotCount];
            var demand = new long[rowCount];
            var edges = new boolean[rowCount][slotCount];
            for (int slot = 0; slot < slotCount; slot++) {
                supply[slot] = random.nextInt(6);
            }
            for (int row = 0; row < rowCount; row++) {
                demand[row] = random.nextInt(8);
                for (int slot = 0; slot < slotCount; slot++) {
                    edges[row][slot] = random.nextBoolean();
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            var allocation = solve(supply, demand, matches, 1 + sample % 9);
            assertEquals(referenceFlow(supply, demand, edges), allocation.feasible(), "sample=" + sample);
            if (allocation.feasible()) {
                assertForestWitness(allocation, supply, demand, matches);
            }
        }
    }

    @Test
    void aCycleWithLongTotalDemandIsCancelledWithoutOverflow() {
        long scale = Long.MAX_VALUE / 7;
        long[] supply = { 4 * scale, 7 * scale, 4 * scale };
        long[] demand = { 6 * scale, 6 * scale };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var allocation = solve(supply, demand, matches, 1);
        assertTrue(allocation.cycleCancellationCount() > 0);
        assertForestWitness(allocation, supply, demand, matches);
    }

    @Test
    void independentLongMaximumRowsDoNotRequireATotalLongCounter() {
        long[] supply = { Long.MAX_VALUE, Long.MAX_VALUE };
        long[] demand = { Long.MAX_VALUE, Long.MAX_VALUE };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == slot;
        var allocation = solve(supply, demand, matches, 1);
        assertForestWitness(allocation, supply, demand, matches);
        assertEquals(Long.MAX_VALUE, allocation.allocated(0, 0));
        assertEquals(Long.MAX_VALUE, allocation.allocated(1, 1));
    }

    @Test
    void disconnectedSurplusCannotPayAnIneligibleRow() {
        var allocation = solve(new long[] { 8, 1, 1 }, new long[] { 3, 3 }, (row, slot) -> (row == 0) == (slot == 0), 1);
        assertFalse(allocation.feasible());
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
    }

    @Test
    void emptyAndZeroDemandProblemsKeepAnEmptySupport() {
        var empty = solve(new long[0], new long[0], (row, slot) -> false, 1);
        assertTrue(empty.feasible());
        assertEquals(0, empty.positiveEdgeCount());
        var zero = solve(new long[] { 0, 4 }, new long[] { 0, 0 }, (row, slot) -> true, 1);
        assertForestWitness(zero, new long[] { 0, 4 }, new long[] { 0, 0 }, (row, slot) -> true);
        assertEquals(0, zero.positiveEdgeCount());
        assertFalse(solve(new long[0], new long[] { 0, 1 }, (row, slot) -> false, 1).feasible());
    }

    @Test
    void budgetSplitsPreserveTheSameForestWitness() {
        long[] supply = { 4, 7, 4 };
        long[] demand = { 6, 6 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var one = solve(supply, demand, matches, 1);
        var many = solve(supply, demand, matches, 31);
        assertForestWitness(one, supply, demand, matches);
        assertForestWitness(many, supply, demand, matches);
        assertEquals(one.cycleCancellationCount(), many.cycleCancellationCount());
        assertEquals(one.maximumPositiveEdgeCount(), many.maximumPositiveEdgeCount());
        for (int row = 0; row < demand.length; row++) {
            for (int slot = 0; slot < supply.length; slot++) {
                assertEquals(one.allocated(row, slot), many.allocated(row, slot));
            }
        }
    }

    @Test
    void zeroThresholdUsesTheSparseProofAndExpandsCompressedAddresses() {
        long[] supply = { 2, 2, 3, 4, 4 };
        long[] demand = { 6, 6 };
        Object[] equivalence = { "first", "first", "second", "second", "third" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 4;
        var sparse = solve(supply, demand, matches, 1);
        var fallback = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence, 0));
        var normal = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence));
        finish(fallback, 1);
        finish(normal, 13);
        assertForestWitness(sparse, supply, demand, matches);
        assertTrue(fallback.feasible());
        assertTrue(normal.feasible());
        assertWitness(supply, demand, matches, fallback::allocated);
        assertWitness(supply, demand, matches, normal::allocated);
    }

    @Test
    void theDefaultMemoryBoundSelectsTheImplicitProofBeforeBuildingDenseAdjacency() {
        int size = 182;
        long[] supply = new long[size];
        long[] demand = new long[size];
        Arrays.fill(supply, 1);
        Arrays.fill(demand, 1);
        assertTrue(ItemSolverMemoryAdmission.denseBytes(size, size, 32_768) > ItemSolverMemoryAdmission.DENSE_SOLVER_BYTES);
        int[] comparisons = { 0 };
        int[] firstPair = { 0 };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), (row, slot) -> {
            comparisons[0]++;
            if (row == 0 && slot == 0) {
                firstPair[0]++;
            }
            return true;
        }));
        finish(allocation, 257);
        assertTrue(allocation.feasible());
        assertTrue(comparisons[0] <= 32_768,
                "The memory bound must select implicit matching before collecting the dense edge threshold");
        assertTrue(firstPair[0] > 1, "The implicit proof must revisit the first discovered pair");
        assertWitness(supply, demand, (row, slot) -> true, allocation::allocated);
        assertForest(demand.length, supply.length, allocation::allocated);
    }

    @Test
    void severalCancellationsKeepReusedHalfEdgesTraversable() {
        // Fixed seed 0x5a12ab, sample 594: several augmentations close support
        // cycles and later augmentations insert edges after those slots are freed.
        long[] baseSupply = { 37, 48, 6, 4, 50, 31, 32, 38, 32, 8 };
        long[] baseDemand = { 12, 42, 3, 13, 43, 43, 44, 37, 43 };
        boolean[][] edges = {
                { true, true, false, true, false, true, false, true, true, true },
                { true, true, true, false, true, true, true, true, false, false },
                { false, true, false, false, true, true, false, true, false, true },
                { false, false, true, true, true, false, false, false, true, true },
                { false, false, false, true, true, true, true, true, true, true },
                { true, true, true, false, false, true, false, false, false, false },
                { false, true, true, true, true, false, false, true, false, true },
                { false, false, false, false, true, true, true, true, false, true },
                { false, true, false, false, false, true, false, false, false, true }
        };
        ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
        assertTrue(referenceFlow(baseSupply, baseDemand, edges));
        for (int scale = 1; scale <= 12; scale++) {
            var supply = baseSupply.clone();
            var demand = baseDemand.clone();
            for (int slot = 0; slot < supply.length; slot++) {
                supply[slot] *= scale;
            }
            for (int row = 0; row < demand.length; row++) {
                demand[row] *= scale;
            }
            var allocation = solve(supply, demand, matches, 1 + scale % 7);
            assertTrue(allocation.cycleCancellationCount() >= 5);
            assertForestWitness(allocation, supply, demand, matches);
        }
    }

    private static SparseItemCapacityAllocation solve(long[] supply, long[] demand, ItemCapacityAllocation.Matches matches, int budget) {
        var allocation = new SparseItemCapacityAllocation(supply.clone(), demand.clone(), matches);
        int temporaryBound = 2 * Math.max(0, supply.length + demand.length - 1);
        for (int tick = 0; tick < 100_000 && !allocation.complete(); tick++) {
            int used = allocation.advance(budget);
            assertTrue(used > 0 && used <= budget);
            assertTrue(allocation.positiveEdgeCount() >= 0);
            assertTrue(allocation.positiveEdgeCount() <= temporaryBound);
            assertTrue(allocation.maximumPositiveEdgeCount() >= allocation.positiveEdgeCount());
            assertTrue(allocation.maximumPositiveEdgeCount() <= temporaryBound, "Temporary positive support exceeded its linear bound");
        }
        assertTrue(allocation.complete(), "Sparse allocation did not finish");
        assertTrue(allocation.positiveEdgeCount() <= Math.max(0, supply.length + demand.length - 1));

        return allocation;
    }

    private static void finish(ItemCapacityAllocation allocation, int budget) {
        for (int tick = 0; tick < 100_000 && !allocation.complete(); tick++) {
            int used = allocation.advance(budget);
            assertTrue(used > 0 && used <= budget);
        }
        assertTrue(allocation.complete(), "Integrated allocation did not finish");
    }

    private static void assertForestWitness(SparseItemCapacityAllocation allocation, long[] supply, long[] demand, ItemCapacityAllocation.Matches matches) {
        assertTrue(allocation.feasible());
        assertWitness(supply, demand, matches, allocation::allocated);
        int positive = assertForest(demand.length, supply.length, allocation::allocated);
        assertEquals(positive, allocation.positiveEdgeCount());
        var visitedHalves = new BitSet();
        int traversed = 0;
        int halfBound = 4 * Math.max(0, supply.length + demand.length - 1);
        for (int row = 0; row < demand.length; row++) {
            var visitedSupplies = new BitSet();
            for (int edge = allocation.firstAllocation(row); edge != -1; edge = allocation.nextAllocation(edge)) {
                assertTrue(edge >= 0 && edge < halfBound, "Witness exposed an edge outside its reusable slot pool");
                assertFalse(visitedHalves.get(edge), "Witness contains a duplicate or cyclic intrusive link");
                visitedHalves.set(edge);
                int slot = allocation.allocationSupply(edge);
                assertTrue(slot >= 0 && slot < supply.length);
                assertFalse(visitedSupplies.get(slot), "Witness exposed two support edges for the same physical pair");
                visitedSupplies.set(slot);
                long count = allocation.allocationAmount(edge);
                assertTrue(count > 0, "Witness exposed a freed support edge");
                assertEquals(allocation.allocated(row, slot), count);
                assertTrue(++traversed <= positive, "Witness traversal exceeded its positive support");
            }
            for (int slot = 0; slot < supply.length; slot++) {
                assertEquals(allocation.allocated(row, slot) > 0, visitedSupplies.get(slot));
            }
        }
        assertEquals(positive, traversed);
    }

    private static int assertForest(int rows, int supplies, Flow flow) {
        int[] parent = new int[rows + supplies];
        for (int node = 0; node < parent.length; node++) {
            parent[node] = node;
        }
        int positive = 0;
        for (int row = 0; row < rows; row++) {
            for (int slot = 0; slot < supplies; slot++) {
                if (flow.allocated(row, slot) > 0) {
                    positive++;
                    int from = find(parent, row);
                    int to = find(parent, rows + slot);
                    assertNotEquals(from, to, "Positive support contains an undirected cycle");
                    parent[from] = to;
                }
            }
        }

        return positive;
    }

    private static int find(int[] parent, int node) {
        while (node != parent[node]) {
            parent[node] = parent[parent[node]];
            node = parent[node];
        }

        return node;
    }

    private static void assertWitness(long[] supply, long[] demand, ItemCapacityAllocation.Matches matches, Flow flow) {
        var consumed = new long[supply.length];
        for (int row = 0; row < demand.length; row++) {
            long paid = 0;
            for (int slot = 0; slot < supply.length; slot++) {
                long count = flow.allocated(row, slot);
                assertTrue(count >= 0);
                if (count > 0) {
                    assertTrue(matches.test(row, slot), "Witness used an ineligible supply");
                }
                paid = Math.addExact(paid, count);
                consumed[slot] = Math.addExact(consumed[slot], count);
                assertTrue(consumed[slot] <= supply[slot], "Witness exceeded real capacity");
            }
            assertEquals(demand[row], paid, "Witness did not satisfy exact row demand");
        }
    }

    private static boolean referenceFlow(long[] supply, long[] demand, boolean[][] matches) {
        int source = demand.length + supply.length;
        int sink = source + 1;
        var residual = new long[sink + 1][sink + 1];
        long expected = 0;
        for (int row = 0; row < demand.length; row++) {
            residual[source][row] = demand[row];
            expected += demand[row];
            for (int slot = 0; slot < supply.length; slot++) {
                if (matches[row][slot]) {
                    residual[row][demand.length + slot] = demand[row];
                }
            }
        }
        for (int slot = 0; slot < supply.length; slot++) {
            residual[demand.length + slot][sink] = supply[slot];
        }
        long paid = 0;
        int[] parent = new int[residual.length];
        int[] queue = new int[residual.length];
        while (true) {
            Arrays.fill(parent, -1);
            parent[source] = source;
            queue[0] = source;
            int head = 0;
            int tail = 1;
            while (head < tail && parent[sink] == -1) {
                int node = queue[head++];
                for (int next = 0; next < residual.length; next++) {
                    if (parent[next] == -1 && residual[node][next] > 0) {
                        parent[next] = node;
                        queue[tail++] = next;
                    }
                }
            }
            if (parent[sink] == -1) {
                return paid == expected;
            }
            long amount = Long.MAX_VALUE;
            for (int node = sink; node != source; node = parent[node]) {
                amount = Math.min(amount, residual[parent[node]][node]);
            }
            for (int node = sink; node != source; node = parent[node]) {
                residual[parent[node]][node] -= amount;
                residual[node][parent[node]] += amount;
            }
            paid += amount;
        }
    }
}
