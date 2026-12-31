package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.ResourcePlanningSequence;

import java.util.List;

/**
 * Pure-snapshot binary admission; -1 means yield, zero means no feasible batch.
 */
final class ParallelRecipeAdmission {

    private final RecipeStartPlan plan;
    private final MachineRecipe definition;
    private final NativeOutputAdmission outputs;
    private final boolean aggregateDefinition;
    private final ParallelArithmeticPlanning arithmetic;
    private RecipeFluidInputLimit inputFluids;
    private ParallelAdmissionSearch search;
    private int remainingBudget;

    ParallelRecipeAdmission(RecipeStartPlan plan, MachineRecipe definition, int limit, boolean aggregateDefinition, UpgradeSnapshot upgrades) {
        this.plan = plan;
        this.definition = definition;
        this.aggregateDefinition = aggregateDefinition;
        outputs = new NativeOutputAdmission(plan.source(), definition, plan.recipe(), aggregateDefinition);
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
                        () -> outputs.prepareFluids(instances),
                        () -> RecipeResourceExecutionRegistry.prepareAdmission(plan.source(), definition.resourceData(), instances),
                        () -> outputs.prepareItems(instances)));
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
