package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import java.util.List;

/** Atomic item-input commit for one independent factory channel. */
public final class FactoryRecipeStarter {

    public enum Result {
        STARTED,
        BUSY,
        STALE,
        UNMANAGED_RECIPE,
        FAILED,
        CHECK_REJECTED,
        CHECK_PENDING,
        CHECK_ERROR,
        UPGRADE_COST_MISSING
    }

    private FactoryRecipeStarter() {}

    public static Result start(RecipeExecutionHost.Factory factory, String threadId, RecipeStartPlan plan) {
        return start(factory, threadId, plan, MachineConfig.FACTORY_SEARCH_WORK.get());
    }

    public static Result start(RecipeExecutionHost.Factory factory, String threadId, RecipeStartPlan plan, int workBudget) {
        if (workBudget < 0) {
            throw new IllegalArgumentException("Negative factory start budget");
        }
        if (factory == null || threadId == null || plan == null || !factory.runState().beginRunStart(threadId)) {
            return Result.BUSY;
        }
        boolean committed = false;
        var resources = new FactoryStartupResources(factory, threadId);
        var patterns = resources.inputs.patterns;
        RecipeResourceExecutionRegistry.Prepared additionalResources = null;
        try {
            var nativeRecipe = MachineRecipeService.definitionForStart(factory, plan);
            if (nativeRecipe.isEmpty()) {
                return Result.UNMANAGED_RECIPE;
            }
            int checkBudget = workBudget;
            var admission = plan.advanceFactoryChecks(factory, threadId, checkBudget);
            checkBudget -= admission.workUsed();
            switch (admission.status()) {
                case REJECTED -> {
                    return Result.CHECK_REJECTED;
                }
                case PENDING -> {
                    return Result.CHECK_PENDING;
                }
                case ERROR -> {
                    return Result.CHECK_ERROR;
                }
                case STALE -> {
                    return Result.STALE;
                }
                case ALLOWED -> {}
            }
            var inputs = plan.prepareInputLimit(1, checkBudget);
            checkBudget -= inputs.workUsed();
            if (!inputs.complete()) {
                return Result.CHECK_PENDING;
            }
            var checked = plan.checkedTicket();
            if (checked.isEmpty() || inputs.maximum() < 1) {
                return Result.STALE;
            }
            var ticket = checked.orElseThrow();
            if (RecipeResourceRequirements.missing(ticket, nativeRecipe.orElseThrow()).isPresent()) {
                return Result.STALE;
            }
            if (RecipeItemPreparation.transformsOutputs(nativeRecipe.orElseThrow()) && !plan.hasPreparedOutputStarts(1)) {
                plan.withOutputPreparationContext(threadId);
                int preparedOutputs = plan.prepareParallel(nativeRecipe.orElseThrow(), 1, checkBudget);
                checkBudget = plan.parallelBudgetRemaining();
                if (preparedOutputs < 0) {
                    return Result.CHECK_PENDING;
                }
                if (preparedOutputs == 0) {
                    return Result.CHECK_REJECTED;
                }
            }
            var outputCheck = plan.prepareStartOutputs(nativeRecipe.orElseThrow(), ticket, 1, checkBudget, false);
            checkBudget -= outputCheck.workUsed();
            if (outputCheck.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            if (outputCheck.status() != RecipeResourcePlanning.Status.READY) {
                return Result.STALE;
            }
            var replacements = resources.inputs.prepareItemDeductions(plan, ticket);
            if (replacements == null) {
                return Result.STALE;
            }
            var startCosts = plan.prepareFactoryStartup(factory, threadId, 1);
            if (!startCosts.current()) {
                return Result.STALE;
            }
            if (!startCosts.payable()) {
                return Result.UPGRADE_COST_MISSING;
            }
            var prepared = startCosts.advance(checkBudget);
            switch (prepared.status()) {
                case PENDING -> {
                    return Result.CHECK_PENDING;
                }
                case ERROR -> {
                    return Result.CHECK_ERROR;
                }
                case STALE -> {
                    return Result.STALE;
                }
                case READY -> {}
            }
            var startState = factory.upgradeStartState(threadId);
            if (startState == null) {
                return Result.STALE;
            }
            var upgrades = startState.upgradeSnapshot();
            checkBudget -= prepared.workUsed();
            var startPreparation = plan
                    .prepareStarts(nativeRecipe.orElseThrow(), ticket, upgrades, 1, 1, threadId, checkBudget);
            checkBudget -= startPreparation.workUsed();
            if (!startPreparation.complete()) {
                return Result.CHECK_PENDING;
            }
            var preparedStart = startPreparation.starts().getFirst();
            var run = preparedStart.run();
            var fluidInputs = plan
                    .prepareFluidInputs(nativeRecipe.orElseThrow(), ticket, List.of(preparedStart), false, checkBudget);
            checkBudget -= fluidInputs.workUsed();
            if (fluidInputs.status() == StartupFluidAllocation.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            if (fluidInputs.status() != StartupFluidAllocation.Status.READY) {
                return Result.STALE;
            }
            var fluidDebits = fluidInputs.debits();
            var paidStart = plan.preparePaidResources(ticket, List.of(preparedStart), checkBudget);
            if (paidStart.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            additionalResources = paidStart.prepared();
            if (additionalResources == null) {
                return Result.STALE;
            }
            resources.enlistAdditional(additionalResources);
            var inputCheck = RecipeItemPreparation
                    .checkInputs(nativeRecipe.orElseThrow(), ticket, ticket.callbackThread(threadId), 1, run, plan.inputAllocation());
            if (inputCheck != RecipeItemCallbackService.InputCheck.ALLOWED) {
                if (!plan.factoryAdmissionCurrent(factory, threadId) || !startCosts.current() || !plan.catalog().isCurrent()) {
                    return Result.STALE;
                }
                return switch (inputCheck) {
                    case REJECTED -> Result.CHECK_REJECTED;
                    case ERROR -> Result.CHECK_ERROR;
                    default -> Result.STALE;
                };
            }
            if (!RecipeItemPayments.apply(
                    ticket,
                    nativeRecipe.orElseThrow(),
                    1,
                    false,
                    plan.inputChanceSeed(),
                    replacements,
                    plan.inputAllocation())) {
                return Result.STALE;
            }
            if (!plan.factoryAdmissionCurrent(factory, threadId) || !plan.preparedOutputsCurrent(1) || !run.preparedItemCallbacksCurrent() || !factory.recipeThreadAllowed(threadId, run.recipeId(), nativeRecipe.orElseThrow().executionOptions())) {
                return Result.STALE;
            }
            resources.inputs.bindPatterns(ticket, List.of(run), fluidDebits);
            additionalResources.addPatterns(patterns);
            if (!additionalResources.current() || !plan.startOutputsCurrent(nativeRecipe.orElseThrow(), 1, false) || !RecipeCommitGuard.validate(ticket) || !plan.selectionCurrentForPayment()) {
                return Result.STALE;
            }
            patterns.reserve();
            resources.inputs.reserve(ticket, fluidDebits);
            additionalResources.reserveHatches();
            startCosts.acquireInto(resources.upgradeLeases());
            patterns.apply();
            additionalResources.writeHatches();
            if (!run.preparedItemCallbacksCurrent()) {
                return Result.STALE;
            }
            if (!resources.inputs.pay(replacements, fluidDebits)) {
                return Result.STALE;
            }
            factory.runState().installRun(threadId, run);
            committed = true;
            return Result.STARTED;
        } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
            return Result.STALE;
        } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
            throw inconclusive;
        } catch (RuntimeException failure) {
            ModularMachine.LOGGER.warn("Factory recipe start failed at {}", factory.getBlockPos(), failure);
            return Result.FAILED;
        } finally {
            resources.resolve(committed);
            if (committed) {
                resources.publishCommitted();
            }
        }
    }
}
