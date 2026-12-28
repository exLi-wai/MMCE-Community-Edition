package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;

import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Main-thread in-memory atomicity for owned item buses plus the controller's
 * paid run record.
 */
public final class AtomicRecipeStarter {

    private AtomicRecipeStarter() {}

    public enum Result {

        STARTED,
        STARTED_WITH_NOTIFICATION_ERROR,
        ALREADY_RUNNING,
        BUSY,
        STALE,
        CHECK_REJECTED,
        UNMANAGED_RECIPE,
        FAILED;

        public boolean committed() {
            return this == STARTED || this == STARTED_WITH_NOTIFICATION_ERROR;
        }
    }

    public static Result start(RecipeStartPlan plan) {
        return start(plan, MachineConfig.RECIPE_OUTPUT_WORK.get());
    }

    static Result start(RecipeStartPlan plan, int budget) {
        if (budget < 0) {
            throw new IllegalArgumentException("Negative recipe start budget");
        }
        Objects.requireNonNull(plan, "plan");
        plan.source().requireServerThread();
        if (!(plan.source().owner() instanceof RecipeExecutionHost.Ordinary controller)) {
            return Result.STALE;
        }
        if (controller.recipeStartInProgress()) {
            return Result.BUSY;
        }
        if (controller.runningRecipe().isPresent()) {
            return Result.ALREADY_RUNNING;
        }
        if (!controller.structureSchemaSupported() || controller.isRemoved()) {
            return Result.STALE;
        }
        if (budget == 0) {
            return Result.BUSY;
        }
        // A structure predicate can reenter this controller during validation.
        try (var owner = controller.runState().tryAcquireStart()) {
            return owner == null ? Result.STALE : start(controller, plan, budget, owner);
        }
    }

