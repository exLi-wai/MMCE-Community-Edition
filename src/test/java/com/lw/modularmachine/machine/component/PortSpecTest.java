package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.machine.network.NetworkPortSnapshot;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PortSpecTest {

    @Test
    void networkLayoutsMatchTheMenuAndRejectTheOppositeDirection() {
        for (var kind : PortKind.values()) {
            if (kind == PortKind.ENERGY_INPUT || kind == PortKind.ENERGY_OUTPUT) {
                assertThrows(IllegalArgumentException.class, () -> PortSpec.network(kind));
                continue;
            }

            var spec = PortSpec.network(kind);
            int expected = kind.isInput() ? 9 : 36;
            assertEquals(expected, spec.rows());
            assertEquals(expected, spec.tier().capacity());
            var rows = Collections.nCopies(spec.rows(), new NetworkPortSnapshot.Row(null, 0, null, 0));
            var snapshot = new NetworkPortSnapshot(kind.resource(), kind.isInput(), 0, false, true, rows);
            assertEquals(expected, snapshot.rows().size());
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new NetworkPortSnapshot(kind.resource(), !kind.isInput(), 0, false, true, rows));
        }
    }

    @Test
    void nativeAndNetworkLimitsStayIndependent() {
        var ordinary = new PortSpec(PortKind.ITEM_INPUT, HatchTier.ITEMS.getFirst(), false);
        var items = PortSpec.network(PortKind.ITEM_INPUT);
        assertEquals(64, ordinary.itemSlotLimit());
        assertEquals(1, ordinary.rows());
        assertEquals(9, items.itemSlots());
        assertEquals(Integer.MAX_VALUE, items.itemSlotLimit());
        assertEquals(0, items.fluidCapacity());
        assertEquals(Integer.MAX_VALUE, PortSpec.network(PortKind.FLUID_OUTPUT).fluidCapacity());
        assertEquals(Integer.MAX_VALUE, PortSpec.network(PortKind.CHEMICAL_INPUT).chemicalCapacity());
    }
}
