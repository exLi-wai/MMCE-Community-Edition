package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.items.ItemStackHandler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PortDefinitionAndChannelTest {

    private static final PortSpec ITEMS = new PortSpec(PortKind.ITEM_INPUT, HatchTier.ITEMS.getFirst(), false);
    private static final PortBuilder INPUT = PortBuilder.create("dual_input_hatch").channel("items", ITEMS);
    private static final PortDefinition DUAL = INPUT.channel("fluids", PortKind.FLUID_INPUT, HatchTier.FLUIDS.get(2)).build();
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
    void builderBranchesKeepTheirOwnChannelsAndResolveKeysById() {
        var single = INPUT.build();
        assertTrue(single.hasSingleChannel());
        assertEquals("items", single.singleChannel().id());
        assertEquals("mmcece", single.singleChannel().storageKey());
        assertSame(ITEMS, single.channel("items").orElseThrow().spec());
        assertTrue(single.channel("fluids").isEmpty());
        assertFalse(DUAL.hasSingleChannel());
        assertThrows(IllegalStateException.class, DUAL::singleChannel);
        assertEquals(List.of("items", "fluids"), DUAL.channels().stream().map(PortChannelSpec::id).toList());
        assertEquals("mmcece_items", DUAL.channel("items").orElseThrow().storageKey());
        assertEquals("mmcece_fluids", DUAL.channel("fluids").orElseThrow().storageKey());
        var source = new ArrayList<>(DUAL.channels());
        var copied = new PortDefinition(DUAL.id(), source);
        source.clear();
        assertEquals(DUAL, copied);
        assertThrows(UnsupportedOperationException.class, copied.channels()::clear);
    }

    @Test
    void invalidDeclarationsCannotBypassDefinitionValidation() {
        assertThrows(IllegalArgumentException.class, () -> PortBuilder.create("empty").build());
        assertThrows(IllegalArgumentException.class, () -> PortBuilder.create("bad id"));
        assertThrows(IllegalArgumentException.class, () -> new PortChannelSpec("bad id", ITEMS, "mmcece_bad"));
        assertThrows(IllegalArgumentException.class, () -> new PortChannelSpec("items", ITEMS, " "));
        assertThrows(NullPointerException.class, () -> new PortChannelSpec("items", null, "mmcece_items"));
        assertThrows(IllegalArgumentException.class, () -> PortBuilder.create("duplicate")
                .channel("items", ITEMS, "first")
                .channel("items", PortKind.ITEM_OUTPUT, ITEMS.tier(), "second")
                .build());
        assertThrows(IllegalArgumentException.class, () -> PortBuilder.create("duplicate_storage")
                .channel("items", ITEMS)
                .channel("fluids", PortKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst(), "mmcece_items")
                .build());
        assertThrows(IllegalArgumentException.class, () -> PortBuilder.create("mixed")
                .channel("local", ITEMS)
                .channel("network", PortSpec.network(PortKind.FLUID_INPUT))
                .build());
    }

    @Test
    void channelKeysCannotOverwriteBlockEntityMetadataOrCasingTint() {
        for (var key : List.of("id", "x", "y", "z", "components", "machine_color")) {
            assertThrows(IllegalArgumentException.class, () -> new PortChannelSpec("items", ITEMS, key));
        }
        var definition = PortBuilder.create("custom_keys")
                .channel("id", ITEMS)
                .channel("x", PortKind.ITEM_OUTPUT, ITEMS.tier(), "custom_export")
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
    void singlePortsKeepTheirSpecAndOriginalHeaders() {
        assertEquals(8, PortKind.values().length);
        for (var kind : PortKind.values()) {
            var tier = HatchTier.forResource(kind.resource()).getFirst();
            var spec = new PortSpec(kind, tier, false);
            var host = new SingleHost(spec);
            var port = host.resources();
            var single = PortDefinition.single(kind.path(), spec).singleChannel();
            assertSame(spec, port.spec());
            assertSame(tier, port.tier());
            assertEquals(single.id(), port.id());
            assertEquals("mmcece", port.storage().nbtKey());
            assertEquals(kind.isInput() ? StorageAccess.INPUT : StorageAccess.OUTPUT, port.storage().access);
            var saved = host.saveWithoutMetadata(registries);
            assertEquals(Set.of("mmcece"), saved.getAllKeys());
            var data = saved.getCompound("mmcece");
            boolean energy = kind == PortKind.ENERGY_INPUT || kind == PortKind.ENERGY_OUTPUT;
            boolean item = kind == PortKind.ITEM_INPUT || kind == PortKind.ITEM_OUTPUT;
            assertEquals(energy ? 2 : 1, data.getInt("schema"));
            assertEquals(-1, data.getInt("input_group"));
            assertEquals(1, data.getInt("preferred_input_group"));
            assertEquals(!energy, data.contains("auto_io_faces"));
            assertEquals(item || energy ? 63 : 0, port.configuration().autoIoMask());
            assertEquals(saved, host.getUpdateTag(registries));
            host.loadWithComponents(saved, registries);
            assertTrue(port.schemaSupported());
            assertEquals(saved, host.saveWithoutMetadata(registries));
        }
    }

    @Test
    void fractionalEnergyStillRequiresSchemaTwoAndSurvivesAnUnsupportedLoad() {
        var host = new SingleHost(new PortSpec(PortKind.ENERGY_OUTPUT, HatchTier.ENERGY.getFirst(), false));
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
        var access = new ResourcePortComponent.NetworkAccess(
                () -> true,
                () -> {},
                index -> new FluidStack(Fluids.WATER, index),
                index -> ChemicalStackData.EMPTY);
        for (var kind : List.of(PortKind.FLUID_INPUT, PortKind.FLUID_OUTPUT)) {
            var spec = PortSpec.network(kind);
            assertThrows(IllegalArgumentException.class, () -> new SingleHost(spec));
            var host = new SingleHost(spec, access);
            var port = host.resources();
            assertEquals(List.of(port), host.portChannels());
            assertThrows(IllegalStateException.class, port::autoTransfer);
            var saved = host.saveWithoutMetadata(registries);
            var data = saved.getCompound("mmcece");
            assertTrue(data.contains("fluid", Tag.TAG_COMPOUND));
            assertFalse(data.contains("auto_io_faces"));
            host.loadWithComponents(saved, registries);
            assertTrue(port.schemaSupported());
            assertEquals(kind.isInput() ? 9 : 36, port.fluids().count());
            assertTrue(port.fluidTank().isEmpty());
            assertEquals(1, port.fluidTank(1).getFluidAmount());
            assertEquals(saved, host.saveWithoutMetadata(registries));
        }
    }

    @Test
    void legacyItemDataRoundTripsAndMissingHeaderRestoresDefaults() {
        var host = new SingleHost(ITEMS);
        var saved = new CompoundTag();
        saved.put("mmcece", itemData(32));
        host.loadWithComponents(saved, registries);
        var port = host.resources();
        assertTrue(port.inventory().getStackInSlot(0).is(Items.DIAMOND));
        assertEquals(8, port.comparatorSignal());
        assertEquals(2, port.configuration().inputGroup());
        assertEquals(5, port.configuration().autoIoMask());
        assertEquals(saved, host.saveWithoutMetadata(registries));

        saved.put("mmcece", new CompoundTag());
        host.loadWithComponents(saved, registries);
        assertEquals(0, port.configuration().autoIoMask());
        host.loadWithComponents(new CompoundTag(), registries);
        assertEquals(63, port.configuration().autoIoMask());
        assertEquals(-1, port.configuration().inputGroup());
        assertEquals(0, port.comparatorSignal());
    }

    @Test
    void independentItemInputAndOutputRetainTheirOwnStacksAndPermissions() {
        var definition = PortBuilder.create("item_io")
                .channel("in", ITEMS)
                .channel("out", PortKind.ITEM_OUTPUT, ITEMS.tier(), "mmcece_export")
                .build();
        var host = new MultiHost(definition);
        var input = host.resources();
        var output = host.portChannel("out").orElseThrow().resources();
        assertEquals(StorageAccess.INPUT, input.storage().access);
        assertEquals(StorageAccess.OUTPUT, output.storage().access);
        assertFalse(output.configuration().canGroupInput());
        assertNotSame(input.storage(), output.storage());
        assertNotSame(input.autoTransfer(), output.autoTransfer());
        input.items().menuInventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 4));
        output.items().menuInventory().setStackInSlot(0, new ItemStack(Items.DIRT, 7));
        var saved = host.saveWithoutMetadata(registries);
        assertTrue(saved.contains("mmcece_export"));
        var restored = new MultiHost(definition);
        restored.loadWithComponents(saved, registries);
        assertEquals(4, restored.resources().inventory().getStackInSlot(0).getCount());
        assertEquals(7, restored.portChannel("out").orElseThrow().resources().inventory().getStackInSlot(0).getCount());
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

    private static CompoundTag dualData() {
        var saved = new CompoundTag();
        saved.put("mmcece_items", itemData(3));
        var fluids = new CompoundTag();
        fluids.putInt("schema", 1);
        fluids.putInt("auto_io_faces", 10);
        fluids.putInt("input_group", 1);
        fluids.putInt("preferred_input_group", 1);
        var fluid = new CompoundTag();
        fluid.put("Fluid", new FluidStack(Fluids.WATER, 250).save(registries));
        fluids.put("fluid", fluid);
        saved.put("mmcece_fluids", fluids);

        return saved;
    }

    @Test
    void multiChannelStoresAndConfigurationRemainIsolatedAcrossLoads() {
        var host = new MultiHost(DUAL);
        var saved = dualData();
        host.loadWithComponents(saved, registries);
        var items = host.resources();
        var fluids = host.portChannel("fluids").orElseThrow().resources();
        assertNotSame(items.configuration(), fluids.configuration());
        assertEquals(3, items.inventory().getStackInSlot(0).getCount());
        assertEquals(250, fluids.fluidTank().getFluidAmount());
        assertEquals(2, items.configuration().inputGroup());
        assertEquals(1, fluids.configuration().inputGroup());
        assertEquals(5, items.configuration().autoIoMask());
        assertEquals(10, fluids.configuration().autoIoMask());
        assertEquals(4, fluids.comparatorSignal());
        assertEquals(Component.translatable("message.mmcece.fluid_port", 250, 1000), fluids.statusMessage());
        assertEquals(saved, host.saveWithoutMetadata(registries));

        var reversed = new MultiHost(new PortDefinition(DUAL.id(), DUAL.channels().reversed()));
        reversed.loadWithComponents(host.saveWithoutMetadata(registries), registries);
        assertEquals(saved, reversed.saveWithoutMetadata(registries));
        saved.remove("mmcece_items");
        host.loadWithComponents(saved, registries);
        assertTrue(items.inventory().getStackInSlot(0).isEmpty());
        assertEquals(63, items.configuration().autoIoMask());
        assertEquals(saved.get("mmcece_fluids"), host.saveWithoutMetadata(registries).get("mmcece_fluids"));
    }

    @Test
    void rejectedChannelPreservesItsRawTagWithoutDisablingItsSibling() {
        var host = new MultiHost(DUAL);
        var saved = dualData();
        saved.getCompound("mmcece_fluids").putInt("schema", 99);
        host.loadWithComponents(saved, registries);
        var fluids = host.portChannel("fluids").orElseThrow().resources();
        assertFalse(fluids.schemaSupported());
        assertEquals(0, fluids.comparatorSignal());
        assertEquals(0, fluids.fluids().getTanks());
        assertTrue(host.resources().schemaSupported());
        assertEquals(3, host.resources().itemCapability().getStackInSlot(0).getCount());
        assertEquals(saved, host.saveWithoutMetadata(registries));
        saved.getCompound("mmcece_fluids").putInt("schema", 1);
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
        var fluids = host.portChannel("fluids").orElseThrow().resources();
        long itemRevision = items.configuration().groupRevision();
        long fluidRevision = fluids.configuration().groupRevision();
        var replacement = new CompoundTag();
        var battery = new CompoundTag();
        battery.putString("energy", "invalid");
        replacement.put("battery", battery);
        assertThrows(IllegalArgumentException.class, () -> host.loadWithComponents(replacement, registries));
        assertEquals(before, host.saveWithoutMetadata(registries));
        assertEquals(itemRevision, items.configuration().groupRevision());
        assertEquals(fluidRevision, fluids.configuration().groupRevision());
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
        assertEquals(List.of(single.resources()), single.portChannels());
        assertSame(single.resources(), single.portChannel("main").orElseThrow());
        assertThrows(UnsupportedOperationException.class, single.portChannels()::clear);
        assertTrue(single.portChannel("missing").isEmpty());

        var multi = new MultiHost(DUAL);
        assertEquals(List.of("items", "fluids"), multi.portChannels().stream().map(PortChannel::id).toList());
        assertSame(multi.resources(), multi.portChannel("items").orElseThrow());
        assertTrue(multi.portChannel("main").isEmpty());
        for (var channel : multi.portChannels()) {
            assertSame(multi, channel.host());
            assertSame(channel, channel.resources());
            assertSame(DUAL.channel(channel.id()).orElseThrow().spec(), channel.spec());
            assertSame(channel.spec().kind(), channel.kind());
        }
    }

    private static final class SingleHost extends MMBaseBlockEntity implements ResourcePortHost {

        private final ResourcePortComponent resources;

        private SingleHost(PortSpec spec) {
            this(spec, null);
        }

        private SingleHost(PortSpec spec, ResourcePortComponent.NetworkAccess network) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.FULL);
            resources = addComponent(new ResourcePortComponent(this, spec, network));
            addComponent(resources.storage());
        }

        @Override
        public ResourcePortComponent resources() {
            return resources;
        }
    }

    private static final class MultiHost extends MMBaseBlockEntity implements ResourcePortHost {

        private final List<PortChannel> channels;

        private MultiHost(PortDefinition definition) {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
            var ports = new ArrayList<PortChannel>();
            for (var channel : definition.channels()) {
                var port = addComponent(new ResourcePortComponent(this, channel));
                addComponent(port.storage());
                ports.add(port);
            }
            channels = List.copyOf(ports);
        }

        void addBattery() {
            addComponent(new EnergyStorageComponent(this, "battery", 100, 10, StorageAccess.BOTH));
        }

        @Override
        public ResourcePortComponent resources() {
            return channels.getFirst().resources();
        }

        @Override
        public List<PortChannel> portChannels() {
            return channels;
        }
    }
}
