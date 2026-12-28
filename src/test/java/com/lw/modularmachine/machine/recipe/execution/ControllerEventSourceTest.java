package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.Context;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.ResourceFailure;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.Type;
import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.machine.controller.ControllerEventSource.Role;
import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipState;
import com.lw.modularmachine.machine.upgrade.UpgradeBusOwner;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControllerEventSourceTest {

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static FrozenRecipeRun run() {
        var run = mock(FrozenRecipeRun.class);
        when(run.runId()).thenReturn(UUID.randomUUID());
        when(run.recipeId()).thenReturn(ResourceLocation.parse("test:recipe"));
        when(run.parallelInstances()).thenReturn(3);
        when(run.duration()).thenReturn(20);
        when(run.state()).thenReturn(RecipeRunState.RUNNING);
        when(run.lifecycleSnapshot()).thenCallRealMethod();
        return run;
    }

    @Test
    void upgradeForwardingPreservesRoleOrderAndRunsForAlternateHosts() {
        var server = mock(MinecraftServer.class);
        var level = mock(ServerLevel.class);
        when(level.getServer()).thenReturn(server);
        when(server.isSameThread()).thenReturn(true);
        when(level.dimension()).thenReturn(Level.OVERWORLD);
        when(level.getGameTime()).thenReturn(12L);
        when(level.hasChunkAt(BlockPos.ZERO)).thenReturn(true);
        var id = ResourceLocation.parse("test:lifecycle");
        var events = new ArrayList<Context>();
        try (var hooks = mockStatic(ServerLifecycleHooks.class)) {
            hooks.when(ServerLifecycleHooks::getCurrentServer).thenReturn(server);
            RecipeLifecyclePublisher.register(id, EnumSet.allOf(Type.class), events::add);
            try {
                for (var role : Role.values()) {
                    events.clear();
                    var entity = mock(BlockEntity.class, withSettings().extraInterfaces(UpgradeBusOwner.class));
                    var host = (UpgradeBusOwner) entity;
                    when(level.getBlockEntity(BlockPos.ZERO)).thenReturn(entity);
                    when(host.structurePosition()).thenReturn(BlockPos.ZERO);
                    when(host.structureLevel()).thenReturn(level);
                    when(host.getLevel()).thenReturn(level);
                    when(host.structureMachineId()).thenReturn(id);
                    when(host.controllerRole()).thenReturn(role);
                    when(host.ownershipState()).thenReturn(ControllerOwnershipState.empty());
                    when(host.verificationState()).thenReturn(VerificationState.INVALID);
                    when(host.verificationFailure()).thenReturn(VerificationFailure.MISMATCH);
                    boolean factory = role == Role.FACTORY;
                    var thread = factory ? "secondary" : "main";
                    var runs = factory ? List.of(run(), run()) : List.of(run());
                    UpgradeLifecyclePublisher.recipeStarted(host, thread, runs);
                    RecipeLifecyclePublisher.resourceDiscarded(host, thread, List.of(run()), ResourceFailure.ENERGY);
                    for (var run : runs) {
                        when(run.state()).thenReturn(RecipeRunState.OUTPUT_PENDING);
                        when(run.progress()).thenReturn(20);
                    }
                    UpgradeLifecyclePublisher.recipeFinished(host, thread, runs);
                    RecipeLifecyclePublisher.machineTick(host);
                    RecipeLifecyclePublisher.machineTick(host);
                    assertEquals(List.of(Type.STARTED, Type.DISCARDED, Type.FINISHED, Type.MACHINE_TICK),
                            events.stream().map(Context::type).toList());
                    assertEquals(runs.size(), events.getFirst().after().size());
                    assertEquals(runs.size(), events.get(2).before().size());
                    assertEquals(Optional.of(ResourceFailure.ENERGY), events.get(1).resourceFailure());
                    for (var event : events) {
                        assertEquals(factory, event.factory());
                        assertEquals(factory && event.type() != Type.MACHINE_TICK ? Optional.of(thread) : Optional.empty(), event.threadId());
                        assertEquals(VerificationFailure.MISMATCH, event.structureFailure());
                        assertTrue(event.ownership().valid());
                    }
                }
            } finally {
                RecipeLifecyclePublisher.remove(id);
            }
        }
    }
}
