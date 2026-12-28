package com.lw.modularmachine.machine.component;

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
import com.lw.modularmachine.menu.hatch.GroupInputMenu;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.hatch.GroupInputPayloads;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidUtil;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.IFluidHandlerItem;
import net.neoforged.neoforge.items.ItemStackHandler;
import net.neoforged.neoforge.registries.DeferredHolder;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MultiChannelHostAndCapabilitiesTest {

    private static final HatchTier TINY = HatchTier.ITEMS.getFirst();
    private static final HatchBuilder INPUT = HatchBuilder.create("combo").itemInput("items", TINY);
    private static final HatchDefinition MIXED = INPUT.fluidInput("fluids", HatchTier.FLUIDS.get(2)).build();
    private static final HatchDefinition DUPLEX = INPUT.itemOutput("out", TINY).build();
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

    private static MachineHatchBlockEntity host(HatchDefinition definition) {
        var host = new MachineHatchBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
        var level = mock(ServerLevel.class);
        var server = mock(MinecraftServer.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(host);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(Blocks.CHEST.defaultBlockState());
        host.setLevel(level);
        return host;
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
        var client = HatchMenuModules.view(plan, hatch.definition());
        client.accept(server.open());
        server.broadcast(1, client::accept);
        var group = HatchMenuModules.descriptors(hatch.definition()).stream()
                .filter(d -> HatchMenuModules.INPUT_GROUP.equals(d.instanceId())).findFirst().orElseThrow();
        var data = HatchMenuModules.GROUP.encodeAction(HatchMenuModules.ACTIVATE, true);
        return server.apply(client.request(group.moduleIndex(), HatchMenuModules.ACTIVATE, data), 1).code();
    }

    private static GroupInputMenu groupMenu(MachineHatchBlockEntity hatch, ServerPlayer viewer) throws ReflectiveOperationException {
        // Vanilla bootstrap has no mod registration event. Supply only the menu type during construction.
        var type = MachineRegistries.GROUP_INPUT_MENU;
        var holder = DeferredHolder.class.getDeclaredField("holder");
        holder.setAccessible(true);
        var previous = holder.get(type);
        try {
            holder.set(type, Holder.direct(MenuType.GENERIC_9x1));
            var menu = new GroupInputMenu(4, new Inventory(viewer), hatch);
            viewer.containerMenu = menu;
            return menu;
        } finally {
            holder.set(type, previous);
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
        var data = hatch.saveWithoutMetadata(registries);
        var inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(1, new ItemStack(Items.DIAMOND, 3));
        data.getCompound("mmcece_items").put("items", inventory.serializeNBT(registries));
        hatch.loadWithComponents(data, registries);
        var view = HatchCapabilities.items(hatch);
        assertEquals(3, view.getSlots());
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
            assertSame(tick % 2 == 0 ? input : output, schedule.claim(tick));
            assertNull(schedule.claim(tick));
            for (var face : Direction.values()) {
                assertNotEquals(HatchAutoTransfer.enabled(input, face), HatchAutoTransfer.enabled(output, face));
            }
        }
        assertTrue(output.configuration().setAutoIoMask(0));
        assertEquals(63, HatchAutoTransfer.effectiveMask(input));
        assertSame(input, schedule.claim(10));
        assertSame(input, schedule.claim(11));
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
    void liveModulesRejectStaleFaceActionsAndNeverModifyTheOtherInput() {
        var hatch = host(MIXED);
        var viewer = mock(ServerPlayer.class);
        var level = (ServerLevel) hatch.getLevel();
        when(viewer.level()).thenReturn(level);
        when(viewer.mayBuild()).thenReturn(true);
        when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
        var plan = HatchItemSlots.capture(hatch).plan();
        assertEquals(List.of("io_items", "gauge_fluids", "io_fluids", "input_group"), HatchMenuModules.descriptors(MIXED).stream().map(d -> d.instanceId()).toList());
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED);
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
        assertEquals(List.of("io_items", "io_out", "input_group"), HatchMenuModules.descriptors(DUPLEX).stream().map(d -> d.instanceId()).toList());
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
