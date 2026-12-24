package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.FluidResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningAdapter;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;

import java.util.HashSet;
import java.util.List;

/**
 * Pure-snapshot binary admission; -1 means yield, zero means no feasible batch.
 */
final class ParallelRecipeAdmission {

    private final RecipeStartPlan plan;
    private final MachineRecipe definition;
    private ItemOutputLayout layout;
    private FluidOutputLayout fluids;
    private final boolean aggregateDefinition;
    private final ParallelArithmeticPlanning arithmetic;
    private RecipeFluidInputLimit inputFluids;
    private ParallelAdmissionSearch search;
    private int remainingBudget;

    ParallelRecipeAdmission(RecipeStartPlan plan, MachineRecipe definition, int limit, boolean aggregateDefinition, UpgradeSnapshot upgrades) {
        this.plan = plan;
        this.definition = definition;
        this.aggregateDefinition = aggregateDefinition;
        arithmetic = new ParallelArithmeticPlanning(definition, limit, aggregateDefinition, upgrades);
    }

    int advance(int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative parallel admission budget");
        }
        remainingBudget = budget;
        if (search == null) {
            remainingBudget -= arithmetic.advance(remainingBudget);
            if (!arithmetic.complete()) {
                return -1;
            }
            int maximum = arithmetic.maximum();
            if (maximum == 0) {
                return 0;
            }
            var outputs = plan.prepareOutputLimit(remainingBudget);
            remainingBudget -= outputs.workUsed();
            if (!outputs.complete()) {
                return -1;
            }
            int upper = Math.min(maximum, outputs.maximum());
            if (upper == 0) {
                return 0;
            }
            if (inputFluids == null) {
                inputFluids = new RecipeFluidInputLimit(plan.source(), definition, upper, aggregateDefinition);
            }
            remainingBudget -= inputFluids.advance(remainingBudget);
            if (!inputFluids.complete()) {
                return -1;
            }
            var inputs = plan.prepareInputLimit(inputFluids.maximum(), remainingBudget);
            remainingBudget -= inputs.workUsed();
            if (!inputs.complete()) {
                return -1;
            }
            search = new ParallelAdmissionSearch(inputs.maximum(), this::prepareProbe);
        }
        int result = search.advance(remainingBudget);
        remainingBudget = search.remainingBudget();

        return result;
    }

    private RecipeResourcePlanning prepareProbe(int instances) {
        return new ResourcePlanningSequence(
                List.of(
                        () -> prepareFluidOutputs(instances),
                        () -> RecipeResourceExecutionRegistry.prepareAdmission(plan.source(), definition.resourceData(), instances),
                        () -> prepareItemOutputs(instances)));
    }

    private RecipeResourcePlanning prepareFluidOutputs(int instances) {
        if (fluids == null) {
            fluids = new FluidOutputLayout(plan.source(), plan.source().level().registryAccess());
        }
        var claims = definition.fluidOutputRequirements().stream()
                .filter(output -> output.chance() == 1 && !output.ignoreOutputCheck())
                .map(
                        requirement -> new RecipeCandidate.Output<>(
                                new FluidResourceKey(requirement.stack(), plan.source().level().registryAccess())
                                        .withSelector(requirement.selector(definition.selectors().fluidOutput())),
                                requirement.parallelUnaffected() && aggregateDefinition ? requirement.stack().getAmount() : Math
                                        .multiplyExact((long) requirement.stack().getAmount(), instances),
                                false,
                                requirement.ignoreOutputCheck()))
                .toList();
        var planning = fluids.planClaims(claims);

        return new ResourcePlanningAdapter<>(planning::status, planning::advance);
    }

    private RecipeResourcePlanning prepareItemOutputs(int instances) {
        var claims = RecipeItemPreparation.inputCandidate(plan.recipe(), definition).outputs().stream()
                .filter(output -> !output.ignoreOutputCheck())
                .map(
                        output -> new RecipeCandidate.Output<>(
                                output.key(),
                                output.parallelUnaffected() && aggregateDefinition ? output.count() : Math
                                        .multiplyExact(output.count(), instances),
                                false,
                                output.ignoreOutputCheck()))
                .toList();
        if (claims.isEmpty()) {
            return new ResourcePlanningSequence(List.of());
        }
        if (layout == null) {
            var keys = new HashSet<ItemResourceKey>();
            claims.forEach(output -> keys.add(output.key()));
            layout = new ItemOutputLayout(plan.source(), keys);
        }
        var planning = layout.plan(RecipeCandidate.outputOnly(plan.recipe().id() + "/parallel_admission", claims));

        return new ResourcePlanningAdapter<>(planning::status, planning::advance);
    }

    int remainingBudget() {
        return remainingBudget;
    }

    void close() {
        arithmetic.close();
        inputFluids = null;
        if (search != null) {
            search.close();
            search = null;
        }
    }
}
