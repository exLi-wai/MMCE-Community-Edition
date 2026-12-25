package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.blockentity.mmcece.MachinePortBlockEntity;
import com.lw.modularmachine.menu.port.MachinePortMenu;
import com.lw.modularmachine.menu.port.PortItemSlots;
import com.lw.modularmachine.menu.port.PortMenuModules;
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
    private static final PortBuilder INPUT = PortBuilder.create("combo").itemInput("items", TINY);
    private static final PortDefinition MIXED = INPUT.fluidInput("fluids", HatchTier.FLUIDS.get(2)).build();
    private static final PortDefinition DUPLEX = INPUT.itemOutput("out", TINY).build();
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

    private static MachinePortBlockEntity host(PortDefinition definition) {
        var host = new MachinePortBlockEntity(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState(), definition);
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
    void eightShortcutsBranchAndPreserveIds() {
        var fluid = HatchTier.FLUIDS.getFirst();
        var energy = HatchTier.ENERGY.getFirst();
        var chemical = HatchTier.CHEMICALS.getFirst();
        var all = INPUT.itemOutput("out", TINY).fluidInput("cold", fluid).fluidOutput("hot", fluid)
                .energyInput("power", energy).energyOutput("supply", energy)
                .chemicalInput("feed", chemical).chemicalOutput("gas", chemical).build();
        assertTrue(INPUT.build().hasSingleChannel());
        assertEquals(List.of(PortKind.values()), all.channels().stream().map(c -> c.spec().kind()).toList());
        var port = host(all);
        assertEquals(List.of("items", "out", "cold", "hot", "power", "supply", "feed", "gas"), port.portChannels().stream().map(PortChannel::id).toList());
        assertSame(port, port.resources("gas").owner());
        assertThrows(UnsupportedOperationException.class, () -> port.portChannels().clear());
        assertThrows(IllegalStateException.class, port::resources);
        assertThrows(IllegalArgumentException.class, () -> port.resources("missing"));
        var power = PortCapabilities.energy(port);
        assertTrue(power.canReceive());
        assertTrue(power.canExtract());
        assertEquals(64, power.receiveEnergy(64, false));
        assertEquals(64, port.resources("power").energy().stored());
        assertEquals(0, power.extractEnergy(64, false));
        var tanks = PortCapabilities.fluids(port);
        assertEquals(2, tanks.getTanks());
        assertEquals(50, tanks.fill(new FluidStack(Fluids.WATER, 50), net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE));
        assertEquals(50, tanks.getFluidInTank(0).getAmount());
        assertTrue(tanks.drain(50, net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE).isEmpty());
    }

    @Test
    void visualUpdateCannotOverwriteStorageAndFullSingleStillRoundTrips() {
        var port = host(MIXED);
        var items = port.resources("items");
        var fluid = port.resources("fluids");
        assertSame(items.itemCapability(), PortCapabilities.items(port));
        assertSame(fluid.fluids(), PortCapabilities.fluids(port));
        assertNull(PortCapabilities.energy(port));
        assertTrue(items.itemCapability().insertItem(0, new ItemStack(Items.DIAMOND, 32), false).isEmpty());
        fluid.fluids().fill(new FluidStack(Fluids.WATER, 1000), net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        assertEquals(15, port.comparatorSignal());
        var saved = port.saveWithoutMetadata(registries);
        assertTrue(saved.contains("mmcece_items", Tag.TAG_COMPOUND));
        assertTrue(saved.contains("mmcece_fluids", Tag.TAG_COMPOUND));
        assertFalse(saved.contains("mmcece"));
        var copy = host(MIXED);
        saved.putInt("machine_color", 0x662244);
        copy.loadWithComponents(saved, registries);
        var visual = copy.getUpdateTag(registries);
        assertEquals(Set.of("machine_color"), visual.getAllKeys());
        port.setLevel(null);
        port.handleUpdateTag(visual, registries);
        assertEquals(32, port.resources("items").inventory().getStackInSlot(0).getCount());
        assertEquals(1000, copy.resources("fluids").fluidTank().getFluidAmount());
        assertEquals(copy.saveWithoutMetadata(registries), port.saveWithoutMetadata(registries));
        var single = host(PortDefinition.single("single", PortKind.ITEM_INPUT, TINY));
        assertEquals("main", single.resources().id());
        assertTrue(single.getUpdateTag(registries).contains("mmcece"));
        assertEquals(single.saveWithoutMetadata(registries), single.getUpdateTag(registries));
    }

    @Test
    void combinedSlotsKeepTailExtractOnlyAndOutputReadOnlyAcrossReload() {
        var port = host(DUPLEX);
        var data = port.saveWithoutMetadata(registries);
        var inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(1, new ItemStack(Items.DIAMOND, 3));
        data.getCompound("mmcece_items").put("items", inventory.serializeNBT(registries));
        port.loadWithComponents(data, registries);
        var view = PortCapabilities.items(port);
        assertEquals(3, view.getSlots());
        var stack = new ItemStack(Items.DIRT, 4);
        assertTrue(view.insertItem(0, stack, false).isEmpty());
        assertTrue(view.extractItem(0, 4, false).isEmpty());
        assertEquals(4, view.insertItem(1, stack, false).getCount());
        assertEquals(3, view.extractItem(1, 3, false).getCount());
        assertFalse(view.isItemValid(1, stack));
        assertEquals(4, view.insertItem(2, stack, false).getCount());
        port.resources("out").inventory().setStackInSlot(0, stack.copy());
        assertEquals(4, view.extractItem(2, 4, true).getCount());
        assertEquals(4, view.extractItem(2, 4, false).getCount());
        assertTrue(view.getStackInSlot(2).isEmpty());
        assertEquals(4, view.getStackInSlot(0).getCount());
    }

    @Test
    void busyInputCannotShiftOutputIntoAnInputSlot() {
        var port = host(DUPLEX);
        var input = port.resources("items");
        var view = PortCapabilities.items(port);
        port.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND, 5));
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
        var port = host(DUPLEX);
        var schedule = new PortAutoTransfer.Schedule(port.portChannels());
        var input = port.resources("items");
        var output = port.resources("out");
        for (long tick = 0; tick < 10; tick++) {
            assertSame(tick % 2 == 0 ? input : output, schedule.claim(tick));
            assertNull(schedule.claim(tick));
            for (var face : Direction.values()) {
                assertNotEquals(PortAutoTransfer.enabled(input, face), PortAutoTransfer.enabled(output, face));
            }
        }
        assertTrue(output.configuration().configure(0, null, 0));
        assertEquals(63, PortAutoTransfer.effectiveMask(input));
        assertSame(input, schedule.claim(10));
        assertSame(input, schedule.claim(11));
        assertTrue(input.configuration().configure(0, null, 0));
        assertNull(schedule.claim(12));
        assertTrue(PortCapabilities.items(port).insertItem(0, new ItemStack(Items.STONE), false).isEmpty());
    }

    @Test
    void liveScheduleTransfersToDifferentPeersWithoutReturningExportedStacks() {
        var port = host(DUPLEX);
        var level = (ServerLevel) port.getLevel();
        var source = new ItemStackHandler(1);
        var destination = new ItemStackHandler(1);
        source.setStackInSlot(0, new ItemStack(Items.DIAMOND, 7));
        port.resources("out").inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 9));
        when(level.hasChunkAt(BlockPos.ZERO.below())).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO.above())).thenReturn(true);
        when(level.getCapability(Capabilities.ItemHandler.BLOCK, BlockPos.ZERO.below(), Direction.UP)).thenReturn(source);
        when(level.getCapability(Capabilities.ItemHandler.BLOCK, BlockPos.ZERO.above(), Direction.DOWN)).thenReturn(destination);
        when(level.getGameTime()).thenReturn(1L);
        port.serverTick();
        port.serverTick();
        assertEquals(7, port.resources("items").inventory().getStackInSlot(0).getCount());
        assertTrue(destination.getStackInSlot(0).isEmpty());
        when(level.getGameTime()).thenReturn(2L);
        port.serverTick();
        assertEquals(9, destination.getStackInSlot(0).getCount());
        port.resources("items").inventory().setStackInSlot(0, ItemStack.EMPTY);
        when(level.getGameTime()).thenReturn(100L);
        port.serverTick();
        assertEquals(9, destination.getStackInSlot(0).getCount());
        assertTrue(port.resources("items").inventory().getStackInSlot(0).isEmpty());
    }

    @Test
    void liveModulesRejectStaleFaceActionsAndNeverModifyTheOtherInput() {
        var port = host(MIXED);
        var viewer = mock(ServerPlayer.class);
        var level = (ServerLevel) port.getLevel();
        when(viewer.level()).thenReturn(level);
        when(viewer.mayBuild()).thenReturn(true);
        when(level.mayInteract(viewer, BlockPos.ZERO)).thenReturn(true);
        var plan = PortItemSlots.capture(port).plan();
        var server = PortMenuModules.combined(3, plan, port, viewer);
        var client = PortMenuModules.view(plan, MIXED);
        client.accept(server.open());
        server.broadcast(1, client::accept);
        assertEquals(1000, client.integer("gauge_fluids.capacity"));
        assertEquals(63, client.integer("io_items.mask"));
        var data = PortMenuModules.AUTO_IO.encodeAction(PortMenuModules.SET_FACE, new PortMenuModules.SetFace(Direction.UP, true));
        var request = client.request(3, PortMenuModules.SET_FACE, data);
        var result = server.apply(request, 1);
        assertEquals(MenuModulePayloads.ResultCode.OK, result.code());
        client.accept(result);
        var stale = client.request(3, PortMenuModules.SET_FACE, data);
        assertEquals(MenuModulePayloads.ResultCode.CONFLICT, server.apply(stale, 1).code());
        server.broadcast(2, client::accept);
        assertEquals(2, client.integer("io_fluids.mask"));
        assertEquals(63, client.integer("io_items.mask"));
        assertEquals(0, port.resources("fluids").configuration().groupRevision());
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(null);
        assertEquals(MenuModulePayloads.ResultCode.REJECTED, server.apply(client.request(3, PortMenuModules.SET_FACE, data), 3).code());
    }

    @Test
    void openingPlanAndRevisionsStayBoundToEachChannel() {
        var port = host(DUPLEX);
        var plan = PortItemSlots.capture(port);
        assertTrue(plan.plan().writable(0));
        assertFalse(plan.plan().writable(1));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MachinePortMenu.writeCombined(buffer, port);
            assertEquals(MachinePortMenu.COMBINED_VERSION, buffer.readVarInt());
            assertEquals(BlockPos.ZERO, buffer.readBlockPos());
            assertEquals(plan, PortItemSlots.read(DUPLEX, buffer));
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
        assertEquals(List.of("io_items", "group_items", "io_out"), PortMenuModules.descriptors(DUPLEX).stream().map(d -> d.instanceId()).toList());
        var settings = port.resources("items").configuration();
        assertTrue(settings.setAutoIoEnabled(Direction.UP, false));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(0, settings.groupRevision());
        assertTrue(settings.configureInputGroup(9, 0));
        assertFalse(settings.configureInputGroup(2, 0));
        assertEquals(1, settings.autoIoRevision());
        assertEquals(1, settings.groupRevision());
        assertEquals(0, port.resources("out").configuration().autoIoRevision());
    }
}
