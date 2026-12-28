package com.lw.modularmachine.blockentity.mmcece.controller;

import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.neoforged.fml.loading.LoadingModList;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ControllerThreadsTest {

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
    void ordinaryReportsOneLogicalThreadEvenWhenIdle() {
        var owner = mock(MachineControllerBlockEntity.class);
        when(owner.threadSnapshot()).thenCallRealMethod();
        when(owner.upgradeSnapshot()).thenReturn(new UpgradeSnapshot(1, 4, 1, 1, 1, 1, 1, 1));
        when(owner.recipeRunStatus()).thenReturn(RecipeRunStatus.IDLE, RecipeRunStatus.PAUSED);
        var run = run();
        when(owner.runningRecipe()).thenReturn(Optional.empty()).thenReturn(Optional.of(run));
        var idle = owner.threadSnapshot().threads().getFirst();
        assertEquals("main", idle.threadId());
        assertEquals("IDLE", idle.state());
        assertEquals(4, idle.parallelLimit());
        var active = owner.threadSnapshot().threads().getFirst();
        assertEquals("RUNNING", active.state());
        assertEquals("PAUSED", active.reason());
        assertEquals(3, active.activeRecipes().getFirst().parallelInstances());
        assertTrue(idle.activeRecipes().isEmpty());
    }

    @Test
    void factoryKeepsChannelOrderLocksAndSeparateRuns() {
        var owner = mock(FactoryControllerBlockEntity.class, RETURNS_DEEP_STUBS);
        when(owner.threadSnapshot()).thenCallRealMethod();
        var first = mock(FactoryThreadState.class);
        var second = mock(FactoryThreadState.class);
        var recipe = ResourceLocation.parse("test:recipe");
        when(first.threadId()).thenReturn("first");
        when(second.threadId()).thenReturn("second");
        when(first.lockedRecipe()).thenReturn(recipe);
        when(first.state()).thenReturn(FactoryThreadState.State.RUNNING);
        when(first.reason()).thenReturn(FactoryThreadState.Reason.NONE);
        when(second.state()).thenReturn(FactoryThreadState.State.WAITING);
        when(second.reason()).thenReturn(FactoryThreadState.Reason.INPUT_MISSING);
        when(owner.machineId()).thenReturn(ResourceLocation.parse("test:factory"));
        when(owner.scheduler().channels()).thenReturn(List.of(first, second));
        var paid = List.of(run(), run());
        when(owner.runSet("first").runs()).thenReturn(paid);
        when(owner.runSet("second").runs()).thenReturn(List.of());
        var threads = owner.threadSnapshot().threads();
        assertEquals(2, threads.size());
        assertEquals(Optional.of(recipe), threads.getFirst().lockedRecipe());
        assertEquals(2, threads.getFirst().activeRecipes().size());
        assertEquals("second", threads.getLast().threadId());
        assertEquals("INPUT_MISSING", threads.getLast().reason());
        assertThrows(UnsupportedOperationException.class, threads::clear);
    }
}
