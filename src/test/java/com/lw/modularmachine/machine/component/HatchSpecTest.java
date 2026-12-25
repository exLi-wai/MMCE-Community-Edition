package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.machine.network.NetworkHatchSnapshot;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HatchSpecTest {

    @Test
    void networkLayoutsMatchTheMenuAndRejectTheOppositeDirection() {
        for (var kind : HatchKind.values()) {
            if (kind == HatchKind.ENERGY_INPUT || kind == HatchKind.ENERGY_OUTPUT) {
                assertThrows(IllegalArgumentException.class, () -> HatchSpec.network(kind));
                continue;
            }

            var spec = HatchSpec.network(kind);
            int expected = kind.isInput() ? 9 : 36;
            assertEquals(expected, spec.rows());
            assertEquals(expected, spec.tier().capacity());
            var rows = Collections.nCopies(spec.rows(), new NetworkHatchSnapshot.Row(null, 0, null, 0));
            var snapshot = new NetworkHatchSnapshot(kind.resource(), kind.isInput(), 0, false, true, rows);
            assertEquals(expected, snapshot.rows().size());
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new NetworkHatchSnapshot(kind.resource(), !kind.isInput(), 0, false, true, rows));
        }
    }

    @Test
    void nativeAndNetworkLimitsStayIndependent() {
        var ordinary = new HatchSpec(HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst(), false);
        var items = HatchSpec.network(HatchKind.ITEM_INPUT);
        assertEquals(64, ordinary.itemSlotLimit());
        assertEquals(1, ordinary.rows());
        assertEquals(9, items.itemSlots());
        assertEquals(Integer.MAX_VALUE, items.itemSlotLimit());
        assertEquals(0, items.fluidCapacity());
        assertEquals(Integer.MAX_VALUE, HatchSpec.network(HatchKind.FLUID_OUTPUT).fluidCapacity());
        assertEquals(Integer.MAX_VALUE, HatchSpec.network(HatchKind.CHEMICAL_INPUT).chemicalCapacity());
    }
}
