package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.port.ExternalPortSpec;
import com.lw.modularmachine.api.port.PortChannelDeclaration;
import com.lw.modularmachine.api.port.PortDirection;
import com.lw.modularmachine.block.mmcece.MachinePortBlock;
import com.lw.modularmachine.machine.component.PortKind;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExternalPortRegistrationTest {

    private static final String NAMESPACE = "mmcece_testaddon";

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NAMESPACE, path);
    }

    private static PortChannelDeclaration channel(String id, ResourceType resource, PortDirection direction, String tier) {
        return PortChannelDeclaration.preset(id, resource, direction, tier);
    }

    private static ExternalPortRegistrationRegistry registryWithHolder(DeferredBlock<MachinePortBlock> holder) {
        return new ExternalPortRegistrationRegistry((blocks, spec) -> holder);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static DeferredBlock<MachinePortBlock> holder(ResourceLocation id) {
        var holder = mock(DeferredBlock.class);
        when(holder.getId()).thenReturn(id);

        return holder;
    }

    @Test
    void publicDeclarationsTranslateAllEightChannelKindsWithoutChangingSinglePortKinds() {
        var channels = List.of(
                channel("item_in", ResourceType.ITEM, PortDirection.INPUT, "small"),
                channel("item_out", ResourceType.ITEM, PortDirection.OUTPUT, "normal"),
                channel("fluid_in", ResourceType.FLUID, PortDirection.INPUT, "tiny"),
                channel("fluid_out", ResourceType.FLUID, PortDirection.OUTPUT, "normal"),
                channel("energy_in", ResourceType.ENERGY, PortDirection.INPUT, "tiny"),
                channel("energy_out", ResourceType.ENERGY, PortDirection.OUTPUT, "normal"),
                channel("chemical_in", ResourceType.CHEMICAL, PortDirection.INPUT, "small"),
                channel("chemical_out", ResourceType.CHEMICAL, PortDirection.OUTPUT, "normal"));
        var spec = new ExternalPortSpec(id("all_channels"), channels);
        var definition = ExternalPortRegistrationRegistry.translate(spec);

        assertEquals(
                List.of(
                        PortKind.ITEM_INPUT,
                        PortKind.ITEM_OUTPUT,
                        PortKind.FLUID_INPUT,
                        PortKind.FLUID_OUTPUT,
                        PortKind.ENERGY_INPUT,
                        PortKind.ENERGY_OUTPUT,
                        PortKind.CHEMICAL_INPUT,
                        PortKind.CHEMICAL_OUTPUT),
                definition.channels().stream().map(value -> value.spec().kind()).toList());
        assertEquals(8, PortKind.values().length);
        assertEquals("mmcece_item_in", definition.channels().getFirst().storageKey());
        assertEquals("mmcece_chemical_out", definition.channels().getLast().storageKey());
    }

    @Test
    void declarationRejectsEmptyDuplicateAndOverlongValuesBeforeRegistration() {
        assertThrows(NullPointerException.class, () -> new ExternalPortSpec(null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ExternalPortSpec(id("empty"), List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalPortSpec(
                        id("duplicate"),
                        List.of(
                                channel("same", ResourceType.ITEM, PortDirection.INPUT, "tiny"),
                                channel("same", ResourceType.FLUID, PortDirection.INPUT, "tiny"))));
        String overlong = "a".repeat(59);
        var tooLong = channel(overlong, ResourceType.FLUID, PortDirection.INPUT, "tiny");
        var nameFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalPortSpec(id("long_module"), List.of(tooLong)));
        assertTrue(nameFailure.getMessage().contains("gauge_" + overlong));
        assertThrows(
                IllegalArgumentException.class,
                () -> PortChannelDeclaration.custom("x", ResourceType.ITEM, PortDirection.INPUT, "slots", 1025, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> PortChannelDeclaration.custom("x", ResourceType.ENERGY, PortDirection.INPUT, "bad", 0, 0));
    }

    @Test
    void declarationRejectsModuleAndContainerSlotUpperBounds() {
        var tooManyModules = new ArrayList<PortChannelDeclaration>();
        for (int index = 0; index < 22; index++) {
            tooManyModules.add(channel("fluid_" + index, ResourceType.FLUID, PortDirection.INPUT, "tiny"));
        }
        var moduleFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalPortSpec(id("too_many_modules"), tooManyModules));
        assertTrue(moduleFailure.getMessage().contains("66 modules"));

        var tooManySlots = new ArrayList<PortChannelDeclaration>();
        for (int index = 0; index < 32; index++) {
            tooManySlots.add(PortChannelDeclaration.custom(
                    "item_" + index,
                    ResourceType.ITEM,
                    PortDirection.OUTPUT,
                    "slotsmax",
                    1024,
                    0));
        }
        var slotFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalPortSpec(id("too_many_slots"), tooManySlots));
        assertTrue(slotFailure.getMessage().contains("32768 item slots"));

        var tooManySegments = new ArrayList<PortChannelDeclaration>();
        for (int index = 0; index < 127; index++) {
            tooManySegments.add(channel("item_" + index, ResourceType.ITEM, PortDirection.OUTPUT, "tiny"));
        }
        var segmentFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalPortSpec(id("too_many_segments"), tooManySegments));
        assertTrue(segmentFailure.getMessage().contains("129 SlotPlan segments"));
    }

    @Test
    void registryRejectsDuplicateIdsAndRegistrationsAfterFreeze() {
        var registry = registryWithHolder(holder(id("duplicate")));
        var blocks = DeferredRegister.createBlocks(NAMESPACE);
        var spec = new ExternalPortSpec(
                id("duplicate"),
                List.of(channel("items", ResourceType.ITEM, PortDirection.INPUT, "small")));
        var holder = registry.add(blocks, spec);
        assertEquals(id("duplicate"), holder.getId());
        assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, spec));
        assertEquals(1, registry.freezeContributions().size());
        var lateFailure = assertThrows(IllegalStateException.class, () -> registry.add(
                blocks,
                new ExternalPortSpec(id("late"), List.of(channel("items", ResourceType.ITEM, PortDirection.INPUT, "small")))));
        assertTrue(lateFailure.getMessage().contains("PORT_ENTITY"));
    }

    @Test
    void registryRejectsMismatchedNamespacesAndKeepsContributionSnapshotsImmutable() {
        var registry = registryWithHolder(holder(id("first")));
        var blocks = DeferredRegister.createBlocks(NAMESPACE);
        var wrongNamespace = new ExternalPortSpec(
                ResourceLocation.fromNamespaceAndPath("other_addon", "wrong"),
                List.of(channel("items", ResourceType.ITEM, PortDirection.INPUT, "small")));
        assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, wrongNamespace));

        registry.add(
                blocks,
                new ExternalPortSpec(
                        id("first"),
                        List.of(channel("items", ResourceType.ITEM, PortDirection.INPUT, "small"))));
        var frozen = registry.freezeContributions();
        assertFalse(frozen.isEmpty());
        assertThrows(UnsupportedOperationException.class, frozen::clear);
    }

    @Test
    void registryRejectsIdsAlreadyDeclaredDirectlyOnTheAddonRegister() {
        var registry = registryWithHolder(holder(id("taken")));
        var blocks = mock(DeferredRegister.Blocks.class);
        var existing = holder(id("taken"));
        when(blocks.getNamespace()).thenReturn(NAMESPACE);
        when(blocks.getEntries()).thenReturn(List.of(existing));
        var spec = new ExternalPortSpec(
                id("taken"),
                List.of(channel("items", ResourceType.ITEM, PortDirection.INPUT, "small")));

        var failure = assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, spec));
        assertTrue(failure.getMessage().contains("already declared"));
    }
}
