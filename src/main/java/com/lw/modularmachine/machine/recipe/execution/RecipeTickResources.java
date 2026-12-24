package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents.ResourceFailure;
import com.lw.modularmachine.machine.component.ResourceStartLeases.EnergyStartLease;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution.TickStatus;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.structure.StructureService.StructureSubject;

import java.util.ArrayList;
import java.util.List;

/**
 * One tick attempt. The caller retains run identity checks and the commit
 * decision.
 */
record RecipeTickResources(
                           Status status,
                           EnergyTickPlanning.Result energy,
                           RecipeResourceExecutionRegistry.Prepared additional,
                           ResourceFailure shortage) {

    enum Status {
        READY,
        PENDING,
        STALE,
        ENERGY_UNAVAILABLE,
        MISSING_ENERGY_INPUT,
        MISSING_ENERGY_OUTPUT,
        MISSING_FLUID_INPUT,
        MISSING_CHEMICAL_INPUT,
        MISSING_RESOURCE_INPUT,
        MISSING_FLUID_OUTPUT,
        MISSING_CHEMICAL_OUTPUT,
        OUTPUT_BLOCKED,
        WAITING_ENERGY,
        WAITING_FLUID,
        WAITING_CHEMICAL,
        WAITING_RESOURCE
    }

    static RecipeTickResources prepare(StructureSubject owner, Object context, List<FrozenRecipeRun> runs) {
        var energy = EnergyTickPlanning.prepare(owner, context, runs);
        var status = energyStatus(energy);
        if (status != Status.READY) {
            return new RecipeTickResources(
                    status,
                    energy,
                    null,
                    status == Status.WAITING_ENERGY ? ResourceFailure.ENERGY : null);
        }
        var tick = RecipeResourceExecutionRegistry.prepareTick(owner, runs);
        var type = tick.resource();
        boolean fluid = type == RecipeResourceDefinitions.FLUID;
        boolean chemical = type == RecipeResourceDefinitions.CHEMICAL;
        status = switch (tick.status()) {
            case READY -> Status.READY;
            case STALE -> Status.STALE;
            case PENDING -> Status.PENDING;
            case OUTPUT_BLOCKED -> Status.OUTPUT_BLOCKED;
            case MISSING_INPUT -> fluid ? Status.MISSING_FLUID_INPUT : chemical ? Status.MISSING_CHEMICAL_INPUT : Status.MISSING_RESOURCE_INPUT;
            case MISSING_OUTPUT -> type == RecipeResourceDefinitions.ITEM ? Status.OUTPUT_BLOCKED : fluid ? Status.MISSING_FLUID_OUTPUT : Status.MISSING_CHEMICAL_OUTPUT;
            case INSUFFICIENT -> fluid ? Status.WAITING_FLUID : chemical ? Status.WAITING_CHEMICAL : Status.WAITING_RESOURCE;
        };
        var shortage = tick.status() == TickStatus.INSUFFICIENT ? ResourceFailure.of(type.resourceType()) : null;
        return new RecipeTickResources(status, energy, tick.prepared(), shortage);
    }

    private static Status energyStatus(EnergyTickPlanning.Result plan) {
        if (plan.pending()) {
            return Status.PENDING;
        }
        return switch (plan.outputs().status()) {
            case MISSING_PORT -> Status.MISSING_ENERGY_OUTPUT;
            case BLOCKED -> Status.OUTPUT_BLOCKED;
            case READY -> switch (plan.inputStatus()) {
                case NONE, READY -> Status.READY;
                case UNAVAILABLE -> Status.ENERGY_UNAVAILABLE;
                case STALE -> Status.STALE;
                case MISSING_PORT -> Status.MISSING_ENERGY_INPUT;
                case INSUFFICIENT -> Status.WAITING_ENERGY;
            };
            default -> Status.STALE;
        };
    }

    RecipeExecutionTicket inputTicket() {
        return energy.inputStatus() == EnergyTickPlanning.InputStatus.NONE ? null : energy.ticket();
    }

    boolean stillUnavailable(StructureSubject owner, List<FrozenRecipeRun> runs) {
        if (shortage == ResourceFailure.ENERGY) {
            return inputTicket() != null && RecipeCommitGuard.validate(inputTicket());
        }
        return RecipeResourceExecutionRegistry.stillUnavailable(owner, runs, shortage.type());
    }

    enum DebitOrder {
        RESERVE_ALL,
        ONE_AT_A_TIME
    }

    static final class EnergyInputs {

        private final RecipeResourceTransaction.Phase phase;
        private final List<EnergyStartLease> leases = new ArrayList<>();

        EnergyInputs(RecipeResourceTransaction.Phase phase) {
            this.phase = phase;
        }

        boolean pay(List<EnergyDebit> debits, DebitOrder order) {
            for (var debit : debits) {
                var port = debit.port();
                var lease = phase
                        .enlist(port.identity().resources().energyStorage().acquire(port.revision()), EnergyStartLease::resolve);
                leases.add(lease);
                if (order == DebitOrder.ONE_AT_A_TIME && !lease.extractExact(debit.amount())) {
                    return false;
                }
            }
            if (order == DebitOrder.RESERVE_ALL) {
                for (int index = 0; index < debits.size(); index++) {
                    if (!leases.get(index).extractExact(debits.get(index).amount())) {
                        return false;
                    }
                }
            }
            return true;
        }

        void publish() {
            RecipeResourceTransaction.publishAll(
                    leases,
                    EnergyStartLease::publish,
                    failure -> ModularMachine.LOGGER.warn("Committed recipe energy notification failed", failure));
        }
    }
}
