package com.lw.modularmachine.registry;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.ExternalHatchSpec;
import com.lw.modularmachine.api.hatch.HatchChannelDeclaration;
import com.lw.modularmachine.api.hatch.HatchDirection;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.block.mmcece.MachineHatchBlock;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.HatchSpec;
import com.lw.modularmachine.menu.hatch.HatchModuleLayout;

import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ExternalHatchRegistrationTest {

    private static final String NAMESPACE = "mmcece_testaddon";

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(NAMESPACE, path);
    }

    private static HatchChannelDeclaration channel(String id, ResourceType resource, HatchDirection direction, String tier) {
        return HatchChannelDeclaration.preset(id, resource, direction, tier);
    }

    private static ExternalHatchRegistrationRegistry registryWithHolder(DeferredBlock<MachineHatchBlock> holder) {
        return new ExternalHatchRegistrationRegistry((blocks, spec) -> holder);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static DeferredBlock<MachineHatchBlock> holder(ResourceLocation id) {
        var holder = mock(DeferredBlock.class);
        when(holder.getId()).thenReturn(id);

        return holder;
    }

    @Test
    void tierNameLimitAppliesOnlyToAnOrdinarySingleResourceChannel() {
        var longName = "a".repeat(33);
        var items = HatchChannelDeclaration.custom("items", ResourceType.ITEM, HatchDirection.INPUT, longName, 1, 0);
        var singleItem = ExternalHatchRegistrationRegistry.translate(new ExternalHatchSpec(id("items"), List.of(items)));
        assertEquals(longName, singleItem.singleChannel().spec().tier().name());
        for (var resource : List.of(ResourceType.FLUID, ResourceType.ENERGY, ResourceType.CHEMICAL)) {
            long transfer = resource == ResourceType.ENERGY ? 100 : 0;
            var tank = HatchChannelDeclaration.custom("tank", resource, HatchDirection.OUTPUT, longName, 1000, transfer);
            var combined = ExternalHatchSpec.builder(id("combined")).channel(tank).channel(items).build();
            var definition = ExternalHatchRegistrationRegistry.translate(combined);
            assertEquals(longName, definition.channels().getFirst().spec().tier().name());
            assertThrows(IllegalArgumentException.class, () -> new ExternalHatchSpec(id("single"), List.of(tank)));
            assertThrows(IllegalArgumentException.class, () -> HatchDefinition.single("single", HatchSpec.ordinary(tank)));
            for (String name : List.of("_", "a".repeat(31) + "_")) {
                var valid = HatchChannelDeclaration.custom("tank", resource, HatchDirection.INPUT, name, 1000, transfer);
                var translated = ExternalHatchRegistrationRegistry.translate(new ExternalHatchSpec(id("valid"), List.of(valid)));
                assertEquals(name, translated.singleChannel().spec().tier().name());
            }
        }
        var network = new HatchSpec(HatchKind.FLUID_INPUT, new HatchTier(longName, 10, 0), true);
        assertEquals(network, HatchDefinition.single("network", network).singleChannel().spec());
        for (String invalid : List.of("", "a0", "A", "a-b", " ")) {
            assertThrows(IllegalArgumentException.class, () -> HatchChannelDeclaration.custom(
                    "tank", ResourceType.FLUID, HatchDirection.INPUT, invalid, 1000, 0));
            assertThrows(IllegalArgumentException.class, () -> new HatchTier(invalid, 1000, 0));
        }
    }

    @Test
    void externalModuleLimitMatchesActualMenuAtTheBoundary() {
        var channels = new ArrayList<HatchChannelDeclaration>();
        for (int i = 0; i < ExternalHatchSpec.MAX_MODULES / 2 - 1; i++) {
            channels.add(channel("coolant_" + i, ResourceType.FLUID, HatchDirection.INPUT, "normal"));
        }
        channels.add(channel("power", ResourceType.ENERGY, HatchDirection.INPUT, "ultimate"));
        var spec = new ExternalHatchSpec(id("exact_limit"), channels);
        var definition = ExternalHatchRegistrationRegistry.translate(spec);
        assertEquals(ExternalHatchSpec.MAX_MODULES, HatchModuleLayout.of(definition).descriptors().size());
        assertEquals(2_097_152, channels.getLast().capacity());
        assertEquals(131_072, channels.getLast().transferLimit());
        channels.add(channel("extra", ResourceType.ITEM, HatchDirection.OUTPUT, "tiny"));
        assertThrows(IllegalArgumentException.class, () -> new ExternalHatchSpec(id("over_limit"), channels));
    }

    @Test
    void publicDeclarationsTranslateAllEightChannelKindsWithoutChangingSingleHatchKinds() {
        var channels = List.of(
                channel("item_in", ResourceType.ITEM, HatchDirection.INPUT, "small"),
                channel("item_out", ResourceType.ITEM, HatchDirection.OUTPUT, "normal"),
                channel("fluid_in", ResourceType.FLUID, HatchDirection.INPUT, "tiny"),
                channel("fluid_out", ResourceType.FLUID, HatchDirection.OUTPUT, "normal"),
                channel("energy_in", ResourceType.ENERGY, HatchDirection.INPUT, "tiny"),
                channel("energy_out", ResourceType.ENERGY, HatchDirection.OUTPUT, "normal"),
                channel("chemical_in", ResourceType.CHEMICAL, HatchDirection.INPUT, "small"),
                channel("chemical_out", ResourceType.CHEMICAL, HatchDirection.OUTPUT, "normal"));
        var spec = new ExternalHatchSpec(id("all_channels"), channels);
        var definition = ExternalHatchRegistrationRegistry.translate(spec);

        assertEquals(
                List.of(
                        HatchKind.ITEM_INPUT,
                        HatchKind.ITEM_OUTPUT,
                        HatchKind.FLUID_INPUT,
                        HatchKind.FLUID_OUTPUT,
                        HatchKind.ENERGY_INPUT,
                        HatchKind.ENERGY_OUTPUT,
                        HatchKind.CHEMICAL_INPUT,
                        HatchKind.CHEMICAL_OUTPUT),
                definition.channels().stream().map(value -> value.spec().kind()).toList());
        assertEquals(8, HatchKind.values().length);
        assertEquals("mmcece_item_in", definition.channels().getFirst().storageKey());
        assertEquals("mmcece_chemical_out", definition.channels().getLast().storageKey());
    }

    @Test
    void uiTemplateDefaultsToNullForBothDeclarationStyles() {
        var items = channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small");
        var spec = new ExternalHatchSpec(id("plain"), List.of(items));
        var built = ExternalHatchSpec.builder(id("plain")).channel(items).build();

        assertNull(spec.uiTemplate());
        assertNull(built.uiTemplate());
        assertNull(ExternalHatchRegistrationRegistry.translate(spec).uiTemplate());
    }

    @Test
    void sharedUiTemplateSurvivesTranslationAndCanBeClearedForLaterDeclarations() {
        var template = ResourceLocation.fromNamespaceAndPath("shared_addon", "ports/items");
        var builder = ExternalHatchSpec.builder(id("custom"))
                .channel(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small"))
                .uiTemplate(template);
        var spec = builder.build();
        var cleared = builder.uiTemplate(null).build();

        assertEquals(template, spec.uiTemplate());
        assertEquals(template, ExternalHatchRegistrationRegistry.translate(spec).uiTemplate());
        assertNull(cleared.uiTemplate());
    }

    @Test
    void uiTemplateRequiresBothNamespaceAndPath() {
        var items = channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small");
        var missingNamespace = ResourceLocation.fromNamespaceAndPath("", "items");
        var missingPath = id("");

        assertThrows(IllegalArgumentException.class, () -> new ExternalHatchSpec(id("custom"), List.of(items), missingNamespace));
        assertThrows(IllegalArgumentException.class, () -> ExternalHatchSpec.builder(id("custom")).channel(items).uiTemplate(missingPath).build());
    }

    @Test
    void declarationRejectsEmptyDuplicateAndOverlongValuesBeforeRegistration() {
        assertThrows(NullPointerException.class, () -> new ExternalHatchSpec(null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new ExternalHatchSpec(id("empty"), List.of()));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalHatchSpec(
                        id("duplicate"),
                        List.of(
                                channel("same", ResourceType.ITEM, HatchDirection.INPUT, "tiny"),
                                channel("same", ResourceType.FLUID, HatchDirection.INPUT, "tiny"))));
        String overlong = "a".repeat(59);
        var tooLong = channel(overlong, ResourceType.FLUID, HatchDirection.INPUT, "tiny");
        var nameFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalHatchSpec(id("long_module"), List.of(tooLong)));
        assertTrue(nameFailure.getMessage().contains("gauge_" + overlong));
        assertThrows(
                IllegalArgumentException.class,
                () -> HatchChannelDeclaration.custom("x", ResourceType.ITEM, HatchDirection.INPUT, "slots", 1025, 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> HatchChannelDeclaration.custom("x", ResourceType.ENERGY, HatchDirection.INPUT, "bad", 0, 0));
    }

    @Test
    void declarationRejectsModuleAndContainerSlotUpperBounds() {
        var tooManyModules = new ArrayList<HatchChannelDeclaration>();
        for (int index = 0; index < ExternalHatchSpec.MAX_MODULES / 2; index++) {
            tooManyModules.add(channel("fluid_" + index, ResourceType.FLUID, HatchDirection.INPUT, "tiny"));
        }
        var moduleFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalHatchSpec(id("too_many_modules"), tooManyModules));
        assertTrue(moduleFailure.getMessage().contains((ExternalHatchSpec.MAX_MODULES + 1) + " modules"));

        var tooManySlots = new ArrayList<HatchChannelDeclaration>();
        for (int index = 0; index < 32; index++) {
            tooManySlots.add(HatchChannelDeclaration.custom(
                    "item_" + index,
                    ResourceType.ITEM,
                    HatchDirection.OUTPUT,
                    "slotsmax",
                    1024,
                    0));
        }
        var slotFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalHatchSpec(id("too_many_slots"), tooManySlots));
        assertTrue(slotFailure.getMessage().contains("32768 item slots"));

        var tooManySegments = new ArrayList<HatchChannelDeclaration>();
        for (int index = 0; index < 127; index++) {
            tooManySegments.add(channel("item_" + index, ResourceType.ITEM, HatchDirection.OUTPUT, "tiny"));
        }
        var segmentFailure = assertThrows(
                IllegalArgumentException.class,
                () -> new ExternalHatchSpec(id("too_many_segments"), tooManySegments));
        assertTrue(segmentFailure.getMessage().contains("129 SlotPlan segments"));
    }

    @Test
    void registryRejectsDuplicateIdsAndRegistrationsAfterFreeze() {
        var registry = registryWithHolder(holder(id("duplicate")));
        var blocks = DeferredRegister.createBlocks(NAMESPACE);
        var spec = new ExternalHatchSpec(
                id("duplicate"),
                List.of(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small")));
        var holder = registry.add(blocks, spec);
        assertEquals(id("duplicate"), holder.getId());
        assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, spec));
        assertEquals(1, registry.freezeContributions().size());
        var lateFailure = assertThrows(IllegalStateException.class, () -> registry.add(
                blocks,
                new ExternalHatchSpec(id("late"), List.of(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small")))));
        assertTrue(lateFailure.getMessage().contains("HATCH_FAMILY"));
    }

    @Test
    void registryRejectsMismatchedNamespacesAndKeepsContributionSnapshotsImmutable() {
        var registry = registryWithHolder(holder(id("first")));
        var blocks = DeferredRegister.createBlocks(NAMESPACE);
        var wrongNamespace = new ExternalHatchSpec(
                ResourceLocation.fromNamespaceAndPath("other_addon", "wrong"),
                List.of(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small")));
        assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, wrongNamespace));

        registry.add(
                blocks,
                new ExternalHatchSpec(
                        id("first"),
                        List.of(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small"))));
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
        var spec = new ExternalHatchSpec(
                id("taken"),
                List.of(channel("items", ResourceType.ITEM, HatchDirection.INPUT, "small")));

        var failure = assertThrows(IllegalArgumentException.class, () -> registry.add(blocks, spec));
        assertTrue(failure.getMessage().contains("already declared"));
    }
}
