package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchFeatures.Module;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.machine.network.NetworkHatchSnapshot;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchModuleLayout;
import com.lw.modularmachine.menu.module.ModuleDescriptor;
import com.lw.modularmachine.network.gui.MenuModulePayloads;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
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
                var modules = HatchModuleLayout.of(HatchDefinition.single(kind.path(), spec)).descriptors();
                assertEquals(!energy && !network, modules.stream().anyMatch(m -> m.instanceId().startsWith("io_")));
                assertEquals(!energy && kind.isInput(), modules.stream().anyMatch(m -> m.instanceId().equals("input_group")));
                assertEquals(kind.resource() != ResourceType.ITEM, modules.stream().anyMatch(m -> m.instanceId().startsWith("gauge_")));
            }
        }
    }

    @Test
    void groupMembersKeepTheirChannelAndOnlyHeadsOwnFacesInWireOrder() {
        var spec = new HatchSpec(HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst(), false);
        var member = new HatchChannelSpec("water_2", spec, "second", "water");
        var other = new HatchChannelSpec("cold_water", spec, "other");
        var head = new HatchChannelSpec("water", spec, "first");
        var definition = new HatchDefinition("tanks", List.of(member, other, head));
        var layout = HatchModuleLayout.of(definition);
        var gauge = ResourceLocation.parse("mmcece:port_gauge");
        var faces = ResourceLocation.parse("mmcece:auto_io");
        var expected = List.of(
                new ModuleDescriptor(gauge, "gauge_water_2", 0, 3),
                new ModuleDescriptor(gauge, "gauge_cold_water", 1, 3),
                new ModuleDescriptor(faces, "io_cold_water", 2, 1),
                new ModuleDescriptor(gauge, "gauge_water", 3, 3),
                new ModuleDescriptor(faces, "io_water", 4, 1),
                new ModuleDescriptor(ResourceLocation.parse("mmcece:input_group"), "input_group", 5, 2));
        assertEquals(expected, layout.descriptors());
        assertThrows(UnsupportedOperationException.class, () -> layout.entries().clear());
        assertThrows(UnsupportedOperationException.class, () -> layout.descriptors().clear());
        var first = assertInstanceOf(HatchModuleLayout.Channel.class, layout.entries().getFirst());
        assertSame(member, first.channel());
        assertSame(Module.GAUGE, first.module());
        var settings = assertInstanceOf(HatchModuleLayout.Channel.class, layout.entries().get(4));
        assertSame(head, settings.channel());
        assertSame(Module.AUTO_IO, settings.module());
        assertInstanceOf(HatchModuleLayout.InputGroup.class, layout.entries().getLast());
        var plan = HatchItemSlots.create(definition, Map.of()).plan();
        var session = new UUID(1, 2);
        var baseline = new MenuModulePayloads.MenuOpenData(3, session, 1, expected, plan);
        var actual = new MenuModulePayloads.MenuOpenData(3, session, 1, layout.descriptors(), plan);
        var oldBytes = new FriendlyByteBuf(Unpooled.buffer());
        var newBytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MenuModulePayloads.OPEN_CODEC.encode(oldBytes, baseline);
            MenuModulePayloads.OPEN_CODEC.encode(newBytes, actual);
            assertEquals(oldBytes, newBytes);
            assertEquals(baseline, MenuModulePayloads.OPEN_CODEC.decode(newBytes));
        } finally {
            oldBytes.release();
            newBytes.release();
        }

        var energy = new HatchSpec(HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst(), false);
        var power = new HatchDefinition("power", List.of(
                new HatchChannelSpec("in_a", energy, "a"), new HatchChannelSpec("in_b", energy, "b")));
        assertEquals(List.of(new ModuleDescriptor(gauge, "gauge_in_a", 0, 3), new ModuleDescriptor(gauge, "gauge_in_b", 1, 3)),
                HatchModuleLayout.of(power).descriptors());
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
