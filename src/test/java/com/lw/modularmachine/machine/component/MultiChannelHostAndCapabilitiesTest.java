package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.hatch.HatchTier;
import com.lw.modularmachine.blockentity.MMBaseBlockEntity;
import com.lw.modularmachine.blockentity.ae2.NetworkHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData.Family;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;
import com.lw.modularmachine.machine.structure.StructureChangeRouter;
import com.lw.modularmachine.menu.TestMenuTypes;
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.HatchModuleLayout;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.menu.hatch.MachineResourceMenu;
import com.lw.modularmachine.menu.module.UiBindingValue.BooleanValue;
import com.lw.modularmachine.menu.module.UiBindingValue.FluidValue;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.gui.MenuModuleNetwork;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineMenu;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MultiChannelHostAndCapabilitiesTest {

    private static final HatchTier TINY = HatchTier.ITEMS.getFirst();
    private static final HatchBuilder INPUT = HatchBuilder.create("combo").itemInput("items", TINY);
    private static final HatchDefinition MIXED = INPUT.fluidInput("fluids", HatchTier.FLUIDS.get(2)).build();
    private static final HatchDefinition DUPLEX = INPUT.itemOutput("out", TINY).build();
    private static RegistryAccess registries;
    private static RegistryAccess syncedRegistries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        // Headless bootstrap skips NeoForge's registry sync flags. Keep the actual IDs and codecs.
        var fluids = spy(BuiltInRegistries.FLUID);
        var components = spy(BuiltInRegistries.DATA_COMPONENT_TYPE);
        doReturn(true).when(fluids).doesSync();
        doReturn(true).when(components).doesSync();
        syncedRegistries = new RegistryAccess.ImmutableRegistryAccess(List.of(fluids, components));
    }

    static MachineHatchBlockEntity host(HatchDefinition definition) {
        var host = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(level.registryAccess()).thenReturn(syncedRegistries);
        when(server.isSameThread()).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(host);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(Blocks.CHEST.defaultBlockState());
        host.setLevel(level);
        return host;
    }

    @Test
    void singleResourceStatusKeepsTheDeclaredTierAcrossTheWire() {
        for (var kind : List.of(HatchKind.FLUID_INPUT, HatchKind.CHEMICAL_OUTPUT, HatchKind.ENERGY_INPUT)) {
            long transfer = kind.resource() == ResourceType.ENERGY ? 100 : 0;
            for (String name : List.of("_", "a".repeat(31) + "_")) {
                var hatch = host(HatchDefinition.single("tank", kind, new HatchTier(name, 1000, transfer)));
                var snapshot = MachinePayloads.resourceStatus(hatch);
                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), syncedRegistries);
                try {
                    MachinePayloads.RESOURCE_STATUS_CODEC.encode(buffer, snapshot);
                    var decoded = MachinePayloads.RESOURCE_STATUS_CODEC.decode(buffer);
                    assertEquals(name, decoded.tier());
                    assertEquals(kind, decoded.kind());
                    assertEquals(1, decoded.version());
                    assertFalse(buffer.isReadable());
                } finally {
                    buffer.release();
                }
            }
            assertThrows(IllegalArgumentException.class, () -> new MachinePayloads.ResourceHatchStatusPayload(
                    1, BlockPos.ZERO, kind, "x".repeat(33), 0, 1000, transfer, FluidStack.EMPTY, ChemicalStackData.EMPTY));
        }
    }

    @Test
    void oneTintChangeNotifiesEachChannelOnceAndOnlyPublishesOnePacket() {
        var hatch = host(MIXED);
        var level = (ServerLevel) hatch.getLevel();
        var items = hatch.resources("items");
        var fluids = hatch.resources("fluids");
        try (var routing = mockStatic(StructureChangeRouter.class); var packets = mockStatic(MachineColorPayloads.class)) {
            hatch.setMachineColor(0xFFAABBCC);
            hatch.machineTint().assign(0xAABBCC);
            routing.verify(() -> StructureChangeRouter.resourceChanged(level, items));
            routing.verify(() -> StructureChangeRouter.resourceChanged(level, fluids));
            routing.verifyNoMoreInteractions();
            packets.verify(() -> MachineColorPayloads.publish(level, BlockPos.ZERO, 0xAABBCC));
            packets.verifyNoMoreInteractions();
        }
    }

    @Test
    void fluidGaugeAndComparatorStayIsolatedFromProvisionalContents() {
        var hatch = host(HatchBuilder.create("water").fluidInput("in", HatchTier.FLUIDS.getFirst()).build());
        var target = hatch.resources();
        int capacity = target.fluidTank().getCapacity();
        target.fluids().fill(new FluidStack(Fluids.WATER, capacity), IFluidHandler.FluidAction.EXECUTE);
        var display = target.displayContents();
        display.fluid().setAmount(1);
        assertEquals(capacity, display.amount());
        assertEquals(capacity, display.capacity());
        assertEquals(capacity, target.displayAmount());
        try (var lease = target.fluids().acquire(target.resourceRevision(), 0)) {
            lease.replacePrepared(FluidStack.EMPTY);
            assertEquals(15, hatch.comparatorSignal());
            assertThrows(IllegalStateException.class, target::displayContents);
            lease.resolve(true);
            lease.publish();
        }
        assertEquals(0, hatch.comparatorSignal());
        assertEquals(capacity, display.fluid().getAmount());
    }

    @Test
    void energyAndChemicalGaugesKeepLongValuesAndIndependentSnapshots() {
        long capacity = 1L << 36;
        var hatch = host(HatchBuilder.create("large")
                .channel("power", HatchKind.ENERGY_INPUT, new HatchTier("custom", capacity, capacity))
                .channel("gas", HatchKind.CHEMICAL_OUTPUT, new HatchTier("custom", capacity, 0)).build());
        var power = hatch.resources("power");
        long amount = capacity - 1;
        assertEquals(amount, power.energy().receiveEnergy(amount, false));
        var reading = power.displayContents();
        assertEquals(capacity, reading.capacity());
        assertEquals(capacity, reading.transferLimit());
        assertEquals(amount, reading.amount());
        assertEquals(capacity, hatch.resources("gas").displayContents().capacity());
        assertEquals(0, hatch.resources("gas").comparatorSignal());
        assertEquals(15, hatch.comparatorSignal());
        try (var lease = power.energy().acquire(power.resourceRevision())) {
            assertTrue(lease.extractExact(amount));
            assertEquals(15, hatch.comparatorSignal());
            assertThrows(IllegalStateException.class, power::displayContents);
            lease.resolve(false);
        }
        assertEquals(1, power.energy().receiveEnergy(1L, false));
        assertEquals(amount, reading.amount());
        assertEquals(capacity, power.displayContents().amount());
    }

    @Test
    void containerSearchPrefersChemicalThenTriesFluidChannelsInOrderAndStops() {
        var definition = HatchBuilder.create("containers").fluidInput("first", HatchTier.FLUIDS.getFirst())
                .chemicalInput("gas", HatchTier.forResource(HatchKind.CHEMICAL_INPUT.resource()).getFirst())
                .fluidOutput("second", HatchTier.FLUIDS.getFirst()).fluidInput("third", HatchTier.FLUIDS.getFirst()).build();
        var hatch = host(definition);
        var plan = new HatchResourceAccess.Containers(definition);
        var player = mock(ServerPlayer.class);
        var hand = InteractionHand.OFF_HAND;
        var held = new ItemStack(Items.BUCKET);
        when(player.level()).thenReturn(hatch.getLevel());
        when(player.getItemInHand(hand)).thenReturn(held);
        var attempts = new ArrayList<String>();
        var handler = mock(IFluidHandlerItem.class);
        try (var chemical = mockStatic(ChemicalPlatform.class); var fluids = mockStatic(FluidUtil.class)) {
            chemical.when(() -> ChemicalPlatform.hasContainer(held)).thenReturn(true);
            chemical.when(() -> ChemicalPlatform.interact(player, hand, hatch.resources("gas"))).thenAnswer(call -> {
                attempts.add("gas");
                return false;
            });
            fluids.when(() -> FluidUtil.getFluidHandler(held)).thenReturn(Optional.of(handler));
            fluids.when(() -> FluidUtil.interactWithFluidHandler(eq(player), eq(hand), any(IFluidHandler.class))).thenAnswer(call -> {
                attempts.add("fluid");
                return attempts.size() == 3;
            });
            assertTrue(plan.accepts(held));
            assertTrue(attempts.isEmpty());
            assertTrue(plan.interact(hatch, player, hand));
            assertEquals(List.of("gas", "fluid", "fluid"), attempts);
            attempts.clear();
            assertFalse(hatch.resources("second").interact(player, hand));
            assertEquals(List.of("fluid"), attempts);
        }
    }

    @Test
    void staleCardAndInvalidSaveCannotInstallOnlyOneField() {
        var hatch = host(INPUT.build());
        var target = hatch.resources();
        var settings = target.configuration();
        var saved = ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.ITEM_GROUP, 7), new AutoIoConfigurationData(1));
        var card = new HatchCardConfiguration(hatch);
        var player = mock(ServerPlayer.class);
        var prepared = (ConfigurationTarget.Exclusive) card.prepareConfiguration(player, saved);
        assertTrue(settings.setAutoIoEnabled(Direction.DOWN, false));
        assertEquals(ConfigurationData.incompatible(), prepared.commit().get());
        var group = hatch.inputGroup();
        assertEquals(-1, group.number());
        assertEquals(62, settings.autoIoMask());
        var staleGroup = (ConfigurationTarget.Exclusive) card.prepareConfiguration(player, saved);
        assertTrue(group.configureInputGroup(3, group.revision()));
        assertEquals(ConfigurationData.incompatible(), staleGroup.commit().get());
        assertEquals(3, group.number());
        assertEquals(62, settings.autoIoMask());
        var invalid = hatch.saveWithoutMetadata(registries);
        invalid.getCompound("mmcece").putInt("auto_io_faces", 64);
        hatch.loadWithComponents(invalid, registries);
        assertFalse(target.schemaSupported());
        assertNull(HatchCapabilities.items(hatch));
        assertEquals(invalid, hatch.saveWithoutMetadata(registries));
        assertFalse(settings.setAutoIoMask(0));
        assertFalse(group.configureInputGroup(2, group.revision()));
    }

    @Test
    void removalDrainsRetainedTailAndAllChannelsBeforeFirstReentrantDrop() {
        var hatch = host(DUPLEX);
        var data = hatch.saveWithoutMetadata(registries);
        var saved = new ItemStackHandler(3);
        saved.setStackInSlot(0, new ItemStack(Items.STONE, 2));
        saved.setStackInSlot(2, new ItemStack(Items.DIAMOND, 3));
        data.getCompound("mmcece_items").put("items", saved.serializeNBT(registries));
        hatch.loadWithComponents(data, registries);
        var output = hatch.resources("out");
        output.inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 5));
        var counts = new ArrayList<Integer>();
        hatch.dropContents(stack -> {
            assertTrue(output.inventory().getStackInSlot(0).isEmpty());
            assertTrue(hatch.resources("items").inventory().getStackInSlot(2).isEmpty());
            hatch.dropContents(duplicate -> fail("Reentrant drop"));
            counts.add(stack.getCount());
        });
        assertEquals(List.of(2, 3, 5), counts);
        hatch.dropContents(duplicate -> fail("Repeated drop"));
    }

    @Test
    void removalDuringLeaseDrainsOnlyResolvedInventoryOfTheOldInstance() {
        for (boolean commit : new boolean[] { false, true }) {
            var hatch = host(INPUT.build());
            var target = hatch.resources();
            target.inventory().setStackInSlot(0, new ItemStack(Items.STONE, 32));
            var counts = new ArrayList<Integer>();
            try (var lease = target.items().acquire(target.resourceRevision())) {
                lease.replaceSlot(0, new ItemStack(Items.STONE, 4));
                hatch.dropContents(stack -> counts.add(stack.getCount()));
                assertTrue(counts.isEmpty());
                hatch.setRemoved();
                lease.resolve(commit);
                lease.publish();
            }
            var task = ArgumentCaptor.forClass(TickTask.class);
            verify(hatch.getLevel().getServer()).tell(task.capture());
            task.getValue().run();
            assertEquals(List.of(commit ? 4 : 32), counts);
            assertTrue(target.inventory().getStackInSlot(0).isEmpty());
        }
    }

    @Test
    void comparatorReadsOnlyCommittedSlotsAndUsesTheLargerChannel() {
        var hatch = host(DUPLEX);
        var target = hatch.resources("items");
        assertEquals(0, hatch.comparatorSignal());
        target.inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 32));
        assertEquals(8, hatch.comparatorSignal());
        try (var lease = target.items().acquire(target.resourceRevision())) {
            lease.replacePrepared(net.minecraft.core.NonNullList.withSize(1, ItemStack.EMPTY));
            assertEquals(8, hatch.comparatorSignal());
        }
        hatch.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 64));
        assertEquals(15, hatch.comparatorSignal());
        hatch.onChunkUnloaded();
        assertEquals(0, hatch.comparatorSignal());
        hatch.dropContents(stack -> fail("Unloaded inventory"));
        assertEquals(32, target.inventory().getStackInSlot(0).getCount());
    }

    @Test
    void cardAppliesOnlyCompatibleFieldsFromTheCapturedSnapshot() {
        var player = mock(ServerPlayer.class);
        var source = host(INPUT.build());
        var settings = source.resources().configuration();
        assertTrue(settings.setAutoIoMask(4));
        assertTrue(source.inputGroup().configureInputGroup(3, source.inputGroup().revision()));
        var saved = source.copyConfiguration(player).left().orElseThrow();
        assertEquals(ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.ITEM_GROUP, 3), new AutoIoConfigurationData(4)), saved);
        assertTrue(settings.setAutoIoMask(0));
        assertTrue(source.inputGroup().configureInputGroup(7, source.inputGroup().revision()));

        var items = host(INPUT.build());
        long oldGroup = items.inputGroup().revision();
        long oldFaces = items.resources().configuration().autoIoRevision();
        items.pasteConfiguration(player, saved);
        assertEquals(oldGroup + 1, items.inputGroup().revision());
        assertEquals(oldFaces + 1, items.resources().configuration().autoIoRevision());
        verify(items.getLevel(), times(1)).blockEntityChanged(BlockPos.ZERO);
        assertEquals(4, items.resources().configuration().autoIoMask());
        assertEquals(3, items.inputGroup().number());

        var fluids = host(HatchBuilder.create("fluid").fluidInput("in", HatchTier.FLUIDS.getFirst()).build());
        var target = fluids.resources().configuration();
        assertTrue(target.setAutoIoMask(63));
        assertTrue(fluids.inputGroup().configureInputGroup(5, fluids.inputGroup().revision()));
        long revision = fluids.inputGroup().revision();
        fluids.pasteConfiguration(player, saved);
        assertEquals(4, target.autoIoMask());
        assertEquals(5, fluids.inputGroup().number());
        assertEquals(revision, fluids.inputGroup().revision());

        fluids.pasteConfiguration(player, ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.FLUID_GROUP, -1)));
        assertEquals(-1, fluids.inputGroup().number());
        assertEquals(4, target.autoIoMask());
    }

    @Test
    void cardRejectsCompoundHostsAndUnrelatedPayloadsWithoutChangingTheFirstChannel() {
        var player = mock(ServerPlayer.class);
        var compound = host(MIXED);
        assertTrue(compound.copyConfiguration(player).right().isPresent());
        var saved = ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.ITEM_GROUP, 3), new AutoIoConfigurationData(0));
        assertEquals(ConfigurationData.incompatible(), compound.pasteConfiguration(player, saved));
        assertEquals(63, compound.resources("items").configuration().autoIoMask());
        assertEquals(-1, compound.inputGroup().number());

        var items = host(INPUT.build());
        var parallel = new ParallelConfigurationData(12);
        assertEquals(ConfigurationData.incompatible(), items.pasteConfiguration(player, ConfigurationSnapshot.of(parallel)));
        assertEquals(63, items.resources().configuration().autoIoMask());
        assertEquals(-1, items.inputGroup().number());
    }

    @Test
    void outputCardCanDisableEveryFaceWithoutChangingTheInputGroup() {
        var player = mock(ServerPlayer.class);
        var output = host(HatchBuilder.create("output").itemOutput("out", TINY).build());
        assertTrue(output.resources().configuration().setAutoIoMask(0));
        var saved = output.copyConfiguration(player).left().orElseThrow();
        assertEquals(ConfigurationSnapshot.of(new AutoIoConfigurationData(0)), saved);
        var input = host(INPUT.build());
        var settings = input.resources().configuration();
        assertTrue(input.inputGroup().configureInputGroup(9, input.inputGroup().revision()));
        assertEquals(ConfigurationData.feedback("applied_faces"), input.pasteConfiguration(player, saved));
        assertEquals(0, settings.autoIoMask());
        assertEquals(9, input.inputGroup().number());
    }

    @Test
    void alternateOrdinaryHostPreservesOrderAndIsolatesUnsupportedChannels() {
        class Alternate extends MMBaseBlockEntity implements ResourceHatchHost.Ordinary {

            private final HatchInputGroup inputGroup = addComponent(new HatchInputGroup(this));

            @Override
            public HatchInputGroup inputGroup() {
                return inputGroup;
            }

            private final List<HatchChannel> channels = new ArrayList<>();

            Alternate() {
                super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), ClientSync.VISUAL);
                for (var spec : DUPLEX.channels()) {
                    var channel = addComponent(new ResourceHatchComponent(this, spec));
                    addComponent(channel.storage());
                    channels.add(channel);
                }
            }

            @Override
            public ResourceHatchComponent resources() {
                throw new AssertionError("Compound host requires a channel id");
            }

            @Override
            public List<HatchChannel> hatchChannels() {
                return channels;
            }
        }
        assertFalse(ResourceHatchHost.Ordinary.class.isAssignableFrom(NetworkHatchBlockEntity.class));
        var hatch = new Alternate();
        var input = hatch.resources("items");
        var output = hatch.resources("out");
        assertEquals(List.of(input, output), hatch.supported(ResourceType.ITEM));
        assertEquals(2, HatchCapabilities.items(hatch).getSlots());
        assertNull(HatchCapabilities.fluids(hatch));
        var invalid = hatch.saveWithoutMetadata(registries);
        invalid.getCompound("mmcece_items").putInt("auto_io_faces", 64);
        hatch.loadWithComponents(invalid, registries);
        assertFalse(input.schemaSupported());
        assertSame(output.itemCapability(), HatchCapabilities.items(hatch));
    }

    @Test
    void mixedInputsShareOneGroupRevisionAndRememberTheGroupAcrossReload() {
        var hatch = host(MIXED);
        var items = hatch.resources("items").configuration();
        var fluids = hatch.resources("fluids").configuration();
        var group = hatch.inputGroup();
        long initial = group.revision();
        long itemRevision = hatch.resources("items").resourceRevision();
        long fluidRevision = hatch.resources("fluids").resourceRevision();
        assertTrue(fluids.setAutoIoMask(10));
        assertEquals(initial, group.revision());
        assertTrue(group.configureInputGroup(7, initial));
        assertEquals(7, group.number());
        assertEquals(itemRevision + 1, hatch.resources("items").resourceRevision());
        assertEquals(fluidRevision + 1, hatch.resources("fluids").resourceRevision());
        assertTrue(group.configureInputGroup(7, initial + 1));
        assertEquals(initial + 1, group.revision());
        for (var channel : hatch.hatchChannels()) {
            assertEquals(7, HatchInputGroup.numberFor(channel));
            assertEquals(initial + 1, HatchInputGroup.revisionFor(channel));
        }
        assertFalse(group.configureInputGroup(4, initial));
        assertEquals(63, items.autoIoMask());
        assertEquals(10, fluids.autoIoMask());
        assertEquals(7, group.number());

        assertTrue(items.setAutoIoMask(5));
        assertTrue(group.configureInputGroup(-1, group.revision()));
        assertEquals(-1, group.number());
        assertEquals(7, group.preferred());
        var copy = host(MIXED);
        copy.loadWithComponents(hatch.saveWithoutMetadata(registries), registries);
        assertEquals(5, copy.resources("items").configuration().autoIoMask());
        assertEquals(10, copy.resources("fluids").configuration().autoIoMask());
        var restored = copy.inputGroup();
        assertEquals(-1, restored.number());
        assertEquals(7, restored.preferred());
        assertTrue(restored.configureInputGroup(restored.preferred(), restored.revision()));
        assertEquals(7, restored.number());
        assertEquals(-1, group.number());
    }

    @Test
    void groupMenuIgnoresBrokenOutputAndEnergyButPreservesTheirRawData() throws ReflectiveOperationException {
        checkGroupEditWithUnrelatedDamage(INPUT.fluidOutput("out", HatchTier.FLUIDS.getFirst()).build(), "items", "out");
        checkGroupEditWithUnrelatedDamage(HatchBuilder.create("powered").energyInput("power", HatchTier.ENERGY.getFirst())
                .fluidInput("water", HatchTier.FLUIDS.getFirst()).build(), "water", "power");
    }

    private static void checkGroupEditWithUnrelatedDamage(HatchDefinition definition, String input, String damaged) throws ReflectiveOperationException {
        var hatch = host(definition);
        var viewer = groupViewer(hatch);
        var raw = damageChannel(hatch, damaged);
        assertFalse(hatch.menuValid(viewer));
        assertFalse(hatch.mayConfigure(viewer, damaged));
        assertTrue(hatch.menuValid(viewer, input));
        assertEquals(MenuModulePayloads.ResultCode.OK, clickGroupModule(hatch, viewer));
        var menu = groupMenu(hatch, viewer);
        assertTrue(menu.stillValid(viewer));
        long inputRevision = hatch.resources(input).resourceRevision();
        long damagedRevision = hatch.resources(damaged).resourceRevision();
        var status = GroupInputPayloads.STATUS;
        try (var network = mockStatic(MachineNetwork.class)) {
            menu.broadcastChanges();
            var sent = ArgumentCaptor.forClass(GroupInputPayloads.Status.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(status), sent.capture()));
            assertTrue(sent.getValue().editable());
            var action = new GroupInputPayloads.Action(menu.containerId, BlockPos.ZERO, sent.getValue().session(), sent.getValue().revision(), 7);
            menu.apply(viewer, action);
            assertEquals(7, hatch.inputGroup().number());
            assertEquals(7, hatch.inputGroup().preferred());
            assertEquals(sent.getValue().revision() + 1, hatch.inputGroup().revision());
        }
        assertEquals(inputRevision + 1, hatch.resources(input).resourceRevision());
        assertEquals(damagedRevision, hatch.resources(damaged).resourceRevision());
        assertEquals(raw, hatch.saveWithoutMetadata(registries).get("mmcece_" + damaged));
    }

    @Test
    void damagedSecondInputRejectsOpeningAndInvalidatesTheSharedGroupMenu() throws ReflectiveOperationException {
        var hatch = host(MIXED);
        var viewer = groupViewer(hatch);
        var menu = groupMenu(hatch, viewer);
        var raw = damageChannel(hatch, "fluids");
        long revision = hatch.inputGroup().revision();
        long itemsRevision = hatch.resources("items").resourceRevision();
        assertFalse(menu.stillValid(viewer));
        assertFalse(GroupInputMenu.open(viewer, hatch, GroupInputMenu.OPEN_BUTTON));
        assertEquals(MenuModulePayloads.ResultCode.REJECTED, clickGroupModule(hatch, viewer));
        assertFalse(hatch.inputGroup().configureInputGroup(8, revision));
        assertEquals(-1, hatch.inputGroup().number());
        assertEquals(revision, hatch.inputGroup().revision());
        assertEquals(itemsRevision, hatch.resources("items").resourceRevision());
        assertEquals(raw, hatch.saveWithoutMetadata(registries).get("mmcece_fluids"));
    }

    @Test
    void groupRequestsRecheckEveryInputAndTheCurrentPlayerAndHost() throws ReflectiveOperationException {
        var hatch = host(MIXED);
        var viewer = groupViewer(hatch);
        var level = (ServerLevel) hatch.getLevel();
        var menu = groupMenu(hatch, viewer);
        var status = GroupInputPayloads.STATUS;
        try (var network = mockStatic(MachineNetwork.class)) {
            menu.broadcastChanges();
            var sent = ArgumentCaptor.forClass(GroupInputPayloads.Status.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(status), sent.capture()));
            var action = new GroupInputPayloads.Action(menu.containerId, BlockPos.ZERO, sent.getValue().session(), sent.getValue().revision(), 8);
            var fluid = hatch.resources("fluids");
            try (var lease = fluid.fluids().acquire(fluid.resourceRevision(), 0)) {
                menu.apply(viewer, action);
                assertTrue(menu.stillValid(viewer));
                network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(status), argThat(value -> !value.editable())));
                lease.resolve(false);
            }
            when(viewer.mayBuild()).thenReturn(false);
            menu.apply(viewer, action);
            when(viewer.mayBuild()).thenReturn(true);
            when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(false);
            menu.apply(viewer, action);
            when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
            when(viewer.isSpectator()).thenReturn(true);
            menu.apply(viewer, action);
            when(viewer.isSpectator()).thenReturn(false);
            when(viewer.distanceToSqr(.5, .5, .5)).thenReturn(65.0);
            menu.apply(viewer, action);
            when(viewer.distanceToSqr(.5, .5, .5)).thenReturn(64.0);
            when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(false);
            menu.apply(viewer, action);
            when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
            var replacement = host(MIXED);
            when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(replacement);
            menu.apply(viewer, action);
            assertFalse(menu.stillValid(viewer));
            assertEquals(-1, replacement.inputGroup().number());
            assertEquals(-1, hatch.inputGroup().number());
            assertEquals(action.revision(), hatch.inputGroup().revision());
            when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(hatch);
            assertTrue(hatch.inputGroup().configureInputGroup(4, action.revision()));
            menu.apply(viewer, action);
            assertEquals(4, hatch.inputGroup().number());
            assertEquals(action.revision() + 1, hatch.inputGroup().revision());
        }
    }

    private static Tag damageChannel(MachineHatchBlockEntity hatch, String id) {
        var tag = hatch.saveWithoutMetadata(registries);
        var raw = tag.getCompound("mmcece_" + id);
        raw.putInt("schema", 99);
        raw.putString("unknown_field", "preserved");
        hatch.loadWithComponents(tag, registries);
        assertFalse(hatch.resources(id).schemaSupported());
        return raw.copy();
    }

    private static ServerPlayer groupViewer(MachineHatchBlockEntity hatch) {
        var viewer = mock(ServerPlayer.class);
        var level = (ServerLevel) hatch.getLevel();
        when(viewer.level()).thenReturn(level);
        when(viewer.mayBuild()).thenReturn(true);
        when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
        return viewer;
    }

    private static MenuModulePayloads.ResultCode clickGroupModule(MachineHatchBlockEntity hatch, ServerPlayer viewer) {
        var plan = HatchItemSlots.capture(hatch).plan();
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, hatch.definition(), syncedRegistries);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        var group = HatchModuleLayout.of(hatch.definition()).descriptors().stream()
                .filter(d -> HatchMenuModules.INPUT_GROUP.equals(d.instanceId())).findFirst().orElseThrow();
        var data = HatchMenuModules.GROUP.encodeAction(HatchMenuModules.ACTIVATE, true);
        return server.apply(client.request(group.moduleIndex(), HatchMenuModules.ACTIVATE, data), 1).code();
    }

    private static GroupInputMenu groupMenu(MachineHatchBlockEntity hatch, ServerPlayer viewer) throws ReflectiveOperationException {
        var menu = TestMenuTypes.construct(MachineMenu.GROUP_INPUT, () -> new GroupInputMenu(4, new Inventory(viewer), hatch));
        viewer.containerMenu = menu;
        return menu;
    }

    private static MachineHatchMenu itemMenu(MachineHatchBlockEntity hatch, ServerPlayer viewer) throws ReflectiveOperationException {
        return TestMenuTypes.construct(MachineMenu.HATCH, () -> (MachineHatchMenu) hatch.createMenu(3, new Inventory(viewer), viewer));
    }

    @Test
    void hatchProbesOnceAndKeepsOneOrderedSessionForBothBroadcasts() throws ReflectiveOperationException {
        var open = MenuModulePayloads.OPEN;
        var state = MenuModulePayloads.STATE;
        for (var definition : List.of(INPUT.build(), MIXED)) {
            var hatch = host(definition);
            var viewer = groupViewer(hatch);
            var menu = itemMenu(hatch, viewer);
            var messages = new ArrayList<MenuModulePayloads.Message>();
            try (var network = mockStatic(MachineNetwork.class)) {
                network.when(() -> MachineNetwork.hasTransport(viewer)).thenReturn(true);
                network.when(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(open), any())).thenAnswer(call -> messages.add(call.getArgument(2)));
                network.when(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(state), any())).thenAnswer(call -> messages.add(call.getArgument(2)));
                menu.broadcastFullState();
                network.verifyNoInteractions();
                viewer.containerMenu = menu;
                menu.broadcastFullState();
                var session = menu.serverModules(viewer);
                assertNotNull(session);
                menu.broadcastChanges();
                menu.broadcastFullState();
                assertSame(session, menu.serverModules(viewer));
                network.verify(() -> MachineNetwork.hasTransport(viewer));
                assertSame(session.open(), messages.getFirst());
                assertEquals(1 + session.open().modules().size(), messages.size());
                for (int i = 1; i < messages.size(); i++) {
                    var update = assertInstanceOf(MenuModulePayloads.ModuleStateUpdate.class, messages.get(i));
                    assertTrue(session.open().matches(update));
                    assertEquals(i - 1, update.moduleIndex());
                }
                var identity = session.open();
                var request = new MenuModulePayloads.ModuleResyncRequest(3, identity.session(), identity.generation(), 0, 0);
                var context = mock(IPayloadContext.class);
                when(context.player()).thenReturn(viewer);
                MenuModuleNetwork.handle(request, context);
                network.verify(() -> MachineNetwork.reply(eq(context), eq(state), any()));
                menu.removed(viewer);
                assertNull(menu.serverModules(viewer));
                menu.broadcastFullState();
                MenuModuleNetwork.handle(request, context);
                assertNull(menu.serverModules(viewer));
                var reopened = itemMenu(hatch, viewer);
                viewer.containerMenu = reopened;
                reopened.broadcastChanges();
                assertNotEquals(identity.session(), reopened.serverModules(viewer).open().session());
                MenuModuleNetwork.handle(request, context);
                network.verify(() -> MachineNetwork.reply(eq(context), eq(state), any()));
                network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(open), any()), times(2));
            }
        }
    }

    @Test
    void unsupportedAndConcurrentViewersNeverBorrowAnotherMenusSession() throws ReflectiveOperationException {
        var hatch = host(MIXED);
        var first = groupViewer(hatch);
        var second = groupViewer(hatch);
        var open = MenuModulePayloads.OPEN;
        var unsupported = itemMenu(hatch, first);
        var menu = itemMenu(hatch, first);
        var other = itemMenu(hatch, second);
        first.containerMenu = unsupported;
        second.containerMenu = other;
        try (var network = mockStatic(MachineNetwork.class)) {
            network.when(() -> MachineNetwork.hasTransport(first)).thenReturn(false, true);
            network.when(() -> MachineNetwork.hasTransport(second)).thenReturn(true);
            unsupported.broadcastChanges();
            unsupported.broadcastFullState();
            assertNull(unsupported.serverModules(first));
            network.verify(() -> MachineNetwork.hasTransport(first));
            network.verify(() -> MachineNetwork.sendToPlayer(eq(first), eq(open), any()), never());
            network.verifyNoMoreInteractions();

            first.containerMenu = menu;
            menu.broadcastChanges();
            other.broadcastChanges();
            assertNull(menu.serverModules(second));
            assertNull(other.serverModules(first));
            var secondSession = other.serverModules(second);
            assertNotEquals(menu.serverModules(first).open().session(), secondSession.open().session());
            first.containerMenu = unsupported;
            assertNull(menu.serverModules(first));
            menu.removed(first);
            assertSame(secondSession, other.serverModules(second));
        }
    }

    @Test
    void resourceStatusStartsOnlyOnTheCurrentIdleMenuAndIsDeduplicated() throws ReflectiveOperationException {
        var hatch = host(HatchDefinition.single("tank", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.get(2)));
        var viewer = groupViewer(hatch);
        var target = hatch.resources();
        var type = MachinePayloads.RESOURCE_STATUS_TYPE;
        try (var network = mockStatic(MachineNetwork.class)) {
            var menu = TestMenuTypes.construct(MachineMenu.RESOURCE, () -> new MachineResourceMenu(5, new Inventory(viewer), hatch));
            // ServerPlayer.initMenu invokes broadcastChanges before assigning containerMenu.
            menu.broadcastChanges();
            network.verifyNoInteractions();
            viewer.containerMenu = menu;
            try (var lease = target.fluids().acquire(target.resourceRevision(), 0)) {
                menu.broadcastChanges();
                network.verifyNoInteractions();
            }
            menu.broadcastChanges();
            menu.broadcastChanges();
            var sent = ArgumentCaptor.forClass(MachinePayloads.ResourceHatchStatusPayload.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), sent.capture()));
            var first = sent.getValue();
            menu.acceptStatus(first);
            menu.acceptStatus(new MachinePayloads.ResourceHatchStatusPayload(1, BlockPos.ZERO.above(), first.kind(), first.tier(),
                    0, first.capacity(), 0, FluidStack.EMPTY, ChemicalStackData.EMPTY));
            menu.acceptStatus(new MachinePayloads.ResourceHatchStatusPayload(1, BlockPos.ZERO, HatchKind.FLUID_OUTPUT, first.tier(),
                    0, first.capacity(), 0, FluidStack.EMPTY, ChemicalStackData.EMPTY));
            menu.acceptStatus(new MachinePayloads.ResourceHatchStatusPayload(1, BlockPos.ZERO, first.kind(), "other",
                    0, first.capacity(), 0, FluidStack.EMPTY, ChemicalStackData.EMPTY));
            assertSame(first, menu.status());

            var next = TestMenuTypes.construct(MachineMenu.RESOURCE, () -> new MachineResourceMenu(6, new Inventory(viewer), hatch));
            viewer.containerMenu = next;
            assertNull(next.status());
            assertNull(menu.status());
            next.broadcastChanges();
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), any()), times(2));
            assertEquals(15, target.fluids().fill(new FluidStack(Fluids.WATER, 15), IFluidHandler.FluidAction.EXECUTE));
            menu.broadcastChanges();
            next.broadcastChanges();
            next.broadcastChanges();
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), sent.capture()), times(3));
            assertEquals(15, sent.getValue().amount());
        }
    }

    @Test
    void busyInputBlocksGroupEditsButNotIndependentFaceChanges() {
        var hatch = host(MIXED);
        var items = hatch.resources("items");
        var fluids = hatch.resources("fluids").configuration();
        var group = hatch.inputGroup();
        long revision = group.revision();
        try (var lease = items.items().acquire(items.resourceRevision())) {
            assertFalse(group.configureInputGroup(7, revision));
            assertTrue(fluids.setAutoIoMask(10));
            assertEquals(-1, group.number());
            assertEquals(revision, group.revision());
            lease.resolve(false);
        }
        assertTrue(group.configureInputGroup(7, revision));
        assertEquals(7, group.number());
        assertEquals(10, fluids.autoIoMask());
    }

    @Test
    void eightShortcutsBranchAndPreserveIds() {
        var fluid = HatchTier.FLUIDS.getFirst();
        var energy = HatchTier.ENERGY.getFirst();
        var chemical = HatchTier.CHEMICALS.getFirst();
        var all = INPUT.itemOutput("out", TINY).fluidInput("cold", fluid).fluidOutput("hot", fluid)
                .energyInput("power", energy).energyOutput("supply", energy)
                .chemicalInput("feed", chemical).chemicalOutput("gas", chemical).build();
        assertTrue(INPUT.build().hasSingleChannel());
        assertEquals(List.of(HatchKind.values()), all.channels().stream().map(c -> c.spec().kind()).toList());
        var hatch = host(all);
        assertEquals(List.of("items", "out", "cold", "hot", "power", "supply", "feed", "gas"), hatch.hatchChannels().stream().map(HatchChannel::id).toList());
        assertTrue(hatch.inputGroup().configureInputGroup(9, 0));
        for (var channel : hatch.hatchChannels()) {
            boolean eligible = List.of("items", "cold", "feed").contains(channel.id());
            assertEquals(eligible ? 9 : -1, HatchInputGroup.numberFor(channel));
            assertEquals(eligible ? 1 : 0, HatchInputGroup.revisionFor(channel));
        }
        assertSame(hatch, hatch.resources("gas").owner());
        assertThrows(UnsupportedOperationException.class, () -> hatch.hatchChannels().clear());
        assertThrows(IllegalStateException.class, hatch::resources);
        assertThrows(IllegalArgumentException.class, () -> hatch.resources("missing"));
        var power = HatchCapabilities.energy(hatch);
        assertTrue(power.canReceive());
        assertTrue(power.canExtract());
        assertEquals(64, power.receiveEnergy(64, false));
        assertEquals(64, hatch.resources("power").energy().stored());
        assertEquals(0, power.extractEnergy(64, false));
        var tanks = HatchCapabilities.fluids(hatch);
        assertEquals(2, tanks.getTanks());
        assertEquals(50, tanks.fill(new FluidStack(Fluids.WATER, 50), IFluidHandler.FluidAction.EXECUTE));
        assertEquals(50, tanks.getFluidInTank(0).getAmount());
        assertTrue(tanks.drain(50, IFluidHandler.FluidAction.EXECUTE).isEmpty());
    }

    @Test
    void visualUpdateCannotOverwriteStorageAndFullSingleStillRoundTrips() {
        var hatch = host(MIXED);
        var items = hatch.resources("items");
        var fluid = hatch.resources("fluids");
        assertSame(items.itemCapability(), HatchCapabilities.items(hatch));
        assertSame(fluid.fluids(), HatchCapabilities.fluids(hatch));
        assertNull(HatchCapabilities.energy(hatch));
        assertTrue(items.itemCapability().insertItem(0, new ItemStack(Items.DIAMOND, 32), false).isEmpty());
        fluid.fluids().fill(new FluidStack(Fluids.WATER, 1000), IFluidHandler.FluidAction.EXECUTE);
        assertEquals(15, hatch.comparatorSignal());
        var saved = hatch.saveWithoutMetadata(registries);
        assertTrue(saved.contains("mmcece_items", Tag.TAG_COMPOUND));
        assertTrue(saved.contains("mmcece_fluids", Tag.TAG_COMPOUND));
        assertFalse(saved.contains("mmcece"));
        var copy = host(MIXED);
        saved.putInt("machine_color", 0x662244);
        copy.loadWithComponents(saved, registries);
        var visual = copy.getUpdateTag(registries);
        assertEquals(Set.of("machine_color"), visual.getAllKeys());
        hatch.setLevel(null);
        hatch.handleUpdateTag(visual, registries);
        assertEquals(32, hatch.resources("items").inventory().getStackInSlot(0).getCount());
        assertEquals(1000, copy.resources("fluids").fluidTank().getFluidAmount());
        assertEquals(copy.saveWithoutMetadata(registries), hatch.saveWithoutMetadata(registries));
        var single = host(HatchDefinition.single("single", HatchKind.ITEM_INPUT, TINY));
        assertEquals("main", single.resources().id());
        assertTrue(single.getUpdateTag(registries).contains("mmcece"));
        assertEquals(single.saveWithoutMetadata(registries), single.getUpdateTag(registries));
    }

    @Test
    void combinedSlotsKeepTailExtractOnlyAndOutputReadOnlyAcrossReload() {
        var hatch = host(DUPLEX);
        var live = HatchCapabilities.items(hatch);
        assertEquals(2, live.getSlots());
        var data = hatch.saveWithoutMetadata(registries);
        var inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(1, new ItemStack(Items.DIAMOND, 3));
        data.getCompound("mmcece_items").put("items", inventory.serializeNBT(registries));
        hatch.loadWithComponents(data, registries);
        var view = HatchCapabilities.items(hatch);
        assertEquals(3, view.getSlots());
        assertEquals(3, live.getSlots());
        assertEquals(3, live.getStackInSlot(1).getCount());
        assertThrows(IndexOutOfBoundsException.class, () -> live.getStackInSlot(-1));
        assertThrows(IndexOutOfBoundsException.class, () -> live.getStackInSlot(3));
        var stack = new ItemStack(Items.DIRT, 4);
        assertTrue(view.insertItem(0, stack, false).isEmpty());
        assertTrue(view.extractItem(0, 4, false).isEmpty());
        assertEquals(4, view.insertItem(1, stack, false).getCount());
        assertEquals(3, view.extractItem(1, 3, false).getCount());
        assertFalse(view.isItemValid(1, stack));
        assertEquals(4, view.insertItem(2, stack, false).getCount());
        hatch.resources("out").inventory().setStackInSlot(0, stack.copy());
        assertEquals(4, view.extractItem(2, 4, true).getCount());
        assertEquals(4, view.extractItem(2, 4, false).getCount());
        assertTrue(view.getStackInSlot(2).isEmpty());
        assertEquals(4, view.getStackInSlot(0).getCount());
    }

    @Test
    void busyInputCannotShiftOutputIntoAnInputSlot() {
        var hatch = host(DUPLEX);
        var input = hatch.resources("items");
        var view = HatchCapabilities.items(hatch);
        hatch.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 5));
        try (var lease = input.items().acquire(input.resourceRevision())) {
            assertEquals(2, view.getSlots());
            assertTrue(view.extractItem(0, 5, false).isEmpty());
            assertEquals(5, view.getStackInSlot(1).getCount());
            lease.resolve(false);
        }
        assertEquals(5, view.getStackInSlot(1).getCount());
    }

    @Test
    void oneAllowancePerHostAndDirectionalFacesEvenAcrossTicks() {
        var hatch = host(DUPLEX);
        var schedule = new HatchAutoTransfer.Schedule(hatch.hatchChannels());
        var input = hatch.resources("items");
        var output = hatch.resources("out");
        for (long tick = 0; tick < 10; tick++) {
            assertSame(tick % 2 == 0 ? input : output, schedule.claim(tick).hatch());
            assertNull(schedule.claim(tick));
            for (var face : Direction.values()) {
                assertNotEquals(HatchAutoTransfer.enabled(input, face), HatchAutoTransfer.enabled(output, face));
            }
        }
        assertTrue(output.configuration().setAutoIoMask(0));
        assertEquals(63, HatchAutoTransfer.effectiveMask(input));
        assertSame(input, schedule.claim(10).hatch());
        assertSame(input, schedule.claim(11).hatch());
        assertTrue(input.configuration().setAutoIoMask(0));
        assertNull(schedule.claim(12));
        assertTrue(HatchCapabilities.items(hatch).insertItem(0, new ItemStack(Items.STONE), false).isEmpty());
    }

    @Test
    void liveScheduleTransfersToDifferentPeersWithoutReturningExportedStacks() {
        var hatch = host(DUPLEX);
        var level = (ServerLevel) hatch.getLevel();
        var source = new ItemStackHandler(1);
        var destination = new ItemStackHandler(1);
        source.setStackInSlot(0, new ItemStack(Items.DIAMOND, 7));
        hatch.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 9));
        when(level.hasChunkAt(BlockPos.ZERO.below())).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO.above())).thenReturn(true);
        when(level.getCapability(Capabilities.ItemHandler.BLOCK, BlockPos.ZERO.below(), Direction.UP)).thenReturn(source);
        when(level.getCapability(Capabilities.ItemHandler.BLOCK, BlockPos.ZERO.above(), Direction.DOWN)).thenReturn(destination);
        when(level.getGameTime()).thenReturn(1L);
        hatch.serverTick();
        hatch.serverTick();
        assertEquals(7, hatch.resources("items").inventory().getStackInSlot(0).getCount());
        assertTrue(destination.getStackInSlot(0).isEmpty());
        when(level.getGameTime()).thenReturn(2L);
        hatch.serverTick();
        assertEquals(9, destination.getStackInSlot(0).getCount());
        hatch.resources("items").inventory().setStackInSlot(0, ItemStack.EMPTY);
        when(level.getGameTime()).thenReturn(100L);
        hatch.serverTick();
        assertEquals(9, destination.getStackInSlot(0).getCount());
        assertTrue(hatch.resources("items").inventory().getStackInSlot(0).isEmpty());
    }

    @Test
    void damagedSecondaryTankOnlyDisablesItsOwnAutoIoDeclaration() {
        var definition = HatchBuilder.create("water").fluidInput("in", 2000, 2).fluidInput("other", 2000).build();
        var hatch = host(definition);
        var raw = damageChannel(hatch, "in_2");
        var settings = hatch.resources("in").configuration();
        long revision = settings.autoIoRevision();
        var plan = HatchItemSlots.capture(hatch).plan();
        var server = HatchMenuModules.combined(1, plan, hatch, groupViewer(hatch));
        var client = HatchMenuModules.view(plan, definition, syncedRegistries);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        assertEquals(new BooleanValue(false), client.get("io_in.editable"));
        assertEquals(new BooleanValue(true), client.get("io_other.editable"));
        var data = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.UP, true));
        var io = client.descriptors().stream().filter(d -> d.instanceId().equals("io_in")).findFirst().orElseThrow();
        var request = client.request(io.moduleIndex(), HatchMenuModules.SET_FACE, data);
        assertEquals(MenuModulePayloads.ResultCode.REJECTED, server.apply(request, 2).code());
        assertFalse(settings.setAutoIoEnabled(Direction.UP, true, revision));
        assertEquals(revision, settings.autoIoRevision());
        assertEquals(0, settings.autoIoMask());
        assertEquals(raw, hatch.saveWithoutMetadata(registries).get("mmcece_in_2"));
    }

    @Test
    void autoIoEditabilityFollowsTemporaryTankLocksWithoutChangingTheFaceRevision() {
        var definition = HatchBuilder.create("water").fluidInput("in", 2000, 2).build();
        var hatch = host(definition);
        var plan = HatchItemSlots.capture(hatch).plan();
        var server = HatchMenuModules.combined(1, plan, hatch, groupViewer(hatch));
        var client = HatchMenuModules.view(plan, definition, syncedRegistries);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        assertEquals(new BooleanValue(true), client.get("io_in.editable"));
        var settings = hatch.resources("in").configuration();
        long revision = settings.autoIoRevision();
        var second = hatch.resources("in_2");
        try (var lease = second.fluids().acquire(second.resourceRevision(), 0)) {
            server.broadcast(2, client::accept);
            assertEquals(new BooleanValue(false), client.get("io_in.editable"));
            assertFalse(settings.setAutoIoEnabled(Direction.UP, true, revision));
            lease.resolve(false);
        }
        server.broadcast(3, client::accept);
        assertEquals(new BooleanValue(true), client.get("io_in.editable"));
        assertEquals(revision, settings.autoIoRevision());
        assertTrue(settings.setAutoIoEnabled(Direction.UP, true, revision));
        assertTrue(second.configuration().autoIoEnabled(Direction.UP));
    }

    @Test
    void hundredTankInputsRoundTripTheirLastSlotsAndSharedGroup() {
        var definition = HatchBuilder.create("quad_input_hatch")
                .fluidInput("fluid", 100000, 100)
                .itemInput("items", 64)
                .chemicalInput("chemical", 100000, 100)
                .energyInput("energy", 1000000, 100).build();
        assertEquals(202, definition.channels().size());
        assertEquals(List.of("fluid", "items", "chemical", "energy"), List.copyOf(definition.displayGroups().keySet()));
        var hatch = host(definition);
        var slots = HatchItemSlots.capture(hatch);
        assertEquals(64, slots.count());
        assertEquals(100000, hatch.resources("fluid_100").fluids().fill(new FluidStack(Fluids.WATER, 100000), IFluidHandler.FluidAction.EXECUTE));
        assertTrue(hatch.inputGroup().configureInputGroup(7, 0));
        var viewer = mock(ServerPlayer.class);
        var level = (ServerLevel) hatch.getLevel();
        when(viewer.level()).thenReturn(level);
        when(viewer.mayBuild()).thenReturn(true);
        when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
        var server = HatchMenuModules.combined(3, slots.plan(), hatch, viewer);
        var client = HatchMenuModules.view(slots.plan(), definition, syncedRegistries);
        assertEquals(205, client.descriptors().size());
        assertEquals(List.of("io_fluid", "io_items", "io_chemical"), client.descriptors().stream()
                .map(descriptor -> descriptor.instanceId()).filter(id -> id.startsWith("io_")).toList());
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MenuModulePayloads.OPEN_CODEC.encode(buffer, server.open());
            client.accept(MenuModulePayloads.OPEN_CODEC.decode(buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
        for (int tick = 1; tick <= 4; tick++) {
            server.broadcast(tick, client::accept);
        }
        assertEquals(100000, client.integer("gauge_fluid_100.amount"));
        assertEquals(0, client.integer("gauge_fluid.amount"));
        assertEquals(100000, client.integer("gauge_chemical_100.capacity"));
        assertEquals(1000000, client.integer("gauge_energy.capacity"));
        assertEquals(7, client.integer("input_group.value"));
        var data = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.UP, true));
        assertEquals("io_chemical", client.descriptors().get(103).instanceId());
        assertEquals(MenuModulePayloads.ResultCode.OK, server.apply(client.request(103, HatchMenuModules.SET_FACE, data), 5).code());
        server.broadcast(6, client::accept);
        assertEquals(2, client.integer("io_chemical.mask"));
        assertEquals(0, client.integer("io_fluid.mask"));
        assertEquals(63, client.integer("io_items.mask"));
        assertSame(hatch.resources("chemical").configuration(), hatch.resources("chemical_100").configuration());
        assertTrue(HatchAutoTransfer.enabled(hatch.resources("chemical_100"), Direction.UP));
        assertFalse(hatch.resources("chemical_100").configuration().setAutoIoEnabled(Direction.UP, false, 0));
        var copy = host(definition);
        var saved = hatch.saveWithoutMetadata(registries);
        assertEquals(2, saved.getCompound("mmcece_chemical").getInt("auto_io_faces"));
        assertFalse(saved.getCompound("mmcece_chemical_100").contains("auto_io_faces"));
        copy.loadWithComponents(saved, registries);
        assertEquals(100000, copy.resources("fluid_100").displayContents().amount());
        assertEquals(2, copy.resources("chemical_100").configuration().autoIoMask());
        assertEquals(1, copy.resources("chemical").configuration().autoIoRevision());
    }

    @Test
    void allFacesReachSouthAndUpWithoutWaitingForOneHundredTanks() {
        var hatch = host(HatchBuilder.create("quad").fluidInput("water", 100000, 100)
                .itemInput("items", 64).chemicalInput("gas", 100000, 100).energyInput("energy", 1000000, 100).build());
        var schedule = new HatchAutoTransfer.Schedule(hatch.hatchChannels());
        assertTrue(hatch.resources("water").configuration().setAutoIoMask(63));
        assertTrue(hatch.resources("gas").configuration().setAutoIoMask(63));
        var water = hatch.resources("water");
        water.fluids().fill(new FluidStack(Fluids.WATER, 100000), IFluidHandler.FluidAction.EXECUTE);
        try (var lease = hatch.resources("gas").chemicals().acquire(hatch.resources("gas").resourceRevision(), 0)) {
            for (int i = 0; i < 12; i++) {
                var fluid = schedule.claim(4L * i);
                assertNull(schedule.claim(4L * i));
                assertSame(hatch.resources("items"), schedule.claim(4L * i + 1).hatch());
                var chemical = schedule.claim(4L * i + 2);
                var energy = schedule.claim(4L * i + 3);
                assertSame(hatch.resources("energy"), energy.hatch());
                assertEquals(HatchConfigurationState.ALL_AUTO_IO_FACES, energy.mask());
                int tank = 2 + i / 6;
                assertSame(hatch.resources("water_" + tank), fluid.hatch());
                assertSame(hatch.resources("gas_" + tank), chemical.hatch());
                assertEquals(1 << (i % 6), fluid.mask());
                assertEquals(fluid.mask(), chemical.mask());
            }
            lease.resolve(false);
        }
    }

    @Test
    void sharedFacesPullAndPushThroughTheSecondFluidTankAndStopTogether() {
        var hatch = host(HatchBuilder.create("water").fluidInput("in", 2000, 2).fluidOutput("out", 2000, 2).build());
        var level = (ServerLevel) hatch.getLevel();
        var source = new FluidTank(4000);
        var destination = new FluidTank(4000);
        source.fill(new FluidStack(Fluids.WATER, 4000), IFluidHandler.FluidAction.EXECUTE);
        when(level.hasChunkAt(BlockPos.ZERO.below())).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO.above())).thenReturn(true);
        when(level.getCapability(Capabilities.FluidHandler.BLOCK, BlockPos.ZERO.below(), Direction.UP)).thenReturn(source);
        when(level.getCapability(Capabilities.FluidHandler.BLOCK, BlockPos.ZERO.above(), Direction.DOWN)).thenReturn(destination);
        var lastOutput = hatch.resources("out_2");
        try (var lease = lastOutput.fluids().acquire(lastOutput.resourceRevision(), 0)) {
            lease.replacePrepared(new FluidStack(Fluids.LAVA, 1500));
            lease.resolve(true);
            lease.publish();
        }
        var pull = hatch.resources("in").configuration();
        var push = hatch.resources("out").configuration();
        assertTrue(pull.setAutoIoEnabled(Direction.DOWN, true));
        assertTrue(push.setAutoIoEnabled(Direction.UP, true));
        for (long tick = 1; tick <= 4; tick++) {
            when(level.getGameTime()).thenReturn(tick);
            hatch.serverTick();
        }
        assertEquals(1000, hatch.resources("in").fluidTank().getFluidAmount());
        assertEquals(1000, hatch.resources("in_2").fluidTank().getFluidAmount());
        assertEquals(0, lastOutput.fluidTank().getFluidAmount());
        assertTrue(pull.setAutoIoEnabled(Direction.DOWN, false));
        assertTrue(push.setAutoIoEnabled(Direction.UP, false));
        for (long tick = 5; tick <= 8; tick++) {
            when(level.getGameTime()).thenReturn(tick);
            hatch.serverTick();
        }
        assertEquals(2000, source.getFluidAmount());
        assertEquals(1500, destination.getFluidAmount());
        assertEquals(Fluids.LAVA, destination.getFluid().getFluid());
    }

    @Test
    void explicitTankBeforeHeadCannotOverwriteSharedFacesOnLoad() {
        var spec = new HatchSpec(HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst(), false);
        var definition = HatchBuilder.create("water")
                .channel(new HatchChannelSpec("spare", spec, "extra", "in"))
                .channel("in", spec, "main").build();
        var hatch = host(definition);
        var spare = hatch.resources("spare");
        assertSame(hatch.resources("in").configuration(), spare.configuration());
        assertTrue(spare.configuration().setAutoIoMask(4));
        assertEquals(50, spare.fluids().fill(new FluidStack(Fluids.WATER, 50), IFluidHandler.FluidAction.EXECUTE));
        var saved = hatch.saveWithoutMetadata(registries);
        saved.getCompound("extra").putInt("auto_io_faces", 8);
        var copy = host(definition);
        copy.loadWithComponents(saved, registries);
        assertEquals(4, HatchAutoTransfer.effectiveMask(copy.resources("spare")));
        assertEquals(50, copy.resources("spare").fluidTank().getFluidAmount());
        assertFalse(copy.saveWithoutMetadata(registries).getCompound("extra").contains("auto_io_faces"));
        saved.getCompound("extra").putInt("schema", 99);
        copy.loadWithComponents(saved, registries);
        assertEquals(0, HatchAutoTransfer.effectiveMask(copy.resources("spare")));
        assertEquals(4, HatchAutoTransfer.effectiveMask(copy.resources("in")));
        assertEquals(saved.getCompound("extra"), copy.saveWithoutMetadata(registries).getCompound("extra"));
    }

    @Test
    void chemicalAdapterReceivesEachTankWithTheDirectionOfItsDeclaration() {
        var hatch = host(HatchBuilder.create("gas").chemicalInput("in", 1000, 2).chemicalOutput("out", 1000, 2).build());
        var level = (ServerLevel) hatch.getLevel();
        when(level.hasChunkAt(BlockPos.ZERO.below())).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO.above())).thenReturn(true);
        assertTrue(hatch.resources("in").configuration().setAutoIoEnabled(Direction.DOWN, true));
        assertTrue(hatch.resources("out").configuration().setAutoIoEnabled(Direction.UP, true));
        stockChemical(hatch.resources("out"));
        stockChemical(hatch.resources("out_2"));
        try (var platform = mockStatic(ChemicalPlatform.class)) {
            for (long tick = 1; tick <= 4; tick++) {
                when(level.getGameTime()).thenReturn(tick);
                hatch.serverTick();
            }
            platform.verify(() -> ChemicalPlatform.transferAdjacent(level, hatch.resources("in"), BlockPos.ZERO.below(), Direction.DOWN, 0));
            platform.verify(() -> ChemicalPlatform.transferAdjacent(level, hatch.resources("in_2"), BlockPos.ZERO.below(), Direction.DOWN, 0));
            platform.verify(() -> ChemicalPlatform.transferAdjacent(level, hatch.resources("out"), BlockPos.ZERO.above(), Direction.UP, 0));
            platform.verify(() -> ChemicalPlatform.transferAdjacent(level, hatch.resources("out_2"), BlockPos.ZERO.above(), Direction.UP, 0));
            platform.verifyNoMoreInteractions();
        }
    }

    private static void stockChemical(ResourceHatchComponent output) {
        try (var lease = output.chemicals().acquire(output.resourceRevision(), 0)) {
            assertTrue(lease.fillExact(new ChemicalStackData(ResourceLocation.parse("mekanism:hydrogen"), 1000)));
            lease.resolve(true);
            lease.publish();
        }
    }

    @Test
    void groupedTransfersRotateThroughTanksAndKeepSeparateDeclarationsIndependent() {
        var definition = HatchBuilder.create("tanks").fluidInput("in", 1000, 2).fluidInput("in_3", 1000, 2)
                .fluidOutput("out", 1000, 2).chemicalOutput("gas", 1000, 2).build();
        var hatch = host(definition);
        var input = hatch.resources("in");
        var second = hatch.resources("in_2");
        var other = hatch.resources("in_3");
        var output = hatch.resources("out");
        var gas = hatch.resources("gas");
        var schedule = new HatchAutoTransfer.Schedule(hatch.hatchChannels());
        assertTrue(input.configuration().setAutoIoMask(3));
        assertSame(input, schedule.claim(1).hatch());
        assertNull(schedule.claim(1));
        assertSame(input, schedule.claim(2).hatch());
        assertSame(second, schedule.claim(3).hatch());
        assertEquals(0, HatchAutoTransfer.effectiveMask(other));
        try (var lease = second.fluids().acquire(second.resourceRevision(), 0)) {
            assertFalse(input.configuration().setAutoIoMask(0));
            assertTrue(output.configuration().setAutoIoMask(3));
            assertTrue(gas.configuration().setAutoIoMask(4));
            lease.resolve(false);
            lease.publish();
        }
        assertEquals(1, HatchAutoTransfer.effectiveMask(second));
        assertEquals(2, HatchAutoTransfer.effectiveMask(hatch.resources("out_2")));
        assertEquals(4, HatchAutoTransfer.effectiveMask(hatch.resources("gas_2")));
        assertTrue(second.configuration().setAutoIoMask(0));
        assertEquals(0, HatchAutoTransfer.effectiveMask(input));
        assertEquals(3, HatchAutoTransfer.effectiveMask(output));
        assertNull(schedule.claim(4));
        for (var member : List.of(output, hatch.resources("out_2"))) {
            try (var lease = member.fluids().acquire(member.resourceRevision(), 0)) {
                lease.replacePrepared(new FluidStack(Fluids.WATER, 1000));
                lease.resolve(true);
                lease.publish();
            }
        }
        stockChemical(gas);
        stockChemical(hatch.resources("gas_2"));
        assertSame(output, schedule.claim(5).hatch());
        assertSame(gas, schedule.claim(6).hatch());
        assertSame(output, schedule.claim(7).hatch());
        assertSame(hatch.resources("gas_2"), schedule.claim(8).hatch());
        assertSame(hatch.resources("out_2"), schedule.claim(9).hatch());
    }

    private static void replaceFluid(ResourceHatchComponent channel, FluidStack stack) {
        try (var lease = channel.fluids().acquire(channel.resourceRevision(), 0)) {
            lease.replacePrepared(stack);
            lease.resolve(true);
            lease.publish();
        }
    }

    @Test
    void oversizedFluidDisplayKeepsAmountAndRecoversOnReplacement() {
        var hatch = host(MIXED);
        var plan = HatchItemSlots.capture(hatch).plan();
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(hatch.getLevel());
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED, syncedRegistries);
        client.accept(server.open());
        var channel = hatch.resources("fluids");
        var water = new FluidStack(Fluids.WATER, 500);
        water.set(DataComponents.CUSTOM_NAME, Component.literal("x".repeat(9000)));
        replaceFluid(channel, water);
        server.broadcast(1, client::accept);
        assertEquals(500, client.integer("gauge_fluids.amount"));
        assertEquals("minecraft:water", client.get("gauge_fluids.resource").text());
        assertTrue(assertInstanceOf(FluidValue.class, client.get("gauge_fluids.fluid")).value().isEmpty());
        replaceFluid(channel, new FluidStack(Fluids.WATER, 500));
        server.broadcast(2, client::accept);
        assertFalse(assertInstanceOf(FluidValue.class, client.get("gauge_fluids.fluid")).value().isEmpty());
    }

    @Test
    void combinedGaugePreservesComponentsAndResyncsMissingAmountBase() {
        var hatch = host(MIXED);
        var plan = HatchItemSlots.capture(hatch).plan();
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(hatch.getLevel());
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED, syncedRegistries);
        client.accept(server.open());
        var channel = hatch.resources("fluids");
        var water = new FluidStack(Fluids.WATER, 500);
        water.set(DataComponents.DYED_COLOR, new DyedItemColor(0xff0000, false));
        assertEquals(500, channel.fluids().fill(water, IFluidHandler.FluidAction.EXECUTE));
        server.broadcast(1, client::accept);
        String key = "gauge_fluids.fluid";
        var first = assertInstanceOf(FluidValue.class, client.get(key)).value();
        assertTrue(FluidStack.isSameFluidSameComponents(water, first));
        assertEquals(1, first.getAmount());
        water.set(DataComponents.DYED_COLOR, new DyedItemColor(0x00ff00, false));
        replaceFluid(channel, water.copy());
        server.broadcast(2, update -> {
            assertTrue(update.fullSnapshot());
            assertNull(client.accept(update));
        });
        var second = assertInstanceOf(FluidValue.class, client.get(key)).value();
        assertFalse(FluidStack.isSameFluidSameComponents(first, second));
        assertTrue(FluidStack.isSameFluidSameComponents(water, second));
        assertEquals(500, client.integer("gauge_fluids.amount"));
        second.remove(DataComponents.DYED_COLOR);
        var updates = new ArrayList<MenuModulePayloads.ModuleStateUpdate>();
        replaceFluid(channel, water.copyWithAmount(400));
        server.broadcast(3, updates::add);
        assertFalse(updates.getFirst().fullSnapshot());
        assertNull(client.accept(updates.getFirst()));
        assertEquals(400, client.integer("gauge_fluids.amount"));
        assertTrue(FluidStack.isSameFluidSameComponents(water, assertInstanceOf(FluidValue.class, client.get(key)).value()));
        replaceFluid(channel, water.copyWithAmount(300));
        server.broadcast(4, updates::add);
        replaceFluid(channel, water.copyWithAmount(200));
        server.broadcast(5, updates::add);
        var request = client.accept(updates.getLast());
        assertNotNull(request);
        assertTrue(server.resync(request, 6));
        server.broadcast(6, client::accept);
        assertEquals(200, client.integer("gauge_fluids.amount"));
        assertTrue(FluidStack.isSameFluidSameComponents(water, assertInstanceOf(FluidValue.class, client.get(key)).value()));
        replaceFluid(channel, FluidStack.EMPTY);
        server.broadcast(7, client::accept);
        assertTrue(assertInstanceOf(FluidValue.class, client.get(key)).value().isEmpty());
    }

    @Test
    void combinedGaugeTracksFluidIdentityEvenWhenAmountStaysTheSame() {
        var hatch = host(MIXED);
        var plan = HatchItemSlots.capture(hatch).plan();
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(hatch.getLevel());
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED, syncedRegistries);
        client.accept(server.open());
        assertEquals(3, client.descriptors().get(1).moduleVersion());
        server.broadcast(1, client::accept);
        assertEquals("", client.get("gauge_fluids.resource").text());
        var channel = hatch.resources("fluids");
        channel.fluids().fill(new FluidStack(Fluids.WATER, 500), IFluidHandler.FluidAction.EXECUTE);
        server.broadcast(2, client::accept);
        assertEquals("minecraft:water", client.get("gauge_fluids.resource").text());
        assertEquals("fluids", client.get("gauge_fluids.label").text());
        assertEquals(500, client.integer("gauge_fluids.amount"));
        server.broadcast(3, update -> fail("unchanged gauge"));
        try (var lease = channel.fluids().acquire(channel.resourceRevision(), 0)) {
            lease.replacePrepared(new FluidStack(Fluids.LAVA, 500));
            lease.resolve(true);
            lease.publish();
        }
        server.broadcast(4, client::accept);
        assertEquals("minecraft:lava", client.get("gauge_fluids.resource").text());
        try (var lease = channel.fluids().acquire(channel.resourceRevision(), 0)) {
            lease.replacePrepared(FluidStack.EMPTY);
            lease.resolve(true);
            lease.publish();
        }
        server.broadcast(5, client::accept);
        assertEquals("", client.get("gauge_fluids.resource").text());
        assertEquals(0, client.integer("gauge_fluids.amount"));
    }

    @Test
    void liveModulesRejectStaleFaceActionsAndNeverModifyTheOtherInput() {
        var hatch = host(MIXED);
        var viewer = mock(ServerPlayer.class);
        var level = (ServerLevel) hatch.getLevel();
        when(viewer.level()).thenReturn(level);
        when(viewer.mayBuild()).thenReturn(true);
        when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
        var plan = HatchItemSlots.capture(hatch).plan();
        assertEquals(List.of("io_items", "gauge_fluids", "io_fluids", "input_group"), HatchModuleLayout.of(MIXED).descriptors().stream().map(d -> d.instanceId()).toList());
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED, syncedRegistries);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        assertEquals(1000, client.integer("gauge_fluids.capacity"));
        assertEquals(63, client.integer("io_items.mask"));
        var data = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.UP, true));
        var request = client.request(2, HatchMenuModules.SET_FACE, data);
        var result = server.apply(request, 1);
        assertEquals(MenuModulePayloads.ResultCode.OK, result.code());
        client.accept(result);
        var stale = client.request(2, HatchMenuModules.SET_FACE, data);
        assertEquals(MenuModulePayloads.ResultCode.CONFLICT, server.apply(stale, 1).code());
        server.broadcast(2, client::accept);
        assertEquals(2, client.integer("io_fluids.mask"));
        assertEquals(63, client.integer("io_items.mask"));
        assertEquals(0, hatch.inputGroup().revision());
        assertEquals(-1, client.integer("input_group.value"));
        assertTrue(hatch.inputGroup().configureInputGroup(7, 0));
        server.broadcast(3, client::accept);
        assertEquals(7, client.integer("input_group.value"));
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(null);
        assertEquals(MenuModulePayloads.ResultCode.REJECTED, server.apply(client.request(2, HatchMenuModules.SET_FACE, data), 4).code());
    }

    @Test
    void itemOpeningUsesTheOriginalBytesAndNeverSharesTheMenuInventoryWithTheReader() throws ReflectiveOperationException {
        var single = host(HatchDefinition.single("single", HatchKind.ITEM_INPUT, TINY));
        var combined = host(DUPLEX);
        var stack = new ItemStack(Items.DIRT, 3);
        for (var hatch : List.of(single, combined)) {
            boolean one = hatch == single;
            var viewer = groupViewer(hatch);
            var original = itemMenu(hatch, viewer);
            assertTrue(original.stillValid(viewer));
            var saved = hatch.saveWithoutMetadata(registries);
            var retained = new ItemStackHandler(2);
            retained.setStackInSlot(1, new ItemStack(Items.DIAMOND, 5));
            var key = one ? "mmcece" : "mmcece_items";
            saved.getCompound(key).put("items", retained.serializeNBT(registries));
            hatch.loadWithComponents(saved, registries);
            assertFalse(original.stillValid(viewer));
            if (!one) {
                hatch.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.COAL));
            }
            var server = itemMenu(hatch, viewer);
            hatch.openMenu(viewer);
            ArgumentCaptor<Consumer<RegistryFriendlyByteBuf>> writer = ArgumentCaptor.captor();
            verify(viewer).openMenu(same(hatch), writer.capture());
            var data = new RegistryFriendlyByteBuf(Unpooled.buffer(), syncedRegistries);
            try {
                writer.getValue().accept(data);
                byte[] expected;
                if (one) {
                    expected = new byte[] { 1, 0, 0, 0, 0, 0, 0, 0, 0, 2, 1 };
                } else {
                    expected = new byte[] { 2, 0, 0, 0, 0, 0, 0, 0, 0,
                            2, 5, 'i', 't', 'e', 'm', 's', 2, 1, 3, 'o', 'u', 't', 1, 0 };
                }
                var bytes = new byte[data.readableBytes()];
                data.getBytes(data.readerIndex(), bytes);
                assertArrayEquals(expected, bytes);
                var replica = TestMenuTypes.construct(MachineMenu.HATCH, () -> new MachineHatchMenu(3, new Inventory(viewer), data));
                assertFalse(data.isReadable());
                assertEquals(server.slotPlan(), replica.slotPlan());
                assertEquals(server.combinedSlots(), replica.combinedSlots());
                assertEquals(one ? 2 : 3, replica.hatchSlots());
                assertEquals(one ? 1 : 0, replica.writableSlots());
                assertFalse(replica.legacyLayout());
                assertTrue(replica.getSlot(0).mayPlace(stack));
                assertFalse(replica.getSlot(1).mayPlace(stack));
                assertTrue(replica.getSlot(1).getItem().isEmpty());
                assertEquals(5, server.getSlot(1).getItem().getCount());
                assertFalse(server.getSlot(1).mayPlace(stack));
                replica.getSlot(0).set(stack.copy());
                assertTrue(server.getSlot(0).getItem().isEmpty());
                if (!one) {
                    assertTrue(server.getSlot(2).getItem().is(Items.COAL));
                    assertFalse(server.getSlot(2).mayPlace(stack));
                    assertTrue(replica.getSlot(2).getItem().isEmpty());
                    assertFalse(replica.getSlot(2).mayPlace(stack));
                }
            } finally {
                data.release();
            }
        }
    }

    @Test
    void malformedItemOpeningsFailBeforeAnyMenuCanBind() {
        var single = host(HatchDefinition.single("single", HatchKind.ITEM_INPUT, TINY));
        var combined = host(DUPLEX);
        var fluid = host(HatchDefinition.single("tank", HatchKind.FLUID_INPUT, HatchTier.FLUIDS.getFirst()));
        assertInvalidOpening(fluid, IllegalStateException.class, data -> data.writeVarInt(1).writeBlockPos(BlockPos.ZERO).writeVarInt(1).writeVarInt(1));
        assertInvalidOpening(single, IllegalStateException.class, data -> data.writeVarInt(3));
        assertInvalidOpening(single, IllegalStateException.class, data -> data.writeVarInt(2).writeBlockPos(BlockPos.ZERO));
        assertInvalidOpening(combined, IllegalStateException.class, data -> data.writeVarInt(1).writeBlockPos(BlockPos.ZERO));
        for (var counts : List.of(new int[] { 0, 0 }, new int[] { 1, 0 }, new int[] { 2, 3 }, new int[] { 8193, 1 }, new int[] { 1025, 1025 })) {
            assertInvalidOpening(single, IllegalStateException.class,
                    data -> data.writeVarInt(1).writeBlockPos(BlockPos.ZERO).writeVarInt(counts[0]).writeVarInt(counts[1]));
        }
        assertInvalidOpening(combined, IllegalArgumentException.class, data -> data.writeVarInt(2).writeBlockPos(BlockPos.ZERO)
                .writeVarInt(2).writeUtf("items").writeVarInt(1).writeVarInt(1).writeUtf("items").writeVarInt(1).writeVarInt(1));
        assertInvalidOpening(combined, IllegalArgumentException.class, data -> data.writeVarInt(2).writeBlockPos(BlockPos.ZERO)
                .writeVarInt(1).writeUtf("out").writeVarInt(1).writeVarInt(1));
        assertInvalidOpening(combined, NoSuchElementException.class, data -> data.writeVarInt(2).writeBlockPos(BlockPos.ZERO)
                .writeVarInt(1).writeUtf("missing").writeVarInt(1).writeVarInt(1));
    }

    private static void assertInvalidOpening(MachineHatchBlockEntity hatch, Class<? extends RuntimeException> failure, Consumer<FriendlyByteBuf> writer) {
        var data = new FriendlyByteBuf(Unpooled.buffer());
        try {
            writer.accept(data);
            var inventory = new Inventory(groupViewer(hatch));
            assertThrows(failure, () -> TestMenuTypes.construct(MachineMenu.HATCH, () -> new MachineHatchMenu(3, inventory, data)));
        } finally {
            data.release();
        }
    }

    @Test
    void openingPlanAndRevisionsStayBoundToEachChannel() {
        var hatch = host(DUPLEX);
        var plan = HatchItemSlots.capture(hatch);
        assertTrue(plan.plan().writable(0));
        assertFalse(plan.plan().writable(1));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MachineHatchMenu.writeCombined(buffer, hatch);
            assertEquals(MachineHatchMenu.COMBINED_VERSION, buffer.readVarInt());
            assertEquals(BlockPos.ZERO, buffer.readBlockPos());
            assertEquals(plan, HatchItemSlots.read(DUPLEX, buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
        assertEquals(List.of("io_items", "io_out", "input_group"), HatchModuleLayout.of(DUPLEX).descriptors().stream().map(d -> d.instanceId()).toList());
        var settings = hatch.resources("items").configuration();
        assertTrue(settings.setAutoIoEnabled(Direction.UP, false));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(0, hatch.inputGroup().revision());
        assertTrue(hatch.inputGroup().configureInputGroup(9, 0));
        assertFalse(hatch.inputGroup().configureInputGroup(2, 0));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(1, hatch.inputGroup().revision());
        assertEquals(0, hatch.resources("out").configuration().autoIoRevision());
    }

    @Test
    void combinedSlotPlanRejectsRuntimeCapacityBeyondContainerLimit() {
        var builder = HatchBuilder.create("large");
        var sizes = new java.util.LinkedHashMap<String, HatchItemSlots.Size>();
        for (int i = 0; i < 32; i++) {
            String id = "items_" + i;
            builder = builder.itemInput(id, TINY);
            sizes.put(id, new HatchItemSlots.Size(1024, 1024));
        }

        var definition = builder.build();
        assertThrows(IllegalArgumentException.class, () -> HatchItemSlots.create(definition, sizes));
        sizes.put("items_31", new HatchItemSlots.Size(987, 987));
        assertEquals(Short.MAX_VALUE - 36, HatchItemSlots.create(definition, sizes).count());
    }
}
