package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import java.util.List;
import java.util.UUID;

import static com.lw.modularmachine.network.machine.MachinePayloads.FACTORY_STATUS_VERSION;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import static com.lw.modularmachine.network.machine.MachinePayloads.RESOURCE_PROTOCOL_VERSION;
import static com.lw.modularmachine.network.machine.MachinePayloads.ResourceHatchStatusPayload;

/** Server snapshots for resource hatches and factory status. */
final class MachineStatusSnapshots {

    private MachineStatusSnapshots() {}

    static ParallelCapacity.Allowance allowance(FactoryControllerBlockEntity factory) {
        if (factory.canCommitStructure() && factory.upgrades().valid()) {
            try {
                return factory.parallelAllowance();
            } catch (IllegalStateException changed) {
                // Pending revalidation of a changed component must not close the menu.
            }
        }
        return ParallelCapacity.Allowance.UNAVAILABLE;
    }

    static FactoryStatusPayload factoryStatus(FactoryControllerBlockEntity factory, long generation, ParallelCapacity.Allowance allowance, int initialSize, List<FactoryStatusThread> threads) {
        var performance = factory.performance();
        return new FactoryStatusPayload(
                FACTORY_STATUS_VERSION,
                factory.getBlockPos(),
                factory.machineId(),
                generation,
                factory.scheduler().cursor(),
                factory.persistentStateValid(),
                factory.signalPaused(),
                factory.verificationState().name(),
                factory.verificationFailure().name(),
                performance.tickMicros(),
                performance.searchMicros(),
                allowance,
                initialSize,
                threads);
    }

    static FactoryStatusThread threadStatus(FactoryThreadState state, FrozenRecipeRun run) {
        // A previously saved, unencodable lock must remain visible and unlockable.
        var lockedRecipe = state.lockedRecipe();
        boolean invalidLock = lockedRecipe != null && !RecipeExecutionOptions.validRecipeId(lockedRecipe);
        String reason;
        if (invalidLock) {
            lockedRecipe = null;
            reason = FactoryThreadState.Reason.LOCKED_RECIPE_INVALID_ID.name();
        } else {
            reason = state.reason().name();
        }

        UUID runId;
        String runState;
        int progress, duration;
        if (run == null) {
            runId = new UUID(0, 0);
            runState = "";
            progress = 0;
            duration = 0;
        } else {
            runId = run.runId();
            runState = run.state().name();
            progress = run.progress();
            duration = run.duration();
        }

        return new FactoryStatusThread(
                state.threadId(),
                state.machineId(),
                lockedRecipe,
                state.enabled(),
                state.priority(),
                state.parallelIntent(),
                state.parallelLimit(),
                state.upgradeActive(),
                state.upgradeRevision(),
                state.upgradeSnapshot().speed().display(),
                state.upgradeSnapshot().energy().display(),
                state.upgradeSnapshot().fluid().display(),
                state.state().name(),
                reason,
                state.revision(),
                runId,
                runState,
                progress,
                duration);
    }

    static ResourceHatchStatusPayload resourceStatus(MachineHatchBlockEntity hatch) {
        var channel = hatch.resources();
        var contents = channel.displayContents();
        return new ResourceHatchStatusPayload(
                RESOURCE_PROTOCOL_VERSION,
                hatch.getBlockPos(),
                channel.kind(),
                channel.tier().name(),
                contents.amount(),
                contents.capacity(),
                contents.transferLimit(),
                contents.fluid(),
                contents.chemical());
    }
}
