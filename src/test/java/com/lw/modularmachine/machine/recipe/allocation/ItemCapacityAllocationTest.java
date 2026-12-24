package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ItemCapacityAllocationTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @Test
    void narrowerRowCanMoveAnEarlierReservation() {
        var allocation = solve(new long[] { 1, 1 }, new long[] { 1, 1 }, (row, supply) -> row == 0 || supply == 0, 1);
        assertTrue(allocation.feasible());
        assertEquals(1, allocation.allocated(0, 1));
        assertEquals(1, allocation.allocated(1, 0));
    }

    @Test
    void sharedNarrowCapacityCannotBeCountedTwice() {
        var allocation = solve(new long[] { 1, 1, 1 }, new long[] { 1, 1, 1 }, (row, supply) -> row == 2 || supply == 0, 3);
        assertFalse(allocation.feasible());
    }

    @Test
    void largeQuantitiesAreNotExpandedIntoUnitsOrSummedAcrossRows() {
        var allocation = solve(
                new long[] { Long.MAX_VALUE, Long.MAX_VALUE },
                new long[] { Long.MAX_VALUE, Long.MAX_VALUE },
                (row, supply) -> row == 0 || supply == 0,
                1);
        assertTrue(allocation.feasible());
        assertEquals(Long.MAX_VALUE, allocation.allocated(0, 1));
        assertEquals(Long.MAX_VALUE, allocation.allocated(1, 0));
    }

    @Test
    void everySmallOverlapGraphAgreesWithExhaustiveAssignment() {
        for (int graph = 0; graph < 512; graph++) {
            final int edges = graph;
            for (int supplyMask = 0; supplyMask < 8; supplyMask++) {
                var supply = new long[3];
                for (int index = 0; index < 3; index++) {
                    supply[index] = (supplyMask >>> index) & 1;
                }
                var allocation = solve(supply.clone(), new long[] { 1, 1, 1 }, (row, slot) -> (edges & (1 << (row * 3 + slot))) != 0, 2);
                assertEquals(exhaustive(supply, edges, 0), allocation.feasible(), "graph=" + graph + ", supply=" + supplyMask);
            }
        }
    }

    @Test
    void zeroBudgetDoesNotAdvanceOrInspectMatches() {
        int[] inspected = { 0 };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 2 }, new long[] { 2 }, (row, supply) -> {
            inspected[0]++;
            return true;
        }));
        assertEquals(0, allocation.advance(0));
        assertFalse(allocation.complete());
        assertEquals(0, inspected[0]);
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
        assertThrows(IllegalArgumentException.class, () -> allocation.advance(-1));
        while (!allocation.complete()) {
            assertEquals(1, allocation.advance(1));
            int previous = inspected[0];
            assertEquals(0, allocation.advance(0));
            assertEquals(previous, inspected[0]);
        }
        assertTrue(allocation.feasible());
        assertEquals(2, allocation.allocated(0, 0));
        assertEquals(0, allocation.advance(1));
    }

    @Test
    void emptyGraphsAndZeroDemandDoNotRequireSupply() {
        assertTrue(solve(new long[0], new long[0], (row, supply) -> false, 1).feasible());
        assertTrue(solve(new long[0], new long[] { 0, 0 }, (row, supply) -> false, 1).feasible());
        assertFalse(solve(new long[0], new long[] { 0, 1 }, (row, supply) -> false, 1).feasible());
        var allocation = solve(new long[] { 0, 4 }, new long[] { 0, 0 }, (row, supply) -> true, 1);
        assertWitness(allocation, new long[] { 0, 4 }, new long[] { 0, 0 }, (row, supply) -> true);
    }

    @Test
    void disconnectedSurplusCannotPayAnotherComponentsDeficit() {
        var allocation = solve(new long[] { 8, 1, 1 }, new long[] { 3, 3 }, (row, supply) -> (row == 0) == (supply == 0), 1);
        assertFalse(allocation.feasible());
    }

    @Test
    void independentAndCompleteComponentsProduceExactCapacityWitnesses() {
        long[] supply = { 2, 3, 2, 4, 1, 8 };
        long[] demand = { 5, 3, 4, 7 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> switch (row) {
            case 0 -> slot < 2;
            case 1, 2 -> slot >= 2 && slot < 5;
            case 3 -> slot == 5;
            default -> false;
        };
        var allocation = solve(supply.clone(), demand.clone(), matches, 1);
        assertWitness(allocation, supply, demand, matches);
    }

    @Test
    void aLongAlternatingPathCanMoveSeveralReservations() {
        long[] supply = { 1, 1, 1, 1 };
        long[] demand = { 1, 1, 1, 1 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 3 ? slot == 0 : slot == row || slot == row + 1;
        var allocation = solve(supply.clone(), demand.clone(), matches, 1);
        assertWitness(allocation, supply, demand, matches);
        assertEquals(1, allocation.allocated(0, 1));
        assertEquals(1, allocation.allocated(1, 2));
        assertEquals(1, allocation.allocated(2, 3));
        assertEquals(1, allocation.allocated(3, 0));
    }

    @Test
    void equivalentSuppliesMayTogetherExceedLongMaximum() {
        long[] supply = { Long.MAX_VALUE, Long.MAX_VALUE, 1 };
        long[] demand = { Long.MAX_VALUE, Long.MAX_VALUE, 1 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> true;
        var allocation = solve(supply.clone(), demand.clone(), matches, 1);
        assertWitness(allocation, supply, demand, matches);
    }

    @Test
    void seededCapacityGraphsAgreeWithIndependentReferenceFlow() {
        var random = new Random(0x1a110ca7L);
        for (int sample = 0; sample < 750; sample++) {
            int rowCount = 1 + random.nextInt(5);
            int slotCount = 1 + random.nextInt(5);
            var supply = new long[slotCount];
            var demand = new long[rowCount];
            var edges = new boolean[rowCount][slotCount];
            for (int slot = 0; slot < slotCount; slot++) {
                supply[slot] = random.nextInt(5);
            }
            for (int row = 0; row < rowCount; row++) {
                demand[row] = random.nextInt(6);
                for (int slot = 0; slot < slotCount; slot++) {
                    edges[row][slot] = random.nextBoolean();
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            var allocation = solve(supply.clone(), demand.clone(), matches, 1 + sample % 7);
            assertEquals(referenceFlow(supply, demand, edges), allocation.feasible(), "sample=" + sample);
            if (allocation.feasible()) {
                assertWitness(allocation, supply, demand, matches);
            }
        }
    }

    @Test
    void pausingAtDifferentWorkBoundariesKeepsTheSameWitness() {
        long[] supply = { 4, 2, 3, 5, 1, 6 };
        long[] demand = { 5, 4, 3, 4 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> switch (row) {
            case 0 -> slot <= 3;
            case 1 -> slot <= 1 || slot == 4;
            case 2 -> slot == 2 || slot == 5;
            case 3 -> slot >= 3;
            default -> false;
        };
        var singleWork = solve(supply.clone(), demand.clone(), matches, 1);
        var largerWork = solve(supply.clone(), demand.clone(), matches, 23);
        assertWitness(singleWork, supply, demand, matches);
        assertWitness(largerWork, supply, demand, matches);
        for (int row = 0; row < demand.length; row++) {
            for (int slot = 0; slot < supply.length; slot++) {
                assertEquals(singleWork.allocated(row, slot), largerWork.allocated(row, slot));
            }
        }
    }

    @Test
    void compressedSupplyExpandsToItsRealAddresses() {
        long[] supply = { 2, 0, 3, 4 };
        long[] demand = { 4, 5 };
        Object[] equivalence = { "shared", "shared", "shared", "other" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 3;
        var compressed = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence)), 1);
        var uncompressed = solve(supply.clone(), demand.clone(), matches, 1);
        assertWitness(compressed, supply, demand, matches);
        assertWitness(uncompressed, supply, demand, matches);
        assertEquals(2, compressed.allocated(1, 0));
        assertEquals(0, compressed.allocated(1, 1));
        assertEquals(3, compressed.allocated(1, 2));
        assertEquals(4, compressed.allocated(0, 3));
    }

    @Test
    void compressedCapacityOverflowSplitsWithoutLosingSupply() {
        long[] supply = { Long.MAX_VALUE - 1, 2, Long.MAX_VALUE - 1 };
        long[] demand = { Long.MAX_VALUE, Long.MAX_VALUE };
        Object[] equivalence = { "same", "same", "same" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> true;
        var compressed = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence)), 1);
        var implicit = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence, 0)), 1);
        var uncompressed = solve(supply.clone(), demand.clone(), matches, 1);
        assertWitness(compressed, supply, demand, matches);
        assertWitness(implicit, supply, demand, matches);
        assertWitness(uncompressed, supply, demand, matches);
    }

    @Test
    void distinctEquivalenceKeysWithHashCollisionKeepTheirEligibility() {
        long[] supply = { 2, 3 };
        long[] demand = { 3, 2 };
        Object[] equivalence = { "Aa", "BB" };
        assertEquals(equivalence[0].hashCode(), equivalence[1].hashCode());
        ItemCapacityAllocation.Matches matches = (row, slot) -> row != slot;
        var allocation = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence)), 1);
        assertWitness(allocation, supply, demand, matches);
        assertEquals(3, allocation.allocated(0, 1));
        assertEquals(2, allocation.allocated(1, 0));
    }

    @Test
    void equivalentSuppliesInspectOnlyTheirRepresentative() {
        long[] supply = new long[128];
        Object[] equivalence = new Object[supply.length];
        Arrays.fill(supply, 1);
        Arrays.fill(equivalence, "same");
        long[] demand = { 64, 64 };
        boolean[] inspected = new boolean[supply.length];
        int[] comparisons = { 0 };
        var allocation = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), (row, slot) -> {
            inspected[slot] = true;
            comparisons[0]++;
            return true;
        }, equivalence)), 1);
        assertWitness(allocation, supply, demand, (row, slot) -> true);
        int representatives = 0;
        for (boolean visited : inspected) {
            if (visited) {
                representatives++;
            }
        }
        assertEquals(1, representatives);
        assertTrue(comparisons[0] > 0 && comparisons[0] <= demand.length);
    }

    @Test
    void nullEquivalenceKeysKeepSuppliesSeparate() {
        boolean[] inspected = new boolean[2];
        var allocation = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 1, 1 }, new long[] { 2 }, (row, slot) -> {
            inspected[slot] = true;
            return true;
        }, new Object[2])), 1);
        assertTrue(allocation.feasible());
        assertTrue(inspected[0]);
        assertTrue(inspected[1]);
        assertEquals(1, allocation.allocated(0, 0));
        assertEquals(1, allocation.allocated(0, 1));
    }

    @Test
    void implicitFallbackAndDinicAgreeOnCompressedCapacityGraphs() {
        var random = new Random(0xc0a1e5ceL);
        for (int sample = 0; sample < 500; sample++) {
            int rowCount = 1 + random.nextInt(5);
            int slotCount = 2 + random.nextInt(7);
            int groupCount = 1 + random.nextInt(slotCount);
            var supply = new long[slotCount];
            var demand = new long[rowCount];
            var groups = new int[slotCount];
            var equivalence = new Object[slotCount];
            var groupEdges = new boolean[rowCount][groupCount];
            var edges = new boolean[rowCount][slotCount];
            for (int slot = 0; slot < slotCount; slot++) {
                supply[slot] = random.nextInt(5);
                groups[slot] = random.nextInt(groupCount);
                equivalence[slot] = Integer.valueOf(groups[slot]);
            }
            for (int row = 0; row < rowCount; row++) {
                demand[row] = random.nextInt(7);
                for (int group = 0; group < groupCount; group++) {
                    groupEdges[row][group] = random.nextBoolean();
                }
                for (int slot = 0; slot < slotCount; slot++) {
                    edges[row][slot] = groupEdges[row][groups[slot]];
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            var dinic = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence)), 1);
            var implicit = finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence, 0)), 1);
            var canonical = finish(ItemSolverTestResources.track(ItemCapacityAllocation.canonical(supply.clone(), demand.clone(), matches)), 1);
            boolean expected = referenceFlow(supply, demand, edges);
            assertEquals(expected, dinic.feasible(), "Dinic sample=" + sample);
            assertEquals(expected, implicit.feasible(), "Implicit sample=" + sample);
            assertEquals(expected, canonical.feasible(), "Canonical sample=" + sample);
            if (expected) {
                assertWitness(dinic, supply, demand, matches);
                assertWitness(implicit, supply, demand, matches);
                assertWitness(canonical, supply, demand, matches);
            }
        }
    }

    private static void assertWitness(ItemCapacityAllocation allocation, long[] supply, long[] demand, ItemCapacityAllocation.Matches matches) {
        assertTrue(allocation.feasible());
        var consumed = new long[supply.length];
        for (int row = 0; row < demand.length; row++) {
            long total = 0;
            for (int slot = 0; slot < supply.length; slot++) {
                long count = allocation.allocated(row, slot);
                assertTrue(count >= 0);
                if (count > 0) {
                    assertTrue(matches.test(row, slot), "Witness used an ineligible supply");
                }
                total = Math.addExact(total, count);
                consumed[slot] = Math.addExact(consumed[slot], count);
                assertTrue(consumed[slot] <= supply[slot], "Witness exceeded physical capacity");
            }
            assertEquals(demand[row], total, "Witness did not pay the exact row demand");
        }
    }

    private static boolean referenceFlow(long[] supply, long[] demand, boolean[][] matches) {
        int sink = demand.length + supply.length + 1;
        int source = sink - 1;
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
        var queue = new int[residual.length];
        var parent = new int[residual.length];
        while (true) {
            Arrays.fill(parent, -1);
            int head = 0;
            int tail = 1;
            queue[0] = source;
            parent[source] = source;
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

    private static boolean exhaustive(long[] supply, int edges, int row) {
        if (row == 3) {
            return true;
        }
        for (int slot = 0; slot < 3; slot++) {
            if (supply[slot] > 0 && (edges & (1 << (row * 3 + slot))) != 0) {
                supply[slot]--;
                boolean feasible = exhaustive(supply, edges, row + 1);
                supply[slot]++;
                if (feasible) {
                    return true;
                }
            }
        }
        return false;
    }

    private static ItemCapacityAllocation solve(long[] supply, long[] demand, ItemCapacityAllocation.Matches matches, int budget) {
        return finish(ItemSolverTestResources.track(new ItemCapacityAllocation(supply, demand, matches)), budget);
    }

    private static ItemCapacityAllocation finish(ItemCapacityAllocation allocation, int budget) {
        for (int tick = 0; tick < 10000 && !allocation.complete(); tick++) {
            assertTrue(allocation.advance(budget) <= budget);
        }
        assertTrue(allocation.complete(), "Allocation did not finish");
        return allocation;
    }
}
