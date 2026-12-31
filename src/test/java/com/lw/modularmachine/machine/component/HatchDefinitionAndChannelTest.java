package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.items.SlotItemHandler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HatchDefinitionAndChannelTest {

    private static final HatchSpec ITEMS = new HatchSpec(HatchKind.ITEM_INPUT, HatchTier.ITEMS.getFirst(), false);
    private static final HatchBuilder INPUT = HatchBuilder.create("dual_input_hatch").channel("items", ITEMS);
    private static final HatchDefinition DUAL = INPUT.channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.get(2)).build();
    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @Test
    void automaticIdsPreserveTheQuadInputDefinition() {
        var base = HatchBuilder.create("quad_input_hatch");
        var explicit = base.fluidInput("fluid", 100000, 100).itemInput("items", 64)
                .chemicalInput("chemical", 100000, 100).energyInput("energy", 1000000, 100).build();
        var automatic = base.fluidInput(100000, 100).itemInput(64)
                .chemicalInput(100000, 100).energyInput(1000000, 100).build();
        assertEquals(explicit, automatic);
    }

    @Test
    void automaticIdsSeparateOutputsEvenWhenDeclaredFirst() {
        var definition = HatchBuilder.create("mixed")
                .itemOutput(16, 2).fluidOutput(HatchTier.FLUIDS.getFirst())
                .chemicalOutput(4000L).energyOutput(8000L, 100L)
                .itemInput(ITEMS.tier()).fluidInput(1000L)
                .chemicalInput(HatchTier.CHEMICALS.getFirst()).energyInput(2000L)
                .build();
        assertEquals(List.of("items_output", "fluid_output", "chemical_output", "energy_output",
                "items", "fluid", "chemical", "energy"), definition.channels().stream().map(HatchChannelSpec::id).toList());
    }

    @Test
    void automaticIdsSkipOccupiedGroupMembersAndStayLocalToEachBranch() {
        var base = HatchBuilder.create("branches").channel(ITEMS).itemInput("fluid_2", 1);
        var branch = base.itemInput(4).fluidInput(1000, 2).fluidInput(2000).build();
        assertEquals(List.of("items", "fluid_2", "items_2", "fluid_3", "fluid_3_2", "fluid"),
                branch.channels().stream().map(HatchChannelSpec::id).toList());
        assertEquals(2, branch.displayGroups().get("fluid_3").size());
        assertEquals(base.itemInput("items_2", 4).build(), base.itemInput(4).build());
        assertThrows(IllegalArgumentException.class, () -> base.itemInput("items", 4).build());
        assertThrows(IllegalArgumentException.class, () -> base.fluidInput(1000, Integer.MAX_VALUE));
    }

    @Test
    void numericInputsAndOutputsKeepIndependentLimitsAndStorage() {
        var definition = HatchBuilder.create("numeric")
                .itemInput("items", 16, 9).itemOutput("exports", 5)
                .fluidInput("water", 32000, 2).fluidOutput("spent", 8000)
                .chemicalInput("gas", 5000000000L).chemicalOutput("waste", 64000L, 2)
                .energyInput("power", 1000000L, 8192L).energyOutput("send", 4000L)
                .build();
        var host = new MultiHost(definition);
        attach(host);
        assertEquals(9, host.resources("items").inventory().getSlots());
        assertEquals(5, host.resources("exports").inventory().getSlots());
        assertEquals(64, host.resources("exports").inventory().getSlotLimit(0));
        assertEquals(16, host.resources("items").itemCapability().insertItem(0, new ItemStack(Items.STONE, 32), false).getCount());
        assertEquals(8000, host.resources("spent").spec().fluidCapacity());
        assertEquals(5000000000L, host.resources("gas").spec().chemicalCapacity());
        assertEquals(64000L, host.resources("waste_2").spec().chemicalCapacity());
        assertEquals(HatchKind.CHEMICAL_OUTPUT, host.resources("waste_2").kind());
        assertEquals(1000000L, host.resources("power").spec().energyCapacity());
        assertEquals(8192L, host.resources("power").spec().energyTransfer());
        assertEquals(4000L, host.resources("send").spec().energyTransfer());
        assertEquals(32000, host.resources("water").fluids().fill(new FluidStack(Fluids.WATER, 33000), FluidAction.EXECUTE));
        assertEquals(750, host.resources("water_2").fluids().fill(new FluidStack(Fluids.LAVA, 750), FluidAction.EXECUTE));
        var saved = host.saveWithoutMetadata(registries);
        var restored = new MultiHost(definition);
        restored.loadWithComponents(saved, registries);
        assertEquals(16, restored.resources("items").inventory().getStackInSlot(0).getCount());
        assertEquals(32000, restored.resources("water").fluidTank().getFluidAmount());
        assertEquals(Fluids.LAVA, restored.resources("water_2").fluidTank().getFluid().getFluid());
        assertEquals(saved, restored.saveWithoutMetadata(registries));
    }

    @Test
    void itemMenusRespectBothTheSlotLimitAndTheItemLimit() {
        var host = new MultiHost(HatchBuilder.create("limits").itemInput("items", 12, 2).build());
        var slot = new SlotItemHandler(host.resources().items().menuInventory(), 0, 0, 0);
        assertEquals(12, slot.getMaxStackSize(new ItemStack(Items.STONE)));
        assertEquals(1, slot.getMaxStackSize(new ItemStack(Items.DIAMOND_SWORD)));
        assertEquals(8, slot.safeInsert(new ItemStack(Items.STONE, 20)).getCount());
        assertEquals(12, slot.getItem().getCount());
    }

    @Test
    void displayGroupsAreExplicitAndCannotCrossResourceTypes() {
        var base = HatchBuilder.create("rows").chemicalOutput("gas", 10, 3).chemicalOutput("gas_4", 10);
        var groups = base.build().displayGroups();
        assertEquals(List.of("gas", "gas_4"), List.copyOf(groups.keySet()));
        assertEquals(List.of("gas", "gas_2", "gas_3"), groups.get("gas").stream().map(HatchChannelSpec::id).toList());
        assertEquals(1, groups.get("gas_4").size());
        var wrong = new HatchChannelSpec("other", ITEMS, "mmcece_other", "gas");
        assertThrows(IllegalArgumentException.class, () -> base.channel(wrong).build());
        var missing = new HatchChannelSpec("orphan", groups.get("gas").getFirst().spec(), "mmcece_orphan", "missing");
        assertThrows(IllegalArgumentException.class, () -> base.channel(missing).build());
    }

    @Test
    void energyDeclarationsRejectExtraSlotsAndExplicitGroupMembers() {
        var base = HatchBuilder.create("power");
        for (var kind : List.of(HatchKind.ENERGY_INPUT, HatchKind.ENERGY_OUTPUT)) {
            var spec = new HatchSpec(kind, HatchTier.ENERGY.getFirst(), false);
            assertEquals(base.channel("power", spec).build(), base.gaugeSlots("power", spec, 1).build());
            assertThrows(IllegalArgumentException.class, () -> base.gaugeSlots(spec, 100));
            assertThrows(IllegalArgumentException.class, () -> base.gaugeSlots("power", spec, 2));

            var head = new HatchChannelSpec("power", spec, "mmcece_power");
            var member = new HatchChannelSpec("power_2", spec, "mmcece_power_2", "power");
            assertThrows(IllegalArgumentException.class, () -> new HatchDefinition("power", List.of(head, member)));
        }
    }

    @Test
    void numericSlotsRejectBadLimitsAndCollidingIds() {
        var base = HatchBuilder.create("custom");
        assertThrows(IllegalArgumentException.class, () -> base.itemInput("in", 0));
        assertThrows(IllegalArgumentException.class, () -> base.itemInput("in", 65, 4));
        assertThrows(IllegalArgumentException.class, () -> base.itemOutput("out", 0, 4));
        assertThrows(IllegalArgumentException.class, () -> base.fluidInput("in", 1L + Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> base.chemicalOutput("out", 100, 0));
        assertThrows(IllegalArgumentException.class, () -> base.energyOutput("out", 100, -1));
        assertThrows(IllegalArgumentException.class, () -> base.fluidInput("in", 100, Integer.MAX_VALUE));
        assertEquals(510, base.fluidInput("in", 10, 510).build().channels().size());
        assertThrows(IllegalArgumentException.class, () -> base.fluidInput("in", 10, 511).build());
        assertEquals(511, base.chemicalOutput("out", 10, 511).build().channels().size());
        assertThrows(IllegalArgumentException.class, () -> base.chemicalOutput("out", 10, 512).build());
        assertThrows(IllegalArgumentException.class, () -> base.chemicalInput("gas", 10, 2).itemOutput("gas_2", 1).build());
        assertEquals(base.fluidOutput("out", 100).build(), base.fluidOutput("out", 100, 1).build());
        assertEquals(2, base.chemicalInput("gas", HatchTier.CHEMICALS.getFirst(), 2).build().channels().size());
    }

    @Test
    void builderBranchesKeepTheirOwnChannelsAndResolveKeysById() {
        var single = INPUT.build();
        assertTrue(single.hasSingleChannel());
        assertEquals("items", single.singleChannel().id());
        assertEquals("mmcece", single.singleChannel().storageKey());
        assertSame(ITEMS, single.channel("items").orElseThrow().spec());
        assertTrue(single.channel("fluids").isEmpty());
        assertFalse(DUAL.hasSingleChannel());
        assertThrows(IllegalStateException.class, DUAL::singleChannel);
        assertEquals(List.of("items", "fluids"), DUAL.channels().stream().map(HatchChannelSpec::id).toList());
        assertEquals("mmcece_items", DUAL.channel("items").orElseThrow().storageKey());
        assertEquals("mmcece_fluids", DUAL.channel("fluids").orElseThrow().storageKey());
        var source = new ArrayList<>(DUAL.channels());
        var copied = new HatchDefinition(DUAL.id(), source);
        source.clear();
        assertEquals(DUAL, copied);
        assertThrows(UnsupportedOperationException.class, copied.channels()::clear);
    }

    @Test
    void uiTemplateIsOptionalAndSurvivesImmutableBuilderBranches() {
        var templateId = ResourceLocation.fromNamespaceAndPath("shared_addon", "ui/ports");
        var templated = INPUT.uiTemplate(templateId).build();
        var branched = INPUT.channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst()).build();

        assertEquals(templateId, templated.uiTemplate());
        assertNull(INPUT.build().uiTemplate());
        assertNull(branched.uiTemplate());
        assertEquals(templateId, INPUT.uiTemplate(templateId).build().uiTemplate());
        assertNull(HatchDefinition.single("single", ITEMS).uiTemplate());
    }

    @Test
    void invalidDeclarationsCannotBypassDefinitionValidation() {
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("empty").build());
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("bad id"));
        assertThrows(IllegalArgumentException.class, () -> new HatchChannelSpec("bad id", ITEMS, "mmcece_bad"));
        assertThrows(IllegalArgumentException.class, () -> new HatchChannelSpec("items", ITEMS, " "));
        assertThrows(NullPointerException.class, () -> new HatchChannelSpec("items", null, "mmcece_items"));
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("duplicate")
                .channel("items", ITEMS, "first")
                .channel("items", HatchKind.ITEM_OUTPUT, ITEMS.tier(), "second")
                .build());
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("duplicate_storage")
                .channel("items", ITEMS)
                .channel("fluids", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst(), "mmcece_items")
                .build());
        assertThrows(IllegalArgumentException.class, () -> HatchBuilder.create("mixed")
                .channel("local", ITEMS)
                .channel("network", HatchSpec.network(HatchKind.FLUID_INPUT))
                .build());
    }

    @Test
    void channelKeysCannotOverwriteBlockEntityMetadataOrCasingTint() {
        for (var key : List.of("id", "x", "y", "z", "components", "machine_color")) {
            assertThrows(IllegalArgumentException.class, () -> new HatchChannelSpec("items", ITEMS, key));
        }
        var definition = HatchBuilder.create("custom_keys")
                .channel("id", ITEMS)
                .channel("x", HatchKind.ITEM_OUTPUT, ITEMS.tier(), "custom_export")
                .build();
        var host = new MultiHost(definition);
        var saved = host.saveWithFullMetadata(registries);
        assertTrue(saved.contains("id", Tag.TAG_STRING));
        assertTrue(saved.contains("x", Tag.TAG_INT));
        assertTrue(saved.contains("mmcece_id", Tag.TAG_COMPOUND));
        assertTrue(saved.contains("custom_export", Tag.TAG_COMPOUND));
        var restored = new MultiHost(definition);
        restored.loadWithComponents(saved, registries);
        assertEquals(saved, restored.saveWithFullMetadata(registries));
    }

    @Test
    void singleHatchesKeepTheirSpecAndOriginalHeaders() {
        assertEquals(8, HatchKind.values().length);
        for (var kind : HatchKind.values()) {
            var tier = HatchTier.forResource(kind.resource()).getFirst();
            var spec = new HatchSpec(kind, tier, false);
            var host = new SingleHost(spec);
            var hatch = host.resources();
            var single = HatchDefinition.single(kind.path(), spec).singleChannel();
            assertSame(spec, hatch.spec());
            assertSame(tier, hatch.tier());
            assertEquals(single.id(), hatch.id());
            assertEquals("mmcece", hatch.storage().nbtKey());
            assertEquals(kind.isInput() ? StorageAccess.INPUT : StorageAccess.OUTPUT, hatch.storage().access);
            var saved = host.saveWithoutMetadata(registries);
            assertEquals(Set.of("mmcece"), saved.getAllKeys());
            var data = saved.getCompound("mmcece");
            boolean energy = kind == HatchKind.ENERGY_INPUT || kind == HatchKind.ENERGY_OUTPUT;
            boolean item = kind == HatchKind.ITEM_INPUT || kind == HatchKind.ITEM_OUTPUT;
            assertEquals(energy ? 2 : 1, data.getInt("schema"));
            assertEquals(-1, data.getInt("input_group"));
            assertEquals(1, data.getInt("preferred_input_group"));
            assertEquals(!energy, data.contains("auto_io_faces"));
            assertEquals(item || energy ? 63 : 0, hatch.configuration().autoIoMask());
            assertEquals(saved, host.getUpdateTag(registries));
            host.loadWithComponents(saved, registries);
            assertTrue(hatch.schemaSupported());
            assertEquals(saved, host.saveWithoutMetadata(registries));
        }
    }

    @Test
    void fractionalEnergyStillRequiresSchemaTwoAndSurvivesAnUnsupportedLoad() {
        var host = new SingleHost(new HatchSpec(HatchKind.ENERGY_OUTPUT, HatchTier.ENERGY.getFirst(), false));
        var saved = host.saveWithoutMetadata(registries);
        var data = saved.getCompound("mmcece");
        data.putLong("energy", 1024);
        var fraction = new CompoundTag();
        fraction.putString("numerator", "1");
        fraction.putString("denominator", "2");
        data.put("energy_fraction", fraction);
        host.loadWithComponents(saved, registries);
        assertEquals(1024, host.resources().energy().committedAmount());
        assertEquals(8, host.resources().comparatorSignal());
        assertEquals(saved, host.saveWithoutMetadata(registries));

        data.putInt("schema", 1);
        host.loadWithComponents(saved, registries);
        assertFalse(host.resources().schemaSupported());
        assertEquals(0, host.resources().comparatorSignal());
        assertEquals(saved, host.saveWithoutMetadata(registries));
    }

    @Test
    void networkRowsStayBehindOneChannelAndOnlyTheFirstTankIsInTheBaseTag() {
        var access = new ResourceHatchComponent.NetworkAccess(
                () -> true,
                () -> {},
                index -> new FluidStack(Fluids.WATER, index),
                index -> ChemicalStackData.EMPTY);
        for (var kind : List.of(HatchKind.FLUID_INPUT, HatchKind.FLUID_OUTPUT)) {
            var spec = HatchSpec.network(kind);
            assertThrows(IllegalArgumentException.class, () -> new SingleHost(spec));
            var host = new SingleHost(spec, access);
            var hatch = host.resources();
            assertEquals(List.of(hatch), host.hatchChannels());
            assertThrows(IllegalStateException.class, hatch::autoTransfer);
            var saved = host.saveWithoutMetadata(registries);
            var data = saved.getCompound("mmcece");
            assertTrue(data.contains("fluid", Tag.TAG_COMPOUND));
            assertFalse(data.contains("auto_io_faces"));
            host.loadWithComponents(saved, registries);
            assertTrue(hatch.schemaSupported());
            assertEquals(kind.isInput() ? 9 : 36, hatch.fluids().count());
            assertTrue(hatch.fluidTank().isEmpty());
            assertEquals(1, hatch.fluidTank(1).getFluidAmount());
            assertEquals(saved, host.saveWithoutMetadata(registries));
        }
    }

    @Test
    void legacyItemDataRoundTripsAndMissingHeaderRestoresDefaults() {
        var host = new SingleHost(ITEMS);
        var saved = new CompoundTag();
        saved.put("mmcece", itemData(32));
        host.loadWithComponents(saved, registries);
        var hatch = host.resources();
        assertTrue(hatch.inventory().getStackInSlot(0).is(Items.DIAMOND));
        assertEquals(8, hatch.comparatorSignal());
        assertEquals(2, host.inputGroup().number());
        assertEquals(5, hatch.configuration().autoIoMask());
        assertEquals(saved, host.saveWithoutMetadata(registries));

        saved.put("mmcece", new CompoundTag());
        host.loadWithComponents(saved, registries);
        assertEquals(0, hatch.configuration().autoIoMask());
        host.loadWithComponents(new CompoundTag(), registries);
        assertEquals(63, hatch.configuration().autoIoMask());
        assertEquals(-1, host.inputGroup().number());
        assertEquals(0, hatch.comparatorSignal());
    }

    @Test
    void independentItemInputAndOutputRetainTheirOwnStacksAndPermissions() {
        var definition = HatchBuilder.create("item_io")
                .channel("in", ITEMS)
                .channel("out", HatchKind.ITEM_OUTPUT, ITEMS.tier(), "mmcece_export")
                .build();
        var host = new MultiHost(definition);
        var input = host.resources();
        var output = host.hatchChannel("out").orElseThrow().resources();
        assertEquals(StorageAccess.INPUT, input.storage().access);
        assertEquals(StorageAccess.OUTPUT, output.storage().access);
        assertFalse(output.spec().supportsInputGroup());
        assertNotSame(input.storage(), output.storage());
        assertNotSame(input.autoTransfer(), output.autoTransfer());
        input.items().menuInventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 4));
        output.items().menuInventory().setStackInSlot(0, new ItemStack(Items.DIRT, 7));
        var saved = host.saveWithoutMetadata(registries);
        assertTrue(saved.contains("mmcece_export"));
        var restored = new MultiHost(definition);
        restored.loadWithComponents(saved, registries);
        assertEquals(4, restored.resources().inventory().getStackInSlot(0).getCount());
        assertEquals(7, restored.hatchChannel("out").orElseThrow().resources().inventory().getStackInSlot(0).getCount());
        assertEquals(saved, restored.saveWithoutMetadata(registries));
    }

    private static CompoundTag itemData(int count) {
        var items = new CompoundTag();
        items.putInt("schema", 1);
        items.putInt("auto_io_faces", 5);
        items.putInt("input_group", 2);
        items.putInt("preferred_input_group", 2);
        var slots = new ItemStackHandler(1);
        slots.setStackInSlot(0, new ItemStack(Items.DIAMOND, count));
        items.put("items", slots.serializeNBT(registries));

        return items;
    }

    private static void attach(MMBaseBlockEntity host) {
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(host);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(Blocks.CHEST.defaultBlockState());
        host.setLevel(level);
    }

    private static CompoundTag dualData() {
        var source = new MultiHost(DUAL);
        attach(source);
        assertTrue(source.resources("items").configuration().setAutoIoMask(5));
        assertTrue(source.inputGroup().configureInputGroup(2, 0));
        source.resources("items").inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 3));
        var fluids = source.resources("fluids");
        assertTrue(fluids.configuration().setAutoIoMask(10));
        assertEquals(250, fluids.fluids().fill(new FluidStack(Fluids.WATER, 250), FluidAction.EXECUTE));
        return source.saveWithoutMetadata(registries);
    }

    @Test
    void multiChannelLoadsPreserveOneGroupAndIndependentStoresAndFaces() {
        var host = new MultiHost(DUAL);
        var saved = dualData();
        host.loadWithComponents(saved, registries);
        var items = host.resources();
        var fluids = host.hatchChannel("fluids").orElseThrow().resources();
        assertNotSame(items.configuration(), fluids.configuration());
        assertEquals(3, items.inventory().getStackInSlot(0).getCount());
        assertEquals(250, fluids.fluidTank().getFluidAmount());
        assertEquals(2, HatchInputGroup.numberFor(items));
        assertEquals(2, HatchInputGroup.numberFor(fluids));
        assertEquals(5, items.configuration().autoIoMask());
        assertEquals(10, fluids.configuration().autoIoMask());
        assertEquals(4, fluids.comparatorSignal());
        assertEquals(Component.translatable("message.mmcece.fluid_port", 250, 1000), fluids.statusMessage());
        assertEquals(saved, host.saveWithoutMetadata(registries));

        var reversed = new MultiHost(new HatchDefinition(DUAL.id(), DUAL.channels().reversed()));
        reversed.loadWithComponents(host.saveWithoutMetadata(registries), registries);
        assertEquals(2, HatchInputGroup.numberFor(reversed.resources("fluids")));
        assertEquals(2, HatchInputGroup.numberFor(reversed.resources("items")));
        assertEquals(saved, reversed.saveWithoutMetadata(registries));
        saved.remove("mmcece_items");
        host.loadWithComponents(saved, registries);
        assertTrue(items.inventory().getStackInSlot(0).isEmpty());
        assertEquals(63, items.configuration().autoIoMask());
        assertEquals(saved.get("mmcece_fluids"), host.saveWithoutMetadata(registries).get("mmcece_fluids"));
    }

    @Test
    void groupIsSavedOnceAndCorruptOrObsoleteFieldsNeverBecomeSharedInputs() {
        var valid = dualData();
        var host = new MultiHost(DUAL);
        var root = valid.getCompound("mmcece:input_group");
        assertEquals(1, root.getInt("schema"));
        assertEquals(2, root.getInt("input_group"));
        assertEquals(2, root.getInt("preferred_input_group"));
        for (var channel : DUAL.channels()) {
            var data = valid.getCompound(channel.storageKey());
            assertFalse(data.contains("input_group"));
            assertFalse(data.contains("preferred_input_group"));
        }

        var wrongType = valid.copy();
        wrongType.getCompound("mmcece:input_group").putString("input_group", "2");
        var conflicting = valid.copy();
        conflicting.getCompound("mmcece:input_group").putInt("preferred_input_group", 3);
        var obsolete = valid.copy();
        obsolete.remove("mmcece:input_group");
        obsolete.getCompound("mmcece_items").putInt("input_group", 2);
        obsolete.getCompound("mmcece_fluids").putInt("input_group", 1);
        var missing = valid.copy();
        missing.remove("mmcece:input_group");
        for (var invalid : List.of(wrongType, conflicting, obsolete, missing)) {
            host.loadWithComponents(invalid, registries);
            assertFalse(host.resources("items").schemaSupported());
            assertFalse(host.resources("fluids").schemaSupported());
            assertEquals(invalid, host.saveWithoutMetadata(registries));
            host.loadWithComponents(valid, registries);
            assertEquals(2, host.inputGroup().number());
            assertEquals(valid, host.saveWithoutMetadata(registries));
        }

        var partial = missing.copy();
        partial.remove("mmcece_fluids");
        host.loadWithComponents(partial, registries);
        assertFalse(host.resources("items").schemaSupported());
        assertFalse(host.resources("fluids").schemaSupported());
        var preserved = host.saveWithoutMetadata(registries);
        assertEquals(partial.get("mmcece_items"), preserved.get("mmcece_items"));
        assertFalse(preserved.contains("mmcece:input_group"));

        host.loadWithComponents(new CompoundTag(), registries);
        assertTrue(host.resources("items").schemaSupported());
        assertTrue(host.resources("fluids").schemaSupported());
        assertEquals(-1, host.inputGroup().number());
    }

    @Test
    void invalidItemSchemaStaysOpaqueUntilAValidReloadAndDoesNotDisableFluid() {
        var host = new MultiHost(DUAL);
        var valid = dualData();
        for (Tag invalid : List.of(StringTag.valueOf("1"), LongTag.valueOf(1), IntTag.valueOf(-1), IntTag.valueOf(2))) {
            var saved = valid.copy();
            var items = saved.getCompound("mmcece_items");
            items.put("schema", invalid);
            items.putString("extra", "preserve");
            var original = saved.copy();
            host.loadWithComponents(saved, registries);
            assertFalse(host.resources("items").schemaSupported(), invalid.toString());
            assertEquals(0, host.resources("items").itemCapability().getSlots());
            assertTrue(host.resources("fluids").schemaSupported());
            assertEquals(250, host.resources("fluids").fluidTank().getFluidAmount());
            items.remove("schema");
            assertEquals(original, host.saveWithoutMetadata(registries));
            host.loadWithComponents(valid, registries);
            assertTrue(host.resources("items").schemaSupported());
            assertEquals(3, host.resources("items").itemCapability().getStackInSlot(0).getCount());
            assertEquals(valid, host.saveWithoutMetadata(registries));
        }
    }

    @Test
    void missingAndExplicitZeroSchemaKeepExistingContentsAndUseCurrentVersionOnSave() {
        var host = new SingleHost(ITEMS);
        var saved = new CompoundTag();
        var items = itemData(12);
        items.remove("schema");
        saved.put("mmcece", items);
        host.loadWithComponents(saved, registries);
        assertTrue(host.resources().schemaSupported());
        assertEquals(12, host.resources().inventory().getStackInSlot(0).getCount());
        assertEquals(itemData(12), host.saveWithoutMetadata(registries).getCompound("mmcece"));

        var zero = itemData(19);
        zero.putInt("schema", 0);
        saved.put("mmcece", zero);
        host.loadWithComponents(saved, registries);
        assertTrue(host.resources().schemaSupported());
        assertEquals(19, host.resources().inventory().getStackInSlot(0).getCount());
        assertEquals(itemData(19), host.saveWithoutMetadata(registries).getCompound("mmcece"));

        var energy = new SingleHost(new HatchSpec(HatchKind.ENERGY_INPUT, HatchTier.ENERGY.getFirst(), false));
        var integer = energy.saveWithoutMetadata(registries);
        integer.getCompound("mmcece").putInt("schema", 1);
        integer.getCompound("mmcece").putLong("energy", 37);
        energy.loadWithComponents(integer, registries);
        assertTrue(energy.resources().schemaSupported());
        assertEquals(37, energy.resources().energy().committedAmount());
        assertEquals(2, energy.saveWithoutMetadata(registries).getCompound("mmcece").getInt("schema"));
    }

    @Test
    void rejectedChannelPreservesItsRawTagWithoutDisablingItsSibling() {
        var host = new MultiHost(DUAL);
        var saved = dualData();
        int schema = saved.getCompound("mmcece_fluids").getInt("schema");
        saved.getCompound("mmcece_fluids").putInt("schema", 99);
        host.loadWithComponents(saved, registries);
        var fluids = host.hatchChannel("fluids").orElseThrow().resources();
        assertFalse(fluids.schemaSupported());
        assertEquals(0, fluids.comparatorSignal());
        assertEquals(0, fluids.fluids().getTanks());
        assertTrue(host.resources().schemaSupported());
        assertEquals(3, host.resources().itemCapability().getStackInSlot(0).getCount());
        assertEquals(saved, host.saveWithoutMetadata(registries));
        saved.getCompound("mmcece_fluids").putInt("schema", schema);
        assertEquals(99, host.saveWithoutMetadata(registries).getCompound("mmcece_fluids").getInt("schema"));
        host.loadWithComponents(saved, registries);
        assertTrue(fluids.schemaSupported());
        assertEquals(250, fluids.fluidTank().getFluidAmount());
    }

    @Test
    void laterDecodeFailureDiscardsPreparedChannelsAndAllowsRetry() {
        var host = new MultiHost(DUAL);
        host.addBattery();
        host.loadWithComponents(dualData(), registries);
        var before = host.saveWithoutMetadata(registries);
        var items = host.resources();
        var fluids = host.hatchChannel("fluids").orElseThrow().resources();
        long groupRevision = host.inputGroup().revision();
        var replacement = new CompoundTag();
        var battery = new CompoundTag();
        battery.putString("energy", "invalid");
        replacement.put("battery", battery);
        assertThrows(IllegalArgumentException.class, () -> host.loadWithComponents(replacement, registries));
        assertEquals(before, host.saveWithoutMetadata(registries));
        assertEquals(groupRevision, host.inputGroup().revision());
        assertFalse(host.loadingComponents());

        battery.putLong("energy", 7);
        host.loadWithComponents(replacement, registries);
        assertTrue(items.inventory().getStackInSlot(0).isEmpty());
        assertTrue(fluids.fluidTank().isEmpty());
        assertEquals(7, host.saveWithoutMetadata(registries).getCompound("battery").getLong("energy"));
    }

    @Test
    void hostExposesDefaultAndMultiChannelViews() {
        var single = new SingleHost(ITEMS);
        assertEquals(List.of(single.resources()), single.hatchChannels());
        assertSame(single.resources(), single.hatchChannel("main").orElseThrow());
        assertThrows(UnsupportedOperationException.class, single.hatchChannels()::clear);
        assertTrue(single.hatchChannel("missing").isEmpty());

        var multi = new MultiHost(DUAL);
        assertEquals(List.of("items", "fluids"), multi.hatchChannels().stream().map(HatchChannel::id).toList());
        assertSame(multi.resources(), multi.hatchChannel("items").orElseThrow());
        assertTrue(multi.hatchChannel("main").isEmpty());
        for (var channel : multi.hatchChannels()) {
            assertSame(multi, channel.host());
            assertSame(channel, channel.resources());
            assertSame(DUAL.channel(channel.id()).orElseThrow().spec(), channel.spec());
            assertSame(channel.spec().kind(), channel.kind());
        }
    }

    @Test
    void networkChannelsOnlyAcceptCompatibleInputGroups() {
        var access = new ResourceHatchComponent.NetworkAccess(() -> true, () -> {}, i -> FluidStack.EMPTY, i -> ChemicalStackData.EMPTY);
        var player = mock(ServerPlayer.class);
        var input = new SingleHost(HatchSpec.network(HatchKind.FLUID_INPUT), access);
        attach(input);
        var group = new InputGroupConfigurationData(InputGroupConfigurationData.Family.FLUID_GROUP, 4);
        var card = ConfigurationSnapshot.of(group, new AutoIoConfigurationData(63));
        input.pasteConfiguration(player, card);
        assertEquals(ConfigurationSnapshot.of(group), input.copyConfiguration(player).left().orElseThrow());
        assertEquals(0, input.resources().configuration().autoIoMask());
        var other = ConfigurationSnapshot.of(new InputGroupConfigurationData(InputGroupConfigurationData.Family.ITEM_GROUP, -1));
        assertEquals(ConfigurationData.incompatible(), input.pasteConfiguration(player, other));
        assertEquals(4, input.inputGroup().number());
        var output = new SingleHost(HatchSpec.network(HatchKind.FLUID_OUTPUT), access);
        assertTrue(output.copyConfiguration(player).right().isPresent());
        assertEquals(ConfigurationData.incompatible(), output.pasteConfiguration(player, card));
    }

    private static final class SingleHost extends MMBaseBlockEntity implements ResourceHatchHost {

        private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

        @Override
        public HatchInputGroup inputGroup() {
            return inputGroup;
        }

        private final ResourceHatchComponent resources;

        private SingleHost(HatchSpec spec) {
            this(spec, null);
        }

        private SingleHost(HatchSpec spec, ResourceHatchComponent.NetworkAccess network) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.FULL);
            resources = addComponent(new ResourceHatchComponent(this, spec, network));
            addComponent(resources.storage());
            addComponent(new HatchCardConfiguration(this));
        }

        @Override
        public ResourceHatchComponent resources() {
            return resources;
        }
    }

    private static final class MultiHost extends MMBaseBlockEntity implements ResourceHatchHost {

        private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

        @Override
        public HatchInputGroup inputGroup() {
            return inputGroup;
        }

        private final List<HatchChannel> channels;

        private MultiHost(HatchDefinition definition) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
            var hatches = new ArrayList<HatchChannel>();
            for (var channel : definition.channels()) {
                var hatch = addComponent(new ResourceHatchComponent(this, channel));
                addComponent(hatch.storage());
                hatches.add(hatch);
            }
            channels = List.copyOf(hatches);
        }

        void addBattery() {
            addComponent(new EnergyStorageComponent(this, "battery", 100, 10, StorageAccess.BOTH));
        }

        @Override
        public ResourceHatchComponent resources() {
            return channels.getFirst().resources();
        }

        @Override
        public List<HatchChannel> hatchChannels() {
            return channels;
        }
    }
}
