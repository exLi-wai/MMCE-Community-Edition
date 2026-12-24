package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningAdapter;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.util.ArrayList;
import java.util.HashSet;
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
    private final ResourcePlanningSequence sequence;
    private final List<RecipeResourceExecution.Output> liveOutputs = new ArrayList<>();
    private ResourcePlanningSequence outputVerification;
    private RecipeSearchResource.ReplenishmentProof outputProof;

    RecipeStartOutputAdmission(RecipeStartPlan plan, MachineRecipe definition, RecipeExecutionTicket ticket, int instances, boolean factoryBatch) {
        this.plan = plan;
        this.definition = definition;
        this.ticket = ticket;
        this.instances = instances;
        this.factoryBatch = factoryBatch;
        sequence = factoryBatch ? new ResourcePlanningSequence(
                List.of(
                        this::prepareItems,
                        this::prepareFluids,
                        () -> RecipeResourceExecutionRegistry.prepareAdmission(
                                this.ticket,
                                definition.resourceData(),
                                instances,
                                liveOutputs))) :
                RecipeResourceExecutionRegistry
                        .prepareOutputAdmission(ticket, definition.resourceData(), instances, liveOutputs);
    }

    boolean matches(MachineRecipe requested, int count, boolean batch) {
        return definition == requested && instances == count && factoryBatch == batch;
    }

    RecipeResourcePlanning.Progress advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative output admission budget");
        }
        if (!(factoryBatch ? plan.factoryPlanningCurrent() : refreshTicket())) {
            throw new UpgradeRecipeCheckHandlers.StaleException();
        }

        var admission = sequence.advance(budget);
        if (admission.status() != RecipeResourcePlanning.Status.READY) {
            return admission;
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
        var verification = outputVerification.advance(budget - admission.workUsed());
        return new RecipeResourcePlanning.Progress(verification.status(), admission.workUsed() + verification.workUsed());
    }

    boolean current() {
        return outputVerification != null && outputVerification.status() == RecipeResourcePlanning.Status.READY && outputProof.current() && refreshTicket() && liveOutputs.stream()
                .allMatch(output -> output instanceof RecipeSearchResource.Recheckable || output.searchCurrent(ticket)) && outputProof.current();
    }

    private boolean refreshTicket() {
        var refreshed = ticket.refreshForResourcePreparation();
        if (refreshed.isEmpty() || !plan.catalog().isCurrent() || !plan.inputPreparationCurrent()) {
            return false;
        }
        ticket = refreshed.orElseThrow();

        return true;
    }

    private RecipeResourcePlanning prepareItems() {
        var claims = RecipeItemPreparation.inputCandidate(plan.recipe(), definition).outputs().stream()
                .filter(claim -> !claim.ignoreOutputCheck())
                .map(
                        claim -> new RecipeCandidate.Output<>(
                                claim.key(),
                                Math.multiplyExact(claim.count(), instances),
                                false,
                                claim.ignoreOutputCheck()))
                .toList();
        if (claims.isEmpty()) {
            return new ResourcePlanningSequence(List.of());
        }
        var keys = new HashSet<ItemResourceKey>();
        claims.forEach(claim -> keys.add(claim.key()));
        var session = new ItemOutputLayout(ticket, keys)
                .plan(RecipeCandidate.outputOnly(plan.recipe().id() + "/factory_output_admission", claims));

        return new ResourcePlanningAdapter<>(session::status, session::advance);
    }

    private RecipeResourcePlanning prepareFluids() {
        var registries = ticket.level().registryAccess();
        var claims = definition.fluidOutputRequirements().stream()
                .filter(output -> output.chance() == 1 && !output.ignoreOutputCheck())
                .map(
                        requirement -> new RecipeCandidate.Output<>(
                                new FluidResourceKey(requirement.stack(), registries)
                                        .withSelector(requirement.selector(definition.selectors().fluidOutput())),
                                Math.multiplyExact((long) requirement.stack().getAmount(), instances),
                                false,
                                requirement.ignoreOutputCheck()))
                .toList();
        var planning = new FluidOutputLayout(ticket, registries).planClaims(claims);

        return new ResourcePlanningAdapter<>(planning::status, planning::advance);
    }

    void close() {
        sequence.close();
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
