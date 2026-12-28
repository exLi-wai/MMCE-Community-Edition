package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.InputGroupConfigurationData.Family;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.parallel.ParallelConfigurationData;
import com.lw.modularmachine.menu.hatch.HatchItemSlots;
import com.lw.modularmachine.menu.hatch.HatchMenuModules;
import com.lw.modularmachine.menu.hatch.MachineHatchMenu;
import com.lw.modularmachine.network.gui.MenuModulePayloads;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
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
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.items.ItemStackHandler;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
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
    void cardAppliesOnlyCompatibleFieldsFromTheCapturedSnapshot() {
        var player = mock(ServerPlayer.class);
        var source = host(INPUT.build());
        var settings = source.resources().configuration();
        assertTrue(settings.configure(4, 3, settings.groupRevision()));
        var saved = source.copyConfiguration(player).left().orElseThrow();
        assertEquals(ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.ITEM_GROUP, 3), new AutoIoConfigurationData(4)), saved);
        assertTrue(settings.configure(0, 7, settings.groupRevision()));

        var items = host(INPUT.build());
        long oldGroup = items.resources().configuration().groupRevision();
        long oldFaces = items.resources().configuration().autoIoRevision();
        items.pasteConfiguration(player, saved);
        assertEquals(oldGroup + 1, items.resources().configuration().groupRevision());
        assertEquals(oldFaces + 1, items.resources().configuration().autoIoRevision());
        verify(items.getLevel(), times(1)).blockEntityChanged(BlockPos.ZERO);
        assertEquals(4, items.resources().configuration().autoIoMask());
        assertEquals(3, items.resources().configuration().inputGroup());

        var fluids = host(HatchBuilder.create("fluid").fluidInput("in", HatchTier.FLUIDS.getFirst()).build());
        var target = fluids.resources().configuration();
        assertTrue(target.configure(63, 5, target.groupRevision()));
        long revision = target.groupRevision();
        fluids.pasteConfiguration(player, saved);
        assertEquals(4, target.autoIoMask());
        assertEquals(5, target.inputGroup());
        assertEquals(revision, target.groupRevision());

        fluids.pasteConfiguration(player, ConfigurationSnapshot.of(new InputGroupConfigurationData(Family.FLUID_GROUP, -1)));
        assertEquals(-1, target.inputGroup());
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
        assertEquals(-1, compound.resources("items").configuration().inputGroup());

        var items = host(INPUT.build());
        var parallel = new ParallelConfigurationData(12);
        assertEquals(ConfigurationData.incompatible(), items.pasteConfiguration(player, ConfigurationSnapshot.of(parallel)));
        assertEquals(63, items.resources().configuration().autoIoMask());
        assertEquals(-1, items.resources().configuration().inputGroup());
    }

    @Test
    void outputCardCanDisableEveryFaceWithoutChangingTheInputGroup() {
        var player = mock(ServerPlayer.class);
        var output = host(HatchBuilder.create("output").itemOutput("out", TINY).build());
        assertTrue(output.resources().configuration().configure(0, null, 0));
        var saved = output.copyConfiguration(player).left().orElseThrow();
        assertEquals(ConfigurationSnapshot.of(new AutoIoConfigurationData(0)), saved);
        var input = host(INPUT.build());
        var settings = input.resources().configuration();
        assertTrue(settings.configureInputGroup(9, settings.groupRevision()));
        assertEquals(ConfigurationData.feedback("applied_faces"), input.pasteConfiguration(player, saved));
        assertEquals(0, settings.autoIoMask());
        assertEquals(9, settings.inputGroup());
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
        assertTrue(output.configuration().configure(0, null, 0));
        assertEquals(63, HatchAutoTransfer.effectiveMask(input));
        assertSame(input, schedule.claim(10));
        assertSame(input, schedule.claim(11));
        assertTrue(input.configuration().configure(0, null, 0));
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
        var server = HatchMenuModules.combined(3, plan, hatch, viewer);
        var client = HatchMenuModules.view(plan, MIXED);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        assertEquals(1000, client.integer("gauge_fluids.capacity"));
        assertEquals(63, client.integer("io_items.mask"));
        var data = HatchMenuModules.AUTO_IO.encodeAction(HatchMenuModules.SET_FACE, new HatchMenuModules.SetFace(Direction.UP, true));
        var request = client.request(3, HatchMenuModules.SET_FACE, data);
        var result = server.apply(request, 1);
        assertEquals(MenuModulePayloads.ResultCode.OK, result.code());
        client.accept(result);
        var stale = client.request(3, HatchMenuModules.SET_FACE, data);
        assertEquals(MenuModulePayloads.ResultCode.CONFLICT, server.apply(stale, 1).code());
        server.broadcast(2, client::accept);
        assertEquals(2, client.integer("io_fluids.mask"));
        assertEquals(63, client.integer("io_items.mask"));
        assertEquals(0, hatch.resources("fluids").configuration().groupRevision());
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(null);
        assertEquals(MenuModulePayloads.ResultCode.REJECTED, server.apply(client.request(3, HatchMenuModules.SET_FACE, data), 3).code());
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
        assertEquals(List.of("io_items", "group_items", "io_out"), HatchMenuModules.descriptors(DUPLEX).stream().map(d -> d.instanceId()).toList());
        var settings = hatch.resources("items").configuration();
        assertTrue(settings.setAutoIoEnabled(Direction.UP, false));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(0, settings.groupRevision());
        assertTrue(settings.configureInputGroup(9, 0));
        assertFalse(settings.configureInputGroup(2, 0));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(1, settings.groupRevision());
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
