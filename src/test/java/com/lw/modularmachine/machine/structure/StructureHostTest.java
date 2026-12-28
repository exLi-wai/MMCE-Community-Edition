package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.lifecycle.ControllerServices;
import com.lw.modularmachine.machine.controller.script.ControllerScriptState;
import com.lw.modularmachine.machine.controller.script.ControllerScriptStateOwner;
import com.lw.modularmachine.machine.structure.StructureService.CleanupResult;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StructureHostTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void optionalCapabilitiesWorkWithoutEitherControllerClass() {
        var host = mock(ControllerServices.Host.class);
        StructureService.refreshAppearance(host);
        verify(host).refreshAppearanceState();
        assertEquals(CleanupResult.UNSUPPORTED, StructureService.clearScriptState(mock(StructureService.StructureSubject.class)));
        when(host.scriptState()).thenReturn(ControllerScriptState.empty());
        assertEquals(CleanupResult.EMPTY, StructureService.clearScriptState(host));
        verify(host, never()).clearControllerScriptState();
    }

    @Test
    void retriesOnlyTheSameLiveMismatchAndScriptRevision() {
        var level = mock(ServerLevel.class);
        var entity = mock(BlockEntity.class, withSettings().extraInterfaces(ControllerScriptStateOwner.class));
        var owner = (ControllerScriptStateOwner) entity;
        var script = ControllerScriptState.empty().with("{\"x\":1}", Map.of());
        when(owner.scriptState()).thenReturn(script);
        when(owner.structureLevel()).thenReturn(level);
        when(owner.structurePosition()).thenReturn(BlockPos.ZERO);
        when(owner.matchesStructureBlock(any())).thenReturn(true);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(entity);
        var state = new StructureLevelState();
        var anchor = new StructureAnchor(owner);
        state.anchors.put(BlockPos.ZERO.asLong(), anchor);
        var cleanup = new StructureLevelState.ScriptCleanup(script.revision(), anchor, anchor.generation, null, -1);
        try (var config = mockStatic(MachineConfig.class)) {
            config.when(MachineConfig::cleanCustomDataOnStructureFailure).thenReturn(true);
            state.scriptCleanup.put(owner, cleanup);
            StructureService.advanceScriptCleanup(state, level, 1, Long.MAX_VALUE);
            assertTrue(state.scriptCleanup.isEmpty());
            verify(owner, never()).clearControllerScriptState();

            anchor.failure = VerificationFailure.MISMATCH;
            when(owner.clearControllerScriptState()).thenReturn(false, true);
            state.scriptCleanup.put(owner, cleanup);
            StructureService.advanceScriptCleanup(state, level, 1, Long.MAX_VALUE);
            assertSame(cleanup, state.scriptCleanup.get(owner));
            StructureService.advanceScriptCleanup(state, level, 1, Long.MAX_VALUE);
            assertTrue(state.scriptCleanup.isEmpty());

            state.scriptCleanup.put(owner, cleanup);
            when(owner.scriptState()).thenReturn(script.cleared());
            StructureService.advanceScriptCleanup(state, level, 1, Long.MAX_VALUE);
            assertTrue(state.scriptCleanup.isEmpty());
            state.scriptCleanup.put(owner, cleanup);
            when(owner.scriptState()).thenReturn(script);
            when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(mock(BlockEntity.class));
            StructureService.advanceScriptCleanup(state, level, 1, Long.MAX_VALUE);
            assertTrue(state.scriptCleanup.isEmpty());
            verify(owner, times(2)).clearControllerScriptState();
        }
    }
}
