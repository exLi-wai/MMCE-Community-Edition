package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchResourceAccess;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import net.neoforged.neoforge.fluids.FluidStack;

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
        boolean invalidLock = state.lockedRecipe() != null && !RecipeExecutionOptions.validRecipeId(state.lockedRecipe());
        return new FactoryStatusThread(
                state.threadId(),
                state.machineId(),
                invalidLock ? null : state.lockedRecipe(),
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
                invalidLock ? FactoryThreadState.Reason.LOCKED_RECIPE_INVALID_ID.name() : state.reason().name(),
                state.revision(),
                run == null ? new UUID(0, 0) : run.runId(),
                run == null ? "" : run.state().name(),
                run == null ? 0 : run.progress(),
                run == null ? 0 : run.duration());
    }

    static ResourceHatchStatusPayload resourceStatus(MachineHatchBlockEntity hatch) {
        var fluid = hatch.resources().kind().resource() == ResourceType.FLUID ? hatch.resources().fluidTank()
                .getFluid() : FluidStack.EMPTY;
        var chemical = hatch.resources().kind().resource() == ResourceType.CHEMICAL ? hatch.resources().chemicalTank()
                .getStack() : ChemicalStackData.EMPTY;
        long amount = HatchResourceAccess.require(hatch.resources().kind().resource()).amount().read(hatch.resources(), 0);
        long capacity = HatchResourceAccess.require(hatch.resources().kind().resource()).capacity().read(hatch.resources(), 0);
        return new ResourceHatchStatusPayload(
                RESOURCE_PROTOCOL_VERSION,
                hatch.getBlockPos(),
                hatch.resources().kind(),
                hatch.resources().tier().name(),
                amount,
                capacity,
                hatch.resources().kind().resource() == ResourceType.ENERGY ? hatch.resources().energy().transferLimit() : 0,
                fluid,
                chemical);
    }
}
