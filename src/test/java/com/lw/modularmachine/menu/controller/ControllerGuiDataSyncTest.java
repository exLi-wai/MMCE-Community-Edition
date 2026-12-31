package com.lw.modularmachine.menu.controller;

import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.controller.ControllerBlueprintInventory;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;
import com.lw.modularmachine.machine.controller.script.ControllerScriptStateOwner;
import com.lw.modularmachine.menu.TestMenuTypes;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.SnapshotPages;
import com.lw.modularmachine.network.gui.MenuModulePayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads;
import com.lw.modularmachine.network.machine.ControllerGuiDataPayloads.Update;
import com.lw.modularmachine.network.machine.FactoryStatusSync;
import com.lw.modularmachine.network.machine.MachinePayloads;
import com.lw.modularmachine.registry.MachineMenu;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControllerGuiDataSyncTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("addon:mill");
    private static final ResourceLocation OTHER = ResourceLocation.parse("addon:other");
    private static final BlockPos POSITION = new BlockPos(4, 5, 6);
    private static final String DATA = "{\"active\":true}";
    private final ControllerScriptStateOwner owner = mock(ControllerScriptStateOwner.class);
    private final ControllerGuiDataSync sync = new ControllerGuiDataSync(3, owner);

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void controller() {
        var level = mock(ServerLevel.class);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(owner.structureLevel()).thenReturn(level);
        when(owner.structurePosition()).thenReturn(POSITION);
        when(owner.structureMachineId()).thenReturn(MACHINE);
    }

    @Test
    void onlyTheMatchingContainerDimensionPositionAndMachineCanReplaceOrClearData() {
        var dimension = Level.OVERWORLD.location();
        var other = new ControllerGuiDataSync(3, owner);
        sync.accept(new Update(3, dimension, POSITION, MACHINE, DATA));
        assertEquals(DATA, sync.customData());
        assertEquals("{}", other.customData());
        for (var mismatch : List.of(
                new Update(2, dimension, POSITION, MACHINE, "{}"),
                new Update(3, Level.NETHER.location(), POSITION, MACHINE, "{}"),
                new Update(3, dimension, POSITION.above(), MACHINE, "{}"),
                new Update(3, dimension, POSITION, OTHER, "{}"))) {
            sync.accept(mismatch);
            assertEquals(DATA, sync.customData());
        }
        var clear = new Update(3, dimension, POSITION, MACHINE, "{}");
        sync.accept(clear);
        assertEquals("{}", sync.customData());
        when(owner.structureLevel()).thenReturn(null);
        sync.accept(new Update(3, dimension, POSITION, MACHINE, DATA));
        assertEquals("{}", sync.customData());
    }

    @Test
    void latestMenuUpdateWaitsForTheBlueprintMachineToReachTheClient() {
        var dimension = Level.OVERWORLD.location();
        sync.accept(new Update(3, dimension, POSITION, MACHINE, DATA));
        sync.accept(new Update(3, dimension, POSITION, OTHER, "{}"));
        assertEquals(DATA, sync.customData());
        String changed = "{\"active\":false}";
        sync.accept(new Update(3, dimension, POSITION, OTHER, changed));
        sync.accept(new Update(4, dimension, POSITION, OTHER, DATA));
        when(owner.structureMachineId()).thenReturn(OTHER);
        assertEquals(changed, sync.customData());
        assertEquals(changed, sync.customData());

        when(owner.structureMachineId()).thenReturn(MACHINE);
        assertEquals("{}", sync.customData());
        sync.accept(new Update(3, dimension, POSITION, MACHINE, DATA));
        assertEquals(DATA, sync.customData());
    }

    @Test
    void returningToTheOriginalMachineSupersedesAnEarlyBlueprintUpdate() {
        var dimension = Level.OVERWORLD.location();
        sync.accept(new Update(3, dimension, POSITION, OTHER, DATA));
        sync.accept(new Update(3, dimension, POSITION, MACHINE, DATA));
        assertEquals(DATA, sync.customData());

        when(owner.structureMachineId()).thenReturn(OTHER);
        assertEquals("{}", sync.customData());
        when(owner.structureMachineId()).thenReturn(MACHINE);
        assertEquals(DATA, sync.customData());
    }

    @Test
    void changingMachinesResendsUnchangedScriptDataOnce() {
        var viewer = mock(ServerPlayer.class);
        var type = ControllerGuiDataPayloads.TYPE;
        when(owner.scriptStateAvailable()).thenReturn(true);
        when(owner.scriptState()).thenReturn(ControllerScriptState.empty().with(DATA, Map.of()));
        try (var network = mockStatic(MachineNetwork.class)) {
            sync.sendIfChanged(viewer);
            when(owner.structureMachineId()).thenReturn(OTHER);
            sync.sendIfChanged(viewer);
            sync.sendIfChanged(viewer);

            var sent = ArgumentCaptor.forClass(Update.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), sent.capture()), times(2));
            var dimension = Level.OVERWORLD.location();
            assertEquals(List.of(
                    new Update(3, dimension, POSITION, MACHINE, DATA),
                    new Update(3, dimension, POSITION, OTHER, DATA)), sent.getAllValues());
        }
    }

    @Test
    void factoryPublishesThePageBeforeItsIndependentModulesAndScriptData() throws ReflectiveOperationException {
        var level = (ServerLevel) owner.structureLevel();
        var viewer = mock(ServerPlayer.class);
        when(viewer.level()).thenReturn(level);
        when(viewer.serverLevel()).thenReturn(level);
        var factory = mock(FactoryControllerBlockEntity.class);
        var inventory = mock(ControllerBlueprintInventory.class);
        when(inventory.getStackInSlot(0)).thenReturn(ItemStack.EMPTY);
        when(factory.blueprintInventory()).thenReturn(inventory);
        when(factory.getBlockState()).thenReturn(Blocks.CHEST.defaultBlockState());
        when(factory.getBlockPos()).thenReturn(POSITION);
        when(factory.getLevel()).thenReturn(level);
        when(factory.persistentStateValid()).thenReturn(true);
        when(level.getBlockEntity(POSITION)).thenReturn(factory);
        when(factory.structurePosition()).thenReturn(POSITION);
        when(factory.structureMachineId()).thenReturn(MACHINE);
        when(factory.structureLevel()).thenReturn(level);
        var expected = List.of(MachinePayloads.FACTORY_STATUS_TYPE, MenuModulePayloads.OPEN, MenuModulePayloads.STATE, ControllerGuiDataPayloads.TYPE);
        var sent = new ArrayList<MachineNetwork.Message<?>>();
        try (var senders = mockConstruction(FactoryStatusSync.Sender.class);
                var receivers = mockConstruction(FactoryStatusSync.Receiver.class);
                var network = mockStatic(MachineNetwork.class)) {
            var menu = TestMenuTypes.construct(MachineMenu.FACTORY_CONTROLLER, () -> new FactoryControllerMenu(3, new Inventory(viewer), factory));
            var sender = senders.constructed().getFirst();
            var page = mock(SnapshotPages.Part.class);
            when(sender.poll(eq(factory), eq(0L), any())).thenReturn(page).thenReturn(null);
            when(sender.generation()).thenReturn(42L);
            network.when(() -> MachineNetwork.hasTransport(viewer)).thenReturn(true);
            network.when(() -> MachineNetwork.sendToPlayer(eq(viewer), any(), any())).thenAnswer(call -> sent.add(call.getArgument(1)));
            menu.broadcastChanges();
            network.verifyNoInteractions();
            viewer.containerMenu = menu;
            menu.broadcastChanges();
            menu.broadcastChanges();
            assertEquals(expected, sent);
            var pages = ArgumentCaptor.forClass(MachinePayloads.FactoryStatusPage.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(MachinePayloads.FACTORY_STATUS_TYPE), pages.capture()));
            var state = ArgumentCaptor.forClass(MenuModulePayloads.ModuleStateUpdate.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(MenuModulePayloads.STATE), state.capture()));
            assertNotEquals(pages.getValue().session(), menu.serverModules(viewer).open().session());
            assertEquals(42L, state.getValue().revision());
            menu.removed(viewer);
            assertNull(menu.serverModules(viewer));
            verify(sender).clear();
            verify(receivers.constructed().getFirst()).clear();
        }
    }

    @Test
    void initialEmptyChangesClearAndReopenAreSentOnlyOncePerMenu() {
        var viewer = mock(ServerPlayer.class);
        var type = ControllerGuiDataPayloads.TYPE;
        var state = ControllerScriptState.empty().with(DATA, Map.of());
        when(owner.scriptState()).thenReturn(state);
        try (var network = mockStatic(MachineNetwork.class)) {
            sync.sendIfChanged(viewer);
            sync.sendIfChanged(viewer);
            verify(owner, never()).scriptState();
            when(owner.scriptStateAvailable()).thenReturn(true);
            sync.sendIfChanged(viewer);
            sync.sendIfChanged(viewer);
            when(owner.scriptStateAvailable()).thenReturn(false);
            sync.sendIfChanged(viewer);
            sync.sendIfChanged(viewer);
            new ControllerGuiDataSync(4, owner).sendIfChanged(viewer);

            var sent = ArgumentCaptor.forClass(Update.class);
            network.verify(() -> MachineNetwork.sendToPlayer(eq(viewer), eq(type), sent.capture()), times(4));
            var dimension = Level.OVERWORLD.location();
            var empty = new Update(3, dimension, POSITION, MACHINE, "{}");
            assertEquals(List.of(empty, new Update(3, dimension, POSITION, MACHINE, DATA), empty,
                    new Update(4, dimension, POSITION, MACHINE, "{}")), sent.getAllValues());
        }
    }
}
