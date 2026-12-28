package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.machine.network.NetworkHatchSnapshot;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;

import org.junit.jupiter.api.Test;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HatchSpecTest {

    @Test
    void moduleDeclarationsFollowEachChannelIncludingNetworkAndFixedEnergyFaces() {
        for (var kind : HatchKind.values()) {
            boolean energy = kind.resource() == ResourceType.ENERGY;
            for (boolean network : new boolean[] { false, true }) {
                if (network && energy) {
                    continue;
                }
                var spec = network ? HatchSpec.network(kind) : new HatchSpec(kind, HatchTier.forResource(kind.resource()).getFirst(), false);
                assertEquals(!network && kind.resource() != ResourceType.CHEMICAL, spec.supportsComparator());
                assertEquals(!network && (kind.resource() == ResourceType.FLUID || kind.resource() == ResourceType.CHEMICAL), spec.supportsContainer());
                var modules = HatchMenuModules.descriptors(HatchDefinition.single(kind.path(), spec));
                assertEquals(!energy && !network, modules.stream().anyMatch(m -> m.instanceId().startsWith("io_")));
                assertEquals(!energy && kind.isInput(), modules.stream().anyMatch(m -> m.instanceId().equals("input_group")));
                assertEquals(kind.resource() != ResourceType.ITEM, modules.stream().anyMatch(m -> m.instanceId().startsWith("gauge_")));
            }
        }
    }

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
