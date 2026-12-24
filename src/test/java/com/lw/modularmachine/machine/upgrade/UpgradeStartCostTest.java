package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeStartCost;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UpgradeStartCostTest {

    @Test
    void noCostAndEachSinglePaymentKindAreExplicit() {
        assertFalse(new UpgradeStartCost(0, 0).present());
        assertTrue(new UpgradeStartCost(1, 0).present());
        assertTrue(new UpgradeStartCost(0, 1).present());
    }

    @Test
    void combinedCostsCannotWrapToAFreePayment() {
        var total = new UpgradeStartCost.Total(Integer.MAX_VALUE, Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> total.plus(new UpgradeStartCost(1, 0)));
        assertThrows(ArithmeticException.class, () -> total.plus(new UpgradeStartCost(0, 1)));
    }

    @Test
    void rejectsConflictingAndNegativePaymentKinds() {
        for (int[] values : new int[][] { { -1, 0 }, { 0, -1 }, { 1, 1 }, { Integer.MAX_VALUE, 1 } }) {
            assertThrows(IllegalArgumentException.class, () -> new UpgradeStartCost(values[0], values[1]));
        }
    }
}
