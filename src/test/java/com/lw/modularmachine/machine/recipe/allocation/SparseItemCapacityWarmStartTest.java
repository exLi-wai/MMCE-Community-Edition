package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class SparseItemCapacityWarmStartTest {

    @Test
    void aLargerTargetCanRerouteRetainedFlowForANarrowerRow() {
        long[] supply = { 3, 3 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot == 0;
        var allocation = new SparseItemCapacityAllocation(supply.clone(), new long[] { 3, 0 }, matches);
        finish(allocation, 1, 2, 2);
        assertEquals(3, allocation.allocated(0, 0));
        allocation.retarget(new long[] { 3, 3 });
        finish(allocation, 1, 2, 2);
        assertWitness(allocation, supply, new long[] { 3, 3 }, matches);
        assertEquals(3, allocation.allocated(0, 1));
        assertEquals(3, allocation.allocated(1, 0));
    }

    @Test
    void aSmallerOrEqualTargetReusesLegalSupportWithoutMatchingAgain() {
        int[] comparisons = { 0 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> {
            comparisons[0]++;
            return true;
        };
        var allocation = new SparseItemCapacityAllocation(new long[] { 7, 7 }, new long[] { 5, 4 }, matches);
        finish(allocation, 1, 2, 2);
        comparisons[0] = 0;
        allocation.retarget(new long[] { 3, 2 });
        assertFalse(allocation.complete());
        assertEquals(0, allocation.advance(0));
        finish(allocation, 1, 2, 2);
        assertEquals(0, comparisons[0]);
        long[][] previous = snapshot(allocation, 2, 2);
        allocation.retarget(new long[] { 3, 2 });
        finish(allocation, 7, 2, 2);
        assertEquals(0, comparisons[0]);
        assertMatrix(previous, allocation, 2, 2);
        assertWitness(allocation, new long[] { 7, 7 }, new long[] { 3, 2 }, (row, slot) -> true);
    }

    @Test
    void anInfeasiblePartialProofCanBeReducedAndGrownAgain() {
        long[] supply = { 3, 3 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot == 0;
        var allocation = new SparseItemCapacityAllocation(supply.clone(), new long[] { 4, 4 }, matches);
        finish(allocation, 1, 2, 2);
        assertFalse(allocation.feasible());
        allocation.retarget(new long[] { 2, 2 });
        finish(allocation, 1, 2, 2);
        assertWitness(allocation, supply, new long[] { 2, 2 }, matches);
        allocation.retarget(new long[] { 3, 3 });
        finish(allocation, 11, 2, 2);
        assertWitness(allocation, supply, new long[] { 3, 3 }, matches);
        allocation.retarget(new long[] { 0, 0 });
        finish(allocation, 1, 2, 2);
        assertWitness(allocation, supply, new long[] { 0, 0 }, matches);
        assertEquals(0, allocation.positiveEdgeCount());
    }

    @Test
    void retargetingCannotPublishAPartialWitnessOrReplaceAnActiveTarget() {
        var allocation = new SparseItemCapacityAllocation(new long[] { 4, 4 }, new long[] { 2, 2 }, (row, slot) -> true);
        assertThrows(IllegalStateException.class, () -> allocation.retarget(new long[] { 1, 1 }));
        finish(allocation, 1, 2, 2);
        assertThrows(IllegalArgumentException.class, () -> allocation.retarget(new long[] { 1 }));
        assertTrue(allocation.complete());
        assertTrue(allocation.feasible());
        allocation.retarget(new long[] { 3, 3 });
        assertFalse(allocation.complete());
        assertEquals(0, allocation.advance(0));
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
        assertThrows(IllegalStateException.class, () -> allocation.firstAllocation(0));
        assertThrows(IllegalStateException.class, () -> allocation.retarget(new long[] { 2, 2 }));
        assertEquals(1, allocation.advance(1));
        assertFalse(allocation.complete());
        finish(allocation, 1, 2, 2);
        assertWitness(allocation, new long[] { 4, 4 }, new long[] { 3, 3 }, (row, slot) -> true);
    }

    @Test
    void consecutiveTargetsWhoseTotalsExceedLongMaximumKeepExactMarginals() {
        long[] supply = { Long.MAX_VALUE, Long.MAX_VALUE };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == slot;
        var allocation = new SparseItemCapacityAllocation(supply.clone(), new long[] { Long.MAX_VALUE, Long.MAX_VALUE }, matches);
        finish(allocation, 1, 2, 2);
        long[][] targets = {
                { Long.MAX_VALUE - 1, 1 },
                { 0, Long.MAX_VALUE },
                { Long.MAX_VALUE, 0 },
                { Long.MAX_VALUE, Long.MAX_VALUE }
        };
        for (var target : targets) {
            allocation.retarget(target.clone());
            finish(allocation, 1, 2, 2);
            assertWitness(allocation, supply, target, matches);
        }
    }

    @Test
    void seededSequencesAgreeWithAnIndependentFreshReferenceFlow() {
        var random = new Random(0x7a2e71L);
        for (int sample = 0; sample < 180; sample++) {
            int rows = 1 + random.nextInt(5);
            int slots = 1 + random.nextInt(5);
            long[] supply = new long[slots];
            boolean[][] edges = new boolean[rows][slots];
            for (int slot = 0; slot < slots; slot++) {
                supply[slot] = random.nextInt(7);
            }
            for (int row = 0; row < rows; row++) {
                for (int slot = 0; slot < slots; slot++) {
                    edges[row][slot] = random.nextBoolean();
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            var target = new long[rows];
            var allocation = new SparseItemCapacityAllocation(supply.clone(), target.clone(), matches);
            finish(allocation, 1, rows, slots);
            for (int step = 0; step < 12; step++) {
                for (int row = 0; row < rows; row++) {
                    target[row] = step == 11 ? 0 : random.nextInt(11);
                }
                allocation.retarget(target.clone());
                finish(allocation, 1 + step % 5, rows, slots);
                assertEquals(referenceFlow(supply, target, edges), allocation.feasible(), "sample=" + sample + ", step=" + step);
                if (allocation.feasible()) {
                    assertWitness(allocation, supply, target, matches);
                }
            }
        }
    }

    @Test
    void theSameTargetHistoryProducesTheSameWitnessAcrossBudgetSplits() {
        long[] supply = { 4, 7, 4 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var one = new SparseItemCapacityAllocation(supply.clone(), new long[] { 6, 6 }, matches);
        var many = new SparseItemCapacityAllocation(supply.clone(), new long[] { 6, 6 }, matches);
        finish(one, 1, 2, 3);
        finish(many, 29, 2, 3);
        long[][] targets = { { 3, 4 }, { 7, 7 }, { 6, 8 }, { 2, 2 }, { 6, 6 } };
        for (var target : targets) {
            one.retarget(target.clone());
            many.retarget(target.clone());
            finish(one, 1, 2, 3);
            finish(many, 29, 2, 3);
            assertEquals(one.feasible(), many.feasible());
            if (one.feasible()) {
                assertMatrix(snapshot(one, 2, 3), many, 2, 3);
            }
        }
    }

    @Test
    void aDenseCyclicSeedIsImportedInCursorOrderAndNormalizedWithinBudget() {
        long[] supply = { 3, 3, 3 };
        long[] target = { 3, 3, 3 };
        var seed = new OrderedSeed(new long[][] { { 1, 1, 1 }, { 1, 1, 1 }, { 1, 1, 1 } });
        var allocation = new SparseItemCapacityAllocation(supply.clone(), target.clone(), (row, slot) -> true, seed);
        assertEquals(0, allocation.advance(0));
        assertEquals(0, seed.visitedRows);
        assertEquals(0, seed.visitedEdges);
        assertFalse(allocation.complete());
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
        finish(allocation, 1, 3, 3);
        assertEquals(3, seed.visitedRows);
        assertEquals(9, seed.visitedEdges);
        assertTrue(allocation.cycleCancellationCount() > 0);
        assertWitness(allocation, supply, target, (row, slot) -> true);
    }

    @Test
    void seedImportTruncatesOldRowsAndSkipsAllFlowForAZeroTarget() {
        long[] supply = { 3, 3, 3 };
        long[] target = { 0, 2, 1 };
        var seed = new OrderedSeed(new long[][] { { 1, 1, 1 }, { 1, 1, 1 }, { 1, 1, 1 } });
        int[] zeroRowMatches = { 0 };
        var allocation = new SparseItemCapacityAllocation(supply.clone(), target.clone(), (row, slot) -> {
            if (row == 0) {
                zeroRowMatches[0]++;
            }
            return true;
        }, seed);
        finish(allocation, 1, 3, 3);
        assertEquals(3, seed.visitedRows);
        assertEquals(9, seed.visitedEdges);
        assertEquals(0, zeroRowMatches[0]);
        assertWitness(allocation, supply, target, (row, slot) -> true);
        allocation.retarget(new long[] { 3, 3, 3 });
        finish(allocation, 1, 3, 3);
        assertWitness(allocation, supply, new long[] { 3, 3, 3 }, (row, slot) -> true);
    }

    @Test
    void anImportedPartialSeedCanFailThenRecoverAtALowerTarget() {
        long[] supply = { 3, 3 };
        var seed = new OrderedSeed(new long[][] { { 1, 1 }, { 1, 1 } });
        var allocation = new SparseItemCapacityAllocation(supply.clone(), new long[] { 4, 4 }, (row, slot) -> true, seed);
        finish(allocation, 1, 2, 2);
        assertFalse(allocation.feasible());
        assertEquals(2, seed.visitedRows);
        assertEquals(4, seed.visitedEdges);
        allocation.retarget(new long[] { 2, 2 });
        finish(allocation, 1, 2, 2);
        assertWitness(allocation, supply, new long[] { 2, 2 }, (row, slot) -> true);
        allocation.retarget(new long[] { 3, 3 });
        finish(allocation, 17, 2, 2);
        assertWitness(allocation, supply, new long[] { 3, 3 }, (row, slot) -> true);
    }

    /** Enforces the single live iterator contract used by the physical bridge. */
    private static final class OrderedSeed implements SparseItemCapacityAllocation.Seed {

        private final long[][] amounts;
        private int row = -1;
        private int current = -1;
        private int read;
        private int visitedRows;
        private int visitedEdges;

        private OrderedSeed(long[][] amounts) {
            this.amounts = amounts;
        }

        @Override
        public int firstAllocation(int row) {
            assertEquals(-1, current, "Seed started a row before exhausting its previous iterator");
            assertEquals(this.row + 1, row, "Seed rows were not visited once in order");
            this.row = row;
            visitedRows++;

            return select(0);
        }

        @Override
        public int nextAllocation(int edge) {
            requireCurrent(edge);
            assertEquals(3, read, "Seed advanced before reading the current supply and amount");
            visitedEdges++;

            return select(edge % amounts[row].length + 1);
        }

        @Override
        public int allocationSupply(int edge) {
            requireCurrent(edge);
            assertEquals(0, read & 1, "Seed supply was read twice");
            read |= 1;

            return edge % amounts[row].length;
        }

        @Override
        public long allocationAmount(int edge) {
            requireCurrent(edge);
            assertEquals(0, read & 2, "Seed amount was read twice");
            read |= 2;

            return amounts[row][edge % amounts[row].length];
        }

        private int select(int slot) {
            while (slot < amounts[row].length && amounts[row][slot] == 0) {
                slot++;
            }
            current = slot == amounts[row].length ? -1 : row * amounts[row].length + slot;
            read = 0;

            return current;
        }

        private void requireCurrent(int edge) {
            assertTrue(current >= 0);
            assertEquals(current, edge, "Seed accessed a stale edge after advancing its single iterator");
        }
    }

    private static void finish(SparseItemCapacityAllocation allocation, int budget, int rows, int slots) {
        int temporaryBound = 2 * Math.max(0, rows + slots - 1);
        for (int work = 0; work < 100_000 && !allocation.complete(); work++) {
            int used = allocation.advance(budget);
            assertTrue(used > 0 && used <= budget);
            assertTrue(allocation.positiveEdgeCount() <= temporaryBound);
            assertTrue(allocation.maximumPositiveEdgeCount() <= temporaryBound);
        }
        assertTrue(allocation.complete(), "Warm-start allocation did not finish");
        assertTrue(allocation.positiveEdgeCount() <= Math.max(0, rows + slots - 1));
    }

    private static void assertWitness(SparseItemCapacityAllocation allocation, long[] supply, long[] target, ItemCapacityAllocation.Matches matches) {
        assertTrue(allocation.feasible());
        long[] consumed = new long[supply.length];
        int[] parent = new int[target.length + supply.length];
        for (int node = 0; node < parent.length; node++) {
            parent[node] = node;
        }
        int positive = 0;
        for (int row = 0; row < target.length; row++) {
            long paid = 0;
            for (int slot = 0; slot < supply.length; slot++) {
                long count = allocation.allocated(row, slot);
                assertTrue(count >= 0);
                if (count > 0) {
                    assertTrue(matches.test(row, slot));
                    int from = root(parent, row);
                    int to = root(parent, target.length + slot);
                    assertNotEquals(from, to, "Retargeted support contains a cycle");
                    parent[from] = to;
                    positive++;
                }
                paid = Math.addExact(paid, count);
                consumed[slot] = Math.addExact(consumed[slot], count);
                assertTrue(consumed[slot] <= supply[slot]);
            }
            assertEquals(target[row], paid);
        }
        assertEquals(positive, allocation.positiveEdgeCount());
    }

    private static int root(int[] parent, int node) {
        while (node != parent[node]) {
            node = parent[node];
        }

        return node;
    }

    private static long[][] snapshot(SparseItemCapacityAllocation allocation, int rows, int slots) {
        long[][] result = new long[rows][slots];
        for (int row = 0; row < rows; row++) {
            for (int slot = 0; slot < slots; slot++) {
                result[row][slot] = allocation.allocated(row, slot);
            }
        }

        return result;
    }

    private static void assertMatrix(long[][] expected, SparseItemCapacityAllocation allocation, int rows, int slots) {
        for (int row = 0; row < rows; row++) {
            for (int slot = 0; slot < slots; slot++) {
                assertEquals(expected[row][slot], allocation.allocated(row, slot));
            }
        }
    }

    static boolean referenceFlow(long[] supply, long[] demand, boolean[][] matches) {
        int source = demand.length + supply.length;
        int sink = source + 1;
        long[][] residual = new long[sink + 1][sink + 1];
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
