package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Unpaid output checks retain their planners and share the caller's work
 * budget.
 */
final class RecipeStartOutputAdmission {

    private final RecipeStartPlan plan;
    private final MachineRecipe definition;
    private final int instances;
    private final boolean factoryBatch;
    private RecipeExecutionTicket ticket;
    private NativeOutputAdmission nativeOutputs;
    private ResourcePlanningSequence nativePlanning;
    private RecipeResourcePlanning resourcePlanning;
    private final List<RecipeResourceExecution.Output> liveOutputs = new ArrayList<>();
    private ResourcePlanningSequence outputVerification;
    private RecipeSearchResource.ReplenishmentProof outputProof;

    RecipeStartOutputAdmission(RecipeStartPlan plan, MachineRecipe definition, RecipeExecutionTicket ticket, int instances, boolean factoryBatch) {
        this.plan = plan;
        this.definition = definition;
        this.ticket = ticket;
        this.instances = instances;
        this.factoryBatch = factoryBatch;
    }

    boolean matches(MachineRecipe requested, int count, boolean batch) {
        return definition == requested && instances == count && factoryBatch == batch;
    }

    RecipeResourcePlanning.Progress advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative output admission budget");
        }
        if (!plan.factoryPlanningCurrent() || !refreshTicket()) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }

        // A fresh ticket can keep the same addresses while the output capacity changed.
        // Single starts may reuse the search proof only while its output image still matches.
        if (nativePlanning == null && (factoryBatch || !originalOutputsCurrent())) {
            nativeOutputs = new NativeOutputAdmission(ticket, definition, plan.recipe(), ticket.aggregateRuns());
            nativePlanning = new ResourcePlanningSequence(List.of(
                    () -> nativeOutputs.prepareItems(instances),
                    () -> nativeOutputs.prepareFluids(instances)));
        }
        int used = 0;
        if (nativePlanning != null) {
            var progress = nativePlanning.advance(budget);
            if (progress.status() != RecipeResourcePlanning.Status.READY) {
                return progress;
            }
            used = progress.workUsed();
            if (!nativeOutputs.targetsCurrent(ticket)) {
                throw new UpgradeRecipeCheckHandlers.StaleException();
            }
        }
        if (resourcePlanning == null) {
            if (factoryBatch) {
                resourcePlanning = RecipeResourceExecutionRegistry.prepareAdmission(ticket, definition.resourceData(), instances, liveOutputs);
            } else {
                resourcePlanning = RecipeResourceExecutionRegistry.prepareOutputAdmission(ticket, definition.resourceData(), instances, liveOutputs);
            }
        }
        var admission = resourcePlanning.advance(budget - used);
        used += admission.workUsed();
        if (admission.status() != RecipeResourcePlanning.Status.READY) {
            return new RecipeResourcePlanning.Progress(admission.status(), used);
        }
        if (outputVerification == null || !outputProof.current()) {
            var proof = new RecipeSearchResource.ReplenishmentProof();
            var steps = new ArrayList<Supplier<RecipeResourcePlanning>>();
            for (var output : liveOutputs) {
                if (output instanceof RecipeSearchResource.Recheckable recheckable) {
                    steps.add(() -> recheckable.recheck(proof));
                }
            }
            outputProof = proof;
            outputVerification = new ResourcePlanningSequence(steps);
        }
        var verification = outputVerification.advance(budget - used);
        return new RecipeResourcePlanning.Progress(verification.status(), used + verification.workUsed());
    }

    boolean current() {
        if (outputVerification == null || outputVerification.status() != RecipeResourcePlanning.Status.READY || !outputProof.current()) {
            return false;
        }
        if (!refreshTicket() || !nativeOutputsCurrent()) {
            return false;
        }
        for (var output : liveOutputs) {
            if (!(output instanceof RecipeSearchResource.Recheckable) && !output.searchCurrent(ticket)) {
                return false;
            }
        }
        return outputProof.current();
    }

    private boolean refreshTicket() {
        // The starter checks the full structure before acquisition. A pending layout
        // with the same live image needs no additional predicate callbacks.
        if (!ticket.matchesLive()) {
            var refreshed = ticket.refreshForResourcePreparation();
            if (refreshed.isEmpty()) {
                return false;
            }
            ticket = refreshed.orElseThrow();
        }
        return plan.catalog().isCurrent() && plan.inputPreparationCurrent();
    }

    private boolean nativeOutputsCurrent() {
        return nativeOutputs == null ? originalOutputsCurrent() : nativeOutputs.targetsCurrent(ticket);
    }

    private boolean originalOutputsCurrent() {
        if (ticket == plan.source()) {
            return true;
        }
        for (var hatch : plan.source().hatches()) {
            if ((hatch.kind() == HatchKind.ITEM_OUTPUT || hatch.kind() == HatchKind.FLUID_OUTPUT) && !hatch.matches(ticket.level())) {
                return false;
            }
        }
        return true;
    }

    void close() {
        if (nativePlanning != null) {
            nativePlanning.close();
        }
        if (resourcePlanning != null) {
            resourcePlanning.close();
        }
        if (outputVerification != null) {
            outputVerification.close();
            outputVerification = null;
        }
        if (outputProof != null) {
            outputProof.invalidate();
            outputProof = null;
        }
        liveOutputs.clear();
    }
}
