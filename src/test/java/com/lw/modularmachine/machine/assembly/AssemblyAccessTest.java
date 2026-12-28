package com.lw.modularmachine.machine.assembly;

import com.lw.modularmachine.block.mmcece.controller.ControllerBlock;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog.Entry;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AssemblyAccessTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void selectionPrefersTheSlotThenRegistrationAndOnlyQueriesUseDiscovery() {
        var host = mock(ControllerServices.Host.class);
        var level = mock(ServerLevel.class);
        var state = mock(BlockState.class);
        var block = mock(ControllerBlock.class);
        var registration = mock(Entry.class);
        var discovered = ResourceLocation.parse("test:discovered");
        var registered = ResourceLocation.parse("test:registered");
        var slotted = ResourceLocation.parse("test:slotted");
        when(host.structureMachineId()).thenReturn(discovered);
        when(host.structureLevel()).thenReturn(level);
        when(host.structurePosition()).thenReturn(BlockPos.ZERO);
        when(level.getBlockState(BlockPos.ZERO)).thenReturn(state);
        when(state.getBlock()).thenReturn(block);

        assertNull(AssemblyAccess.selectedMachine(host, true));
        assertEquals(discovered, AssemblyAccess.selectedMachine(host, false));

        when(registration.machine()).thenReturn(registered);
        when(block.dedicated()).thenReturn(registration);
        assertEquals(registered, AssemblyAccess.selectedMachine(host, true));
        assertEquals(registered, AssemblyAccess.selectedMachine(host, false));

        when(host.blueprintMachineId()).thenReturn(slotted);
        assertEquals(slotted, AssemblyAccess.selectedMachine(host, true));
        assertEquals(slotted, AssemblyAccess.selectedMachine(host, false));
    }
}
