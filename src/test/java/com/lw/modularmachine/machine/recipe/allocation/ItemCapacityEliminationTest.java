package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ItemCapacityEliminationTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @Test
    void reverseNumberedSingletonStartsTheWholeCascade() {
        long[] supply = { 2, 2, 2, 2 };
        long[] demand = { 2, 2, 2, 2 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 3 ? slot == 0 : slot == 2 - row || slot == 3 - row;

        var allocation = solve(supply, demand, matches, null, 32_768, 1);
        assertWitness(allocation, supply, demand, matches);
        for (int row = 0; row < demand.length; row++) {
            assertEquals(2, allocation.allocated(row, 3 - row));
        }
    }

    @Test
    void aForcedRowDoesNotRemoveSupplyThatStillHasCapacity() {
        long[] supply = { 5, 2 };
        long[] demand = { 2, 3, 2 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 2 || slot == 0;

        var allocation = solve(supply, demand, matches, null, 32_768, 1);
        assertWitness(allocation, supply, demand, matches);
        assertEquals(2, allocation.allocated(0, 0));
        assertEquals(3, allocation.allocated(1, 0));
        assertEquals(2, allocation.allocated(2, 1));
    }

    @Test
    void singletonShortageRejectsWithoutPublishingPartialFlow() {
        var allocation = solve(
                new long[] { 2, 2, 2 }, new long[] { 2, 2, 3 },
                (row, slot) -> row == 2 ? slot == 0 : slot == row || slot == row + 1,
                null, 32_768, 1);

        assertFalse(allocation.feasible());
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
    }

    @Test
    void aLongSharedSingletonSubsetCannotBorrowUnrelatedCapacity() {
        long[] supply = { Long.MAX_VALUE, 10 };
        long[] demand = { Long.MAX_VALUE - 1, 2, 1 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 2 ? slot == 1 : slot == 0;

        var allocation = solve(supply, demand, matches, null, 32_768, 1);
        assertFalse(allocation.feasible());
    }

    @Test
    void forcedAssignmentsDoNotSumIndependentLongMaximumDemands() {
        long[] supply = { Long.MAX_VALUE, Long.MAX_VALUE };
        long[] demand = { Long.MAX_VALUE, Long.MAX_VALUE };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 1 || slot == 0;

        var allocation = solve(supply, demand, matches, null, 32_768, 1);
        assertWitness(allocation, supply, demand, matches);
        assertEquals(Long.MAX_VALUE, allocation.allocated(0, 0));
        assertEquals(Long.MAX_VALUE, allocation.allocated(1, 1));
    }

    @Test
    void compressedSingletonGroupExpandsToEveryRealAddress() {
        long[] supply = { 2, 3, 4 };
        long[] demand = { 4, 5 };
        Object[] equivalence = { "shared", "shared", "other" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;

        var allocation = solve(supply, demand, matches, equivalence, 32_768, 1);
        assertWitness(allocation, supply, demand, matches);
        assertEquals(2, allocation.allocated(1, 0));
        assertEquals(3, allocation.allocated(1, 1));
        assertEquals(4, allocation.allocated(0, 2));
    }

    @Test
    void explicitEliminationAndForcedFallbackAgreeOnTheCascade() {
        long[] supply = { 2, 2, 2, 2 };
        long[] demand = { 2, 2, 2, 2 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 3 ? slot == 0 : slot == 2 - row || slot == 3 - row;

        var explicit = solve(supply, demand, matches, null, 32_768, 1);
        var implicit = solve(supply, demand, matches, null, 0, 7);
        assertWitness(explicit, supply, demand, matches);
        assertWitness(implicit, supply, demand, matches);
    }

    @Test
    void retargetReleasesAFormerlyForcedAllocation() {
        long[] supply = { 2, 2, 2 };
        ItemCapacityAllocation.Matches matches = chain();
        var allocation = solve(supply, new long[] { 2, 2, 2 }, matches, null, 32_768, 1);
        assertEquals(2, allocation.allocated(2, 0));

        allocation.retarget(new long[] { 4, 2, 0 });
        finish(allocation, 1);
        assertWitness(allocation, supply, new long[] { 4, 2, 0 }, matches);
        assertEquals(2, allocation.allocated(0, 0));
        assertEquals(2, allocation.allocated(0, 1));
        assertEquals(2, allocation.allocated(1, 2));
        assertEquals(0, allocation.allocated(2, 0));
    }

    @Test
    void aFailedRetargetCanRecoverAfterTheForcedDemandIsReduced() {
        long[] supply = { 2, 2, 2 };
        ItemCapacityAllocation.Matches matches = chain();
        var allocation = solve(supply, new long[] { 2, 2, 2 }, matches, null, 32_768, 1);

        allocation.retarget(new long[] { 4, 3, 1 });
        finish(allocation, 1);
        assertFalse(allocation.feasible());

        allocation.retarget(new long[] { 3, 2, 1 });
        finish(allocation, 1);
        assertWitness(allocation, supply, new long[] { 3, 2, 1 }, matches);
        assertEquals(1, allocation.allocated(2, 0));
    }

    @Test
    void anInitiallyFailedCascadeKeepsLegalSeedFlowForRecovery() {
        long[] supply = { 2, 2, 1 };
        ItemCapacityAllocation.Matches matches = chain();
        var allocation = solve(supply, new long[] { 2, 2, 2 }, matches, null, 32_768, 1);
        assertFalse(allocation.feasible());

        allocation.retarget(new long[] { 3, 1, 1 });
        finish(allocation, 1);
        assertWitness(allocation, supply, new long[] { 3, 1, 1 }, matches);
    }

    @Test
    void zeroAndOneWorkKeepTheCascadePendingAndAccountForMatcherVisits() {
        int[] comparisons = { 0 };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(
                new long[] { 2, 2, 2, 2 }, new long[] { 2, 2, 2, 2 },
                (row, slot) -> {
                    comparisons[0]++;
                    return row == 3 ? slot == 0 : slot == 2 - row || slot == 3 - row;
                }));

        assertEquals(0, allocation.advance(0));
        assertEquals(0, comparisons[0]);
        assertFalse(allocation.complete());
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));

        for (int work = 0; work < 100_000 && !allocation.complete(); work++) {
            int previous = comparisons[0];
            assertEquals(1, allocation.advance(1));
            assertTrue(comparisons[0] - previous <= 1);
            int after = comparisons[0];
            assertEquals(0, allocation.advance(0));
            assertEquals(after, comparisons[0]);
        }
        assertTrue(allocation.complete());
        assertTrue(allocation.feasible());
    }

    @Test
    void theSameHistoryProducesTheSameWitnessAcrossBudgetSplits() {
        long[] supply = { 2, 2, 2 };
        ItemCapacityAllocation.Matches matches = chain();
        var one = solve(supply, new long[] { 2, 2, 2 }, matches, null, 32_768, 1);
        var many = solve(supply, new long[] { 2, 2, 2 }, matches, null, 32_768, 23);
        long[][] targets = { { 4, 2, 0 }, { 4, 3, 1 }, { 3, 2, 1 }, { 0, 0, 0 }, { 2, 2, 2 } };

        for (var target : targets) {
            one.retarget(target.clone());
            many.retarget(target.clone());
            finish(one, 1);
            finish(many, 23);
            assertEquals(one.feasible(), many.feasible());
            if (one.feasible()) {
                assertWitness(one, supply, target, matches);
                assertWitness(many, supply, target, matches);
                for (int row = 0; row < target.length; row++) {
                    for (int slot = 0; slot < supply.length; slot++) {
                        assertEquals(one.allocated(row, slot), many.allocated(row, slot));
                    }
                }
            }
        }
    }

    @Test
    void seededSmallGraphsAgreeWithIndependentExhaustiveAssignment() {
        var random = new Random(0xe11a1a7eL);
        for (int sample = 0; sample < 500; sample++) {
            int rows = 1 + random.nextInt(4);
            int slots = 1 + random.nextInt(4);
            long[] supply = new long[slots];
            long[] demand = new long[rows];
            boolean[][] edges = new boolean[rows][slots];
            for (int slot = 0; slot < slots; slot++) {
                supply[slot] = random.nextInt(4);
            }
            for (int row = 0; row < rows; row++) {
                demand[row] = random.nextInt(4);
                for (int slot = 0; slot < slots; slot++) {
                    edges[row][slot] = random.nextBoolean();
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            boolean expected = exhaustive(supply.clone(), demand, edges, 0, demand[0], new HashSet<>());
            var explicit = solve(supply, demand, matches, null, 32_768, 1 + sample % 7);
            var implicit = solve(supply, demand, matches, null, 0, 1 + sample % 5);
            assertEquals(expected, explicit.feasible(), "explicit sample=" + sample);
            assertEquals(expected, implicit.feasible(), "implicit sample=" + sample);
            if (expected) {
                assertWitness(explicit, supply, demand, matches);
                assertWitness(implicit, supply, demand, matches);
            }
        }
    }

    private static ItemCapacityAllocation.Matches chain() {
        return (row, slot) -> switch (row) {
            case 0 -> slot < 2;
            case 1 -> slot > 0;
            default -> slot == 0;
        };
    }

    private static ItemCapacityAllocation solve(long[] supply, long[] demand, ItemCapacityAllocation.Matches matches, Object[] equivalence, int maximumEdges, int budget) {
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), demand.clone(), matches, equivalence, maximumEdges));
        finish(allocation, budget);

        return allocation;
    }

    private static void finish(ItemCapacityAllocation allocation, int budget) {
        for (int visit = 0; visit < 100_000 && !allocation.complete(); visit++) {
            int used = allocation.advance(budget);
            assertTrue(used > 0 && used <= budget);
        }
        assertTrue(allocation.complete(), "Elimination allocation did not finish");
    }

    private static void assertWitness(ItemCapacityAllocation allocation, long[] supply, long[] demand, ItemCapacityAllocation.Matches matches) {
        assertTrue(allocation.feasible());
        long[] consumed = new long[supply.length];
        for (int row = 0; row < demand.length; row++) {
            long paid = 0;
            for (int slot = 0; slot < supply.length; slot++) {
                long count = allocation.allocated(row, slot);
                assertTrue(count >= 0);
                if (count > 0) {
                    assertTrue(matches.test(row, slot), "Witness used an ineligible supply");
                }
                paid = Math.addExact(paid, count);
                consumed[slot] = Math.addExact(consumed[slot], count);
                assertTrue(consumed[slot] <= supply[slot], "Witness exceeded physical capacity");
            }
            assertEquals(demand[row], paid);
        }
    }

    private static boolean exhaustive(long[] supply, long[] demand, boolean[][] edges, int row, long remaining, Set<String> failed) {
        if (remaining == 0) {
            return row + 1 == demand.length || exhaustive(supply, demand, edges, row + 1, demand[row + 1], failed);
        }
        String state = row + ":" + remaining + ":" + Arrays.toString(supply);
        if (failed.contains(state)) {
            return false;
        }
        for (int slot = 0; slot < supply.length; slot++) {
            if (supply[slot] > 0 && edges[row][slot]) {
                supply[slot]--;
                boolean feasible = exhaustive(supply, demand, edges, row, remaining - 1, failed);
                supply[slot]++;
                if (feasible) {
                    return true;
                }
            }
        }
        failed.add(state);

        return false;
    }
}