    private static Result start(RecipeExecutionHost.Ordinary controller, RecipeStartPlan plan, int budget, RecipeExecutionHost.RunLease owner) {
        if (!plan.validateForStart()) {
            var source = plan.source();
            if (plan.catalog().isCurrent() && source.revalidateStructure() && itemHatchesBusy(source)) {
                return Result.BUSY;
            }
            return Result.STALE;
        }
        var nativeRecipe = MachineRecipeService.definitionForStart(controller, plan);
        if (nativeRecipe.isEmpty()) {
            return Result.UNMANAGED_RECIPE;
        }
        String thread = plan.source().defaultRecipeThread();
        if (!controller.recipeThreadAllowed(thread, ResourceLocation.parse(plan.recipe().id()), nativeRecipe.orElseThrow().executionOptions())) {
            return Result.STALE;
        }
        if (RecipeResourceRequirements.missing(plan.source(), nativeRecipe.orElseThrow()).isPresent()) {
            return Result.STALE;
        }
        var checks = plan.advanceFactoryChecks(controller, thread, budget);
        budget -= checks.workUsed();
        if (checks.status() == UpgradeRecipeCheckHandlers.Status.PENDING) {
            return Result.BUSY;
        }
        if (checks.status() != UpgradeRecipeCheckHandlers.Status.ALLOWED) {
            return checks.status() == UpgradeRecipeCheckHandlers.Status.ERROR ? Result.FAILED : Result.STALE;
        }
        int limit = Math.min(plan.source().planningParallelLimit(thread), UpgradeStartCosts.maxRuns(controller));
        if (limit < 1) {
            return Result.STALE;
        }
        int instances;
        try {
            instances = plan.prepareParallel(nativeRecipe.orElseThrow(), limit, budget);
            budget = plan.parallelBudgetRemaining();
        } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
            return Result.STALE;
        } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
            throw inconclusive;
        } catch (RuntimeException failed) {
            ModularMachine.LOGGER.warn("Recipe output preparation failed at {}", controller.getBlockPos(), failed);
            return Result.FAILED;
        }
        if (instances < 0) {
            return Result.BUSY;
        }
        if (instances == 0) {
            return plan.modifiedOutputsRejected() ? Result.CHECK_REJECTED : Result.STALE;
        }
        var startup = plan.prepareFactoryStartup(controller, thread, instances);
        var startupResult = startup.advance(budget);
        if (startupResult.status() == UpgradeStartCosts.Status.PENDING) {
            return Result.BUSY;
        }
        if (startupResult.status() != UpgradeStartCosts.Status.READY || !startup.payable()) {
            return startupResult.status() == UpgradeStartCosts.Status.ERROR ? Result.FAILED : Result.STALE;
        }
        budget -= startupResult.workUsed();
        var inputs = plan.scaled(instances, budget);
        if (!inputs.complete()) {
            return Result.BUSY;
        }
        budget -= inputs.workUsed();
        var effectivePlan = inputs.plan();
        if (effectivePlan == null) {
            return Result.STALE;
        }
        if (itemHatchesBusy(effectivePlan.source())) {
            return Result.BUSY;
        }
        RecipeResourceExecutionRegistry.Prepared additionalResources = null;
        var upgradeLeases = new ArrayList<UpgradeBusBlockEntity.StartCostLease>();
        var resourceTransaction = new RecipeResourceTransaction();
        var startupInputs = new RecipeStartupInputs(resourceTransaction);
        var patterns = startupInputs.patterns;
        resourceTransaction.phase().track(upgradeLeases, UpgradeBusBlockEntity.StartCostLease::resolve);
        resourceTransaction.phase().enlist(owner);
        var additionalResourcePhase = resourceTransaction.phase();
        boolean committed = false;
        FrozenRecipeRun startedRun = null;
        try {
            var checked = effectivePlan.checkedTicket();
            if (checked.isEmpty() || RecipeResourceRequirements.missing(checked.orElseThrow(), nativeRecipe.orElseThrow()).isPresent()) {
                return Result.STALE;
            }
            int resourceBudget = budget;
            var outputCheck = plan
                    .prepareStartOutputs(nativeRecipe.orElseThrow(), checked.orElseThrow(), instances, resourceBudget, false);
            if (outputCheck.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.BUSY;
            }
            if (outputCheck.status() != RecipeResourcePlanning.Status.READY) {
                return Result.STALE;
            }
            // Allocation, codecs, predicates and callbacks precede inventory leases.
            resourceBudget -= outputCheck.workUsed();
            var startPreparation = plan.prepareStarts(
                    nativeRecipe.orElseThrow(),
                    checked.orElseThrow(),
                    plan.source().ordinaryUpgrades(),
                    1,
                    instances,
                    thread,
                    resourceBudget);
            resourceBudget -= startPreparation.workUsed();
            if (!startPreparation.complete()) {
                return Result.BUSY;
            }
            var preparedStart = startPreparation.starts().getFirst();
            var run = preparedStart.run();
            var fluidInputs = plan.prepareFluidInputs(
                    nativeRecipe.orElseThrow(),
                    checked.orElseThrow(),
                    List.of(preparedStart),
                    true,
                    resourceBudget);
            resourceBudget -= fluidInputs.workUsed();
            if (fluidInputs.status() == StartupFluidAllocation.Status.PENDING) {
                return Result.BUSY;
            }
            if (fluidInputs.status() != StartupFluidAllocation.Status.READY) {
                return Result.STALE;
            }
            var fluidDebits = fluidInputs.debits();
            var paidStart = plan.preparePaidResources(checked.orElseThrow(), List.of(preparedStart), resourceBudget);
            if (paidStart.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.BUSY;
            }
            additionalResources = paidStart.prepared();
            if (additionalResources == null) {
                return Result.STALE;
            }
            additionalResourcePhase.enlist(additionalResources);
            var inputCheck = RecipeItemPreparation.checkInputs(
                    nativeRecipe.orElseThrow(),
                    checked.orElseThrow(),
                    checked.orElseThrow().callbackThread(thread),
                    instances,
                    run,
                    effectivePlan.inputAllocation());
            if (inputCheck != RecipeItemCallbackService.InputCheck.ALLOWED) {
                if (!plan.factoryAdmissionCurrent(controller, thread) || !startup.current() || !plan.catalog().isCurrent()) {
                    return Result.STALE;
                }
                return switch (inputCheck) {
                    case REJECTED -> Result.CHECK_REJECTED;
                    case ERROR -> Result.FAILED;
                    default -> Result.STALE;
                };
            }
            startedRun = run;
            var replacements = startupInputs.prepareItemDeductions(effectivePlan, checked.orElseThrow());
            if (replacements == null) {
                return Result.STALE;
            }
            if (!RecipeItemPayments.apply(
                    checked.orElseThrow(),
                    nativeRecipe.orElseThrow(),
                    instances,
                    true,
                    plan.inputChanceSeed(),
                    replacements,
                    effectivePlan.inputAllocation())) {
                return Result.STALE;
            }
            if (!plan.factoryAdmissionCurrent(controller, thread) || !startup.current() || !additionalResources.current() || !plan.preparedOutputsCurrent(instances) || !run.preparedItemCallbacksCurrent()) {
                return Result.STALE;
            }
            // No external callbacks, codecs, equality predicates or world writes after
            // acquisition.
            startupInputs.bindPatterns(checked.orElseThrow(), List.of(run), fluidDebits);
            additionalResources.addPatterns(patterns);
            if (!plan.startOutputsCurrent(nativeRecipe.orElseThrow(), instances, false) || !RecipeCommitGuard.validate(checked.orElseThrow()) || !effectivePlan.selectionCurrentForPayment()) {
                return Result.STALE;
            }
            patterns.reserve();
            startupInputs.reserve(checked.orElseThrow(), fluidDebits);
            additionalResources.reserveHatches();
            startup.acquireInto(upgradeLeases);
            patterns.apply();
            additionalResources.writeHatches();
            if (!run.preparedItemCallbacksCurrent()) {
                return Result.STALE;
            }
            if (!startupInputs.pay(replacements, fluidDebits)) {
                return Result.STALE;
            }
            owner.install(run);
            committed = true;
        } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
            return Result.STALE;
        } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
            throw inconclusive;
        } catch (RuntimeException failure) {
            ModularMachine.LOGGER
                    .warn("Recipe start aborted before resource commit at {}", controller.getBlockPos(), failure);
            return Result.FAILED;
        } finally {
            resourceTransaction.resolve(committed);
        }
        patterns.publish();
        additionalResources.publish();
        UpgradeStartCosts.publish(controller, upgradeLeases);
        boolean warning = false;
        try {
            controller.setChanged();
        } catch (RuntimeException error) {
            warning = true;
            ModularMachine.LOGGER.warn("Committed run dirty notification failed", error);
        }
        UpgradeLifecyclePublisher.recipeStarted(controller, thread, List.of(startedRun));
        warning |= startupInputs.publishHatches();
        return warning ? Result.STARTED_WITH_NOTIFICATION_ERROR : Result.STARTED;
    }

    private static boolean itemHatchesBusy(RecipeExecutionTicket ticket) {
        for (var hatch : ticket.hatches()) {
            if (!hatch.patternInput() && hatch.kind().resource() == ResourceType.ITEM && hatch.resources().resourceTransactionInProgress() && hatch.sameLiveStamp(ticket.level())) {
                return true;
            }
        }

        return false;
    }
}
