package com.lw.modularmachine.machine.recipe.allocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PatternItemCapacityAllocationTest {

    @AfterEach
    void closeOwnedSolvers() {
        ItemSolverTestResources.closeAll();
    }

    @Test
    void receiptKeysMustBeSpentEvenWhenOrdinarySupplyComesFirst() {
        var allocation = solve(new long[] { 8, 2, 2 }, new long[] { 4 }, new long[] { 0, 2, 2 }, (row, supply) -> true, false);
        assertTrue(allocation.feasible());
        assertEquals(0, allocation.allocated(0, 0));
        assertEquals(2, allocation.allocated(0, 1));
        assertEquals(2, allocation.allocated(0, 2));
    }

    @Test
    void receiptLowerBoundsCanRerouteAnEarlierFlexibleRow() {
        for (boolean canonical : new boolean[] { false, true }) {
            var allocation = solve(new long[] { 2, 2, 7 }, new long[] { 2, 2 }, new long[] { 2, 0, 0 },
                    (row, supply) -> row == 0 && supply != 2 || row == 1 && supply == 0, canonical);
            assertTrue(allocation.feasible());
            assertEquals(2, allocation.allocated(0, 1));
            assertEquals(2, allocation.allocated(1, 0));
        }
    }

    @Test
    void ordinaryExcessCannotHideAnUnusableOrMissingReceiptKey() {
        assertFalse(solve(new long[] { 2, 20 }, new long[] { 2 }, new long[] { 2, 0 },
                (row, supply) -> supply == 1, false).feasible());
        assertFalse(solve(new long[] { 1, 20 }, new long[] { 2 }, new long[] { 2, 0 },
                (row, supply) -> true, false).feasible());
    }

    @Test
    void surplusTotalsAboveLongRangeRemainDetachedAndBudgeted() {
        var allocation = solve(new long[] { Long.MAX_VALUE, Long.MAX_VALUE, 1 }, new long[] { 1 }, new long[] { 0, 0, 1 },
                (row, supply) -> true, false);
        assertTrue(allocation.feasible());
        assertEquals(0, allocation.allocated(0, 0));
        assertEquals(0, allocation.allocated(0, 1));
        assertEquals(1, allocation.allocated(0, 2));
        assertThrows(IllegalStateException.class, () -> allocation.allocated(1, 0));
    }

    private static PatternItemCapacityAllocation solve(long[] supplies, long[] demands, long[] receipts, ItemCapacityAllocation.Matches matches, boolean canonical) {
        var allocation = ItemSolverTestResources.track(new PatternItemCapacityAllocation(supplies, demands, receipts, matches, null, canonical));
        assertEquals(0, allocation.advance(0));
        int visits = 0;
        while (!allocation.complete()) {
            assertTrue(++visits < 20_000, "The bounded proof must finish");
            assertEquals(1, allocation.advance(1));
        }

        return allocation;
    }
}
