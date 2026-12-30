package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.controller.MachineControllerApi;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunState;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.execution.ControllerMetrics;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MachineStatusSnapshotsTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:mill");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:grind");
    private static final UUID RUN = new UUID(11, 23);

    @Test
    void ordinaryControllerKeepsRunFieldsSeparateFromMetrics() {
        var idle = controller(Optional.empty());
        assertEquals("", idle.recipeId());
        assertEquals("", idle.runState());
        assertEquals(0, idle.progress());
        assertEquals(0, idle.duration());
        var run = new MachineControllerApi.RunSnapshot(RUN, RECIPE, RecipeRunState.RUNNING, 7, 31);
        var active = controller(Optional.of(run));
        assertEquals(RECIPE.toString(), active.recipeId());
        assertEquals("RUNNING", active.runState());
        assertEquals(7, active.progress());
        assertEquals(31, active.duration());
        assertEquals(13, active.averageTickMicros());
        assertEquals(19, active.averageSearchMicros());
    }

    private static MachinePayloads.ControllerStatusPayload controller(Optional<MachineControllerApi.RunSnapshot> run) {
        var snapshot = new MachineControllerApi.Snapshot(
                BlockPos.ZERO,
                MACHINE,
                1,
                MachineOrientation.IDENTITY,
                VerificationState.CONFIRMED,
                VerificationFailure.NONE,
                Optional.empty(),
                Optional.empty(),
                true,
                3,
                5,
                RecipeRunStatus.WAITING_TICK,
                run);

        return MachinePayloads.ControllerStatusPayload.from(snapshot, new ControllerMetrics.Snapshot(13, 19));
    }

    @Test
    void invalidLockOnlyReplacesLockAndReasonEvenWithAPaidRun() {
        var thread = new FactoryThreadState(
                "mill",
                MACHINE,
                RECIPE,
                true,
                2,
                7,
                0,
                FactoryThreadState.State.IDLE,
                FactoryThreadState.Reason.NONE,
                3,
                UpgradeSnapshot.identity(0));
        var idle = MachineStatusSnapshots.threadStatus(thread, null);
        assertEquals(RECIPE, idle.lockedRecipe());
        assertEquals("NONE", idle.reason());
        assertEquals(new UUID(0, 0), idle.runId());
        assertEquals("", idle.runState());
        assertEquals(0, idle.progress());
        assertEquals(0, idle.duration());

        var run = mock(FrozenRecipeRun.class);
        when(run.runId()).thenReturn(RUN);
        when(run.state()).thenReturn(RecipeRunState.RUNNING);
        when(run.progress()).thenReturn(5);
        when(run.duration()).thenReturn(17);
        var invalid = thread.withLockedRecipe(ResourceLocation.fromNamespaceAndPath("mmcece", ""));
        var active = MachineStatusSnapshots.threadStatus(invalid, run);
        assertNull(active.lockedRecipe());
        assertEquals("LOCKED_RECIPE_INVALID_ID", active.reason());
        assertEquals(RUN, active.runId());
        assertEquals("RUNNING", active.runState());
        assertEquals(5, active.progress());
        assertEquals(17, active.duration());
        var unlocked = MachineStatusSnapshots.threadStatus(thread.withLockedRecipe(null), null);
        assertNull(unlocked.lockedRecipe());
        assertEquals("NONE", unlocked.reason());
    }
}
