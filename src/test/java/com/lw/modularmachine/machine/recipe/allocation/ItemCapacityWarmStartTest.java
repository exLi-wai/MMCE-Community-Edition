package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ItemCapacityWarmStartTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @Test
    void compressedWitnessCanGrowShrinkAndRecoverFromAnInfeasibleTarget() {
        long[] supply = { 2, 2, 3 };
        Object[] equivalence = { "shared", "shared", "other" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 3, 0 }, matches, equivalence));
        finish(allocation, 1);
        long[][] targets = { { 3, 4 }, { 2, 2 }, { 4, 4 }, { 2, 3 }, { 0, 0 }, { 3, 4 } };
        for (var target : targets) {
            allocation.retarget(target.clone());
            finish(allocation, 1);
            if (target[0] == 4) {
                assertFalse(allocation.feasible());
            } else {
                assertWitness(allocation, supply, target, matches);
            }
        }
        assertEquals(3, allocation.allocated(0, 2));
        assertEquals(2, allocation.allocated(1, 0));
        assertEquals(2, allocation.allocated(1, 1));
    }

    @Test
    void anOverlappingDinicWitnessCanBeRetargetedThroughResidualRouting() {
        long[] supply = { 3, 3, 2 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot == 0;
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 3, 1 }, matches));
        finish(allocation, 1);
        allocation.retarget(new long[] { 5, 3 });
        finish(allocation, 1);
        assertWitness(allocation, supply, new long[] { 5, 3 }, matches);
        assertEquals(3, allocation.allocated(1, 0));
        assertEquals(3, allocation.allocated(0, 1));
        assertEquals(2, allocation.allocated(0, 2));
    }

    @Test
    void aSatisfiedSmallerTargetDoesNotRepeatTheMatcherScan() {
        int[] comparisons = { 0 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> {
            comparisons[0]++;
            return true;
        };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 4, 4, 4 }, new long[] { 5, 4 }, matches));
        finish(allocation, 1);
        comparisons[0] = 0;
        allocation.retarget(new long[] { 2, 2 });
        finish(allocation, 1);
        assertTrue(comparisons[0] <= 4, "First seed import must inspect retained support rather than all six pairs");
        comparisons[0] = 0;
        allocation.retarget(new long[] { 1, 1 });
        finish(allocation, 1);
        assertEquals(0, comparisons[0]);
        assertWitness(allocation, new long[] { 4, 4, 4 }, new long[] { 1, 1 }, (row, slot) -> true);
    }

    @Test
    void retargetingRequiresACompleteStaticProofAndHidesOldResults() {
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 4, 4 }, new long[] { 2, 2 }, (row, slot) -> true));
        assertThrows(IllegalStateException.class, () -> allocation.retarget(new long[] { 1, 1 }));
        finish(allocation, 1);
        assertThrows(IllegalArgumentException.class, () -> allocation.retarget(new long[] { 1 }));
        assertTrue(allocation.complete());
        allocation.retarget(new long[] { 3, 3 });
        assertFalse(allocation.complete());
        assertEquals(0, allocation.advance(0));
        assertThrows(IllegalStateException.class, allocation::feasible);
        assertThrows(IllegalStateException.class, () -> allocation.allocated(0, 0));
        assertThrows(IllegalStateException.class, () -> allocation.retarget(new long[] { 2, 2 }));
        assertEquals(1, allocation.advance(1));
        assertFalse(allocation.complete());
        finish(allocation, 1);
        assertWitness(allocation, new long[] { 4, 4 }, new long[] { 3, 3 }, (row, slot) -> true);
    }

    @Test
    void canonicalSelectionExplicitlyRejectsRetargeting() {
        var allocation = ItemSolverTestResources.track(ItemCapacityAllocation.canonical(new long[] { 3 }, new long[] { 2 }, (row, slot) -> true));
        finish(allocation, 1);
        assertThrows(IllegalStateException.class, () -> allocation.retarget(new long[] { 1 }));
        assertTrue(allocation.complete());
        assertTrue(allocation.feasible());
        assertEquals(2, allocation.allocated(0, 0));
    }

    @Test
    void singlePositiveRowRetargetKeepsLinearWorkAndChecksPreviouslyUnvisitedGroups() {
        long[] supply = { 3, 5, 7, 11 };
        int[] comparisons = { 0 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> {
            comparisons[0]++;
            return slot == 0 || slot == 3;
        };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 1 }, matches));
        finish(allocation, 1);
        assertEquals(1, comparisons[0]);
        for (long target : new long[] { 5, 15, 11, 0, Long.MAX_VALUE, 4 }) {
            comparisons[0] = 0;
            allocation.retarget(new long[] { target });
            assertEquals(0, allocation.advance(0));
            assertEquals(0, comparisons[0]);
            int work = 0;
            while (!allocation.complete() && work < 100) {
                assertEquals(1, allocation.advance(1));
                work++;
            }
            assertTrue(allocation.complete(), "One-row continuation built work beyond the linear proof");
            assertEquals(target == 0 ? 0 : supply.length, comparisons[0]);
            assertEquals(target <= 14, allocation.feasible());
            if (allocation.feasible()) {
                assertWitness(allocation, supply, new long[] { target }, (row, slot) -> slot == 0 || slot == 3);
            }
        }
    }

    @Test
    void oneCompressedGroupRetargetRestoresCapacityAndChecksNewlyPositiveRows() {
        long[] supply = { 3, 4 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row != 2;
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(
                supply.clone(), new long[] { 1, 1, 0 }, matches, new Object[] { "same", "same" }));
        finish(allocation, 1);
        long[][] targets = { { 2, 4, 0 }, { 0, 7, 0 }, { 0, 0, 1 }, { 4, 3, 0 }, { 4, 4, 0 }, { 0, 0, 0 }, { 0, 1, 0 } };
        for (var target : targets) {
            allocation.retarget(target.clone());
            assertEquals(0, allocation.advance(0));
            finish(allocation, 1);
            boolean expected = target[2] == 0 && target[0] + target[1] <= 7;
            assertEquals(expected, allocation.feasible());
            if (expected) {
                assertWitness(allocation, supply, target, matches);
            }
        }
    }

    @Test
    void simpleRowChangesCanEnterTheResidualForestAndContinueAcrossSingleRowTargets() {
        long[] supply = { 3, 3 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot == 0;
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 1, 0 }, matches));
        finish(allocation, 1);
        long[][] targets = { { 0, 2 }, { 3, 3 }, { 4, 0 }, { 3, 3 }, { 7, 0 }, { 2, 3 }, { 0, 0 }, { 3, 3 } };
        for (var target : targets) {
            allocation.retarget(target.clone());
            finish(allocation, 1);
            boolean expected = target[1] <= 3 && target[0] + target[1] <= 6;
            assertEquals(expected, allocation.feasible());
            if (expected) {
                assertWitness(allocation, supply, target, matches);
            }
        }
    }

    @Test
    void singleRowRetargetPreservesLongCapacitySplitAcrossGroups() {
        long[] supply = { Long.MAX_VALUE - 1, 2 };
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(
                supply.clone(), new long[] { 1 }, (row, slot) -> true, new Object[] { "same", "same" }));
        finish(allocation, 1);
        for (long target : new long[] { Long.MAX_VALUE, 0, Long.MAX_VALUE - 1, Long.MAX_VALUE }) {
            allocation.retarget(new long[] { target });
            finish(allocation, 1);
            assertWitness(allocation, supply, new long[] { target }, (row, slot) -> true);
        }
    }

    @Test
    void longOverflowSplitGroupsCanBeRetargetedWithoutLosingPhysicalCapacity() {
        long[] supply = { Long.MAX_VALUE - 1, 2, Long.MAX_VALUE - 1 };
        Object[] equivalence = { "same", "same", "same" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> true;
        var allocation = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { Long.MAX_VALUE, Long.MAX_VALUE }, matches, equivalence));
        finish(allocation, 1);
        long[][] targets = { { Long.MAX_VALUE, 1 }, { 0, Long.MAX_VALUE }, { Long.MAX_VALUE, Long.MAX_VALUE } };
        for (var target : targets) {
            allocation.retarget(target.clone());
            finish(allocation, 1);
            assertWitness(allocation, supply, target, matches);
        }
    }

    @Test
    void failedNecessaryCapacityAndEmptyMatchProofsCanAcceptSmallerTargets() {
        var noMatch = ItemSolverTestResources.track(new ItemCapacityAllocation(new long[] { 2 }, new long[] { 1 }, (row, slot) -> false));
        finish(noMatch, 1);
        assertFalse(noMatch.feasible());
        noMatch.retarget(new long[] { 0 });
        finish(noMatch, 1);
        assertTrue(noMatch.feasible());
        assertEquals(0, noMatch.allocated(0, 0));
        long[] supply = { 4, 1 };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == slot;
        var deficient = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 3, 2 }, matches));
        finish(deficient, 1);
        assertFalse(deficient.feasible());
        deficient.retarget(new long[] { 3, 1 });
        finish(deficient, 1);
        assertWitness(deficient, supply, new long[] { 3, 1 }, matches);
    }

    @Test
    void compressedAndForcedImplicitHistoriesAgreeWithIndependentReferenceFlow() {
        var random = new Random(0x7a2eeL);
        for (int sample = 0; sample < 120; sample++) {
            int rows = 1 + random.nextInt(5);
            int slots = 1 + random.nextInt(6);
            int groups = 1 + random.nextInt(slots);
            var supply = new long[slots];
            var equivalence = new Object[slots];
            var slotGroups = new int[slots];
            var groupEdges = new boolean[rows][groups];
            var edges = new boolean[rows][slots];
            for (int slot = 0; slot < slots; slot++) {
                supply[slot] = random.nextInt(7);
                slotGroups[slot] = random.nextInt(groups);
                equivalence[slot] = Integer.valueOf(slotGroups[slot]);
            }
            for (int row = 0; row < rows; row++) {
                for (int group = 0; group < groups; group++) {
                    groupEdges[row][group] = random.nextBoolean();
                }
                for (int slot = 0; slot < slots; slot++) {
                    edges[row][slot] = groupEdges[row][slotGroups[slot]];
                }
            }
            ItemCapacityAllocation.Matches matches = (row, slot) -> edges[row][slot];
            long[] target = new long[rows];
            var normal = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), target.clone(), matches, equivalence));
            var implicit = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), target.clone(), matches, equivalence, 0));
            finish(normal, 1);
            finish(implicit, 1);
            for (int step = 0; step < 10; step++) {
                for (int row = 0; row < rows; row++) {
                    target[row] = step == 9 ? 0 : random.nextInt(12);
                }
                normal.retarget(target.clone());
                implicit.retarget(target.clone());
                finish(normal, 1 + step % 5);
                finish(implicit, 1 + step % 7);
                boolean expected = SparseItemCapacityWarmStartTest.referenceFlow(supply, target, edges);
                assertEquals(expected, normal.feasible(), "normal sample=" + sample + ", step=" + step);
                assertEquals(expected, implicit.feasible(), "implicit sample=" + sample + ", step=" + step);
                if (expected) {
                    assertWitness(normal, supply, target, matches);
                    assertWitness(implicit, supply, target, matches);
                }
            }
        }
    }

    @Test
    void identicalRetargetHistoriesRemainDeterministicAcrossBudgetSplits() {
        long[] supply = { 2, 2, 3, 4 };
        Object[] equivalence = { "shared", "shared", "other", "last" };
        ItemCapacityAllocation.Matches matches = (row, slot) -> row == 0 || slot < 2;
        var one = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 3, 2 }, matches, equivalence));
        var many = ItemSolverTestResources.track(new ItemCapacityAllocation(supply.clone(), new long[] { 3, 2 }, matches, equivalence));
        finish(one, 1);
        finish(many, 37);
        long[][] targets = { { 5, 3 }, { 2, 1 }, { 8, 4 }, { 4, 4 }, { 0, 0 }, { 7, 4 } };
        for (var target : targets) {
            one.retarget(target.clone());
            many.retarget(target.clone());
            finish(one, 1);
            finish(many, 37);
            assertEquals(one.feasible(), many.feasible());
            if (one.feasible()) {
                for (int row = 0; row < target.length; row++) {
                    for (int slot = 0; slot < supply.length; slot++) {
                        assertEquals(one.allocated(row, slot), many.allocated(row, slot));
                    }
                }
            }
        }
    }

    private static void finish(ItemCapacityAllocation allocation, int budget) {
        for (int work = 0; work < 100_000 && !allocation.complete(); work++) {
            int used = allocation.advance(budget);
            assertTrue(used > 0 && used <= budget);
        }
        assertTrue(allocation.complete(), "Retargeted physical allocation did not finish");
    }

    private static void assertWitness(ItemCapacityAllocation allocation, long[] supply, long[] target, ItemCapacityAllocation.Matches matches) {
        assertTrue(allocation.feasible());
        long[] consumed = new long[supply.length];
        for (int row = 0; row < target.length; row++) {
            long paid = 0;
            for (int slot = 0; slot < supply.length; slot++) {
                long count = allocation.allocated(row, slot);
                assertTrue(count >= 0);
                if (count > 0) {
                    assertTrue(matches.test(row, slot));
                }
                paid = Math.addExact(paid, count);
                consumed[slot] = Math.addExact(consumed[slot], count);
                assertTrue(consumed[slot] <= supply[slot]);
            }
            assertEquals(target[row], paid);
        }
    }
}
