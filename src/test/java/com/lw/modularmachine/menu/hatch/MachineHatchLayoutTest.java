package com.lw.modularmachine.menu.hatch;

import com.lw.modularmachine.menu.module.SlotPlan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class MachineHatchLayoutTest {

    @Test
    void sevenOriginalAtlasesKeepAllPhysicalSlotCoordinatesAndTransferDirections() {
        check("tiny", 1, 1, 81, 30);
        check("small", 4, 2, 70, 18);
        check("normal", 6, 3, 61, 18);
        check("reinforced", 9, 3, 61, 13);
        check("big", 12, 4, 52, 18);
        check("huge", 16, 4, 53, 8);
        check("ludicrous", 32, 8, 17, 8);
    }

    private static void check(String tier, int slots, int columns, int x, int y) {
        var plan = SlotPlan.itemHatch(slots, slots, true);
        for (int i = 0; i < slots; i++) {
            assertArrayEquals(new int[] { x + 18 * (i % columns), y + 18 * (i / columns) }, MachineHatchMenu.itemPosition(tier, i), tier);
            assertEquals(new SlotPlan.Route(slots, slots + 36, true), plan.segment(i).quickMove());
        }
        for (int i = slots; i < slots + 36; i++) {
            assertEquals(new SlotPlan.Route(0, slots, false), plan.segment(i).quickMove());
        }
    }
}
