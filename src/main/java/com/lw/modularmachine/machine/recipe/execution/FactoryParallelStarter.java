package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.FactoryParallelBatch;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;

import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/** Admission, resource acquisition and atomic multi-run factory start. */
public final class FactoryParallelStarter {

    public enum Result {
        ADMITTED,
        EMPTY,
        LIMIT_REACHED,
        MIXED_RECIPES,
        STALE,
        UNSUPPORTED,
        STARTED,
        FAILED,
        CHECK_REJECTED,
        CHECK_PENDING,
        CHECK_ERROR,
        UPGRADE_COST_MISSING
    }

    public static Result commit(RecipeExecutionHost.Factory factory, String threadId, List<RecipeStartPlan> plans) {
        return commit(factory, threadId, plans, MachineConfig.FACTORY_SEARCH_WORK.get());
    }

    public static Result commit(RecipeExecutionHost.Factory factory, String threadId, List<RecipeStartPlan> plans, int workBudget) {
        return commit(factory, threadId, plans, workBudget, false);
    }

    public static Result commit(RecipeExecutionHost.Factory factory, String threadId, RecipeStartPlan plan, int count, int workBudget) {
        return commit(factory, threadId, Collections.nCopies(count, plan), workBudget, true);
    }

    private static Result commit(RecipeExecutionHost.Factory factory, String threadId, List<RecipeStartPlan> plans, int workBudget, boolean repeated) {
        if (workBudget < 0) {
            throw new IllegalArgumentException("Negative factory start budget");
        }
        var uniquePlans = repeated && !plans.isEmpty() ? List.of(plans.getFirst()) : plans.stream().distinct().toList();
        var admission = planAdmission(factory, threadId, plans, uniquePlans, plans.size(), plans.size(), plans.size());
        if (admission.result() != Result.ADMITTED) {
            return admission.result();
        }
        if (!factory.runState().beginRunStart(threadId)) {
            return Result.LIMIT_REACHED;
        }
        boolean committed = false;
        var resources = new FactoryStartupResources(factory, threadId);
        var patterns = resources.inputs.patterns;
        RecipeResourceExecutionRegistry.Prepared additionalResources = null;
        try {
            var inputs = plans.getFirst().prepareInputLimit(plans.size(), workBudget);
            workBudget -= inputs.workUsed();
            if (!inputs.complete()) {
                return Result.CHECK_PENDING;
            }
            if (inputs.maximum() < plans.size()) {
                return Result.LIMIT_REACHED;
            }
            var nativeRecipe = MachineRecipeService.definitionForStart(factory, plans.get(0));
            if (nativeRecipe.isEmpty()) {
                return Result.UNSUPPORTED;
            }
            var first = plans.getFirst();
            if (RecipeItemPreparation.transformsOutputs(nativeRecipe.orElseThrow())) {
                first.withOutputPreparationContext(threadId);
            }
            // The input cursor reads the captured ticket. Revalidate live contents after it
            // finishes.
            var batch = repeated ? first.independentInputs(plans.size(), workBudget) : RecipeStartPlan
                    .combineInputs(plans, workBudget);
            if (!batch.complete()) {
                return Result.CHECK_PENDING;
            }
            var allocated = batch.plan();
            if (allocated == null) {
                return stale("batch-input-allocation");
            }
            int checkBudget = workBudget - batch.workUsed();
            for (var plan : uniquePlans) {
                if (plan.factoryChecksCurrent(factory, threadId)) {
                    continue;
                }
                var checked = plan.advanceFactoryChecks(factory, threadId, checkBudget);
                checkBudget -= checked.workUsed();
                switch (checked.status()) {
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
                        return stale("factory-checks");
                    }
                    case ALLOWED -> {}
                }
            }
            if (RecipeItemPreparation.transformsOutputs(nativeRecipe.orElseThrow()) && !plans.getFirst().hasPreparedOutputStarts(plans.size())) {
                int preparedOutputs = plans.getFirst().prepareParallel(nativeRecipe.orElseThrow(), plans.size(), checkBudget);
                checkBudget = plans.getFirst().parallelBudgetRemaining();
                if (preparedOutputs < 0) {
                    return Result.CHECK_PENDING;
                }
                if (preparedOutputs != plans.size()) {
                    return Result.CHECK_REJECTED;
                }
            }
            var outputCheck = first
                    .prepareStartOutputs(nativeRecipe.orElseThrow(), first.source(), plans.size(), checkBudget, true);
            checkBudget -= outputCheck.workUsed();
            if (outputCheck.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            if (outputCheck.status() != RecipeResourcePlanning.Status.READY) {
                return stale("output-check");
            }
            var startState = factory.upgradeStartState(threadId);
            if (startState == null) {
                return Result.STALE;
            }
            var upgrades = startState.upgradeSnapshot();
            var startCosts = plans.getFirst().prepareFactoryStartup(factory, threadId, plans.size());
            if (!startCosts.current()) {
                return stale("startup-cost-scope");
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
                    return stale("startup-cost-preparation");
                }
                case READY -> {}
            }
            checkBudget -= prepared.workUsed();
            // Frozen declarations use detached logical bindings, not live quantities.
            // Finish that budgeted work before capturing full payment authority.
            var startPreparation = plans.getFirst()
                    .prepareStarts(nativeRecipe.orElseThrow(), first.source(), upgrades, plans.size(), 1, threadId, checkBudget);
            checkBudget -= startPreparation.workUsed();
            if (!startPreparation.complete()) {
                return Result.CHECK_PENDING;
            }
            var ticket = first.checkedTicket().orElse(null);
            if (ticket == null || !sameStartScope(uniquePlans, first, ticket) || RecipeResourceRequirements.missing(ticket, nativeRecipe.orElseThrow()).isPresent()) {
                return stale("checked-ticket-scope-or-required-resource");
            }
            var preparedStarts = startPreparation.starts();
            var runs = preparedStarts.stream().map(PreparedRecipeStart::run).toList();
            var fluidInputs = plans.getFirst()
                    .prepareFluidInputs(nativeRecipe.orElseThrow(), ticket, preparedStarts, false, checkBudget);
            checkBudget -= fluidInputs.workUsed();
            if (fluidInputs.status() == StartupFluidAllocation.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            if (fluidInputs.status() != StartupFluidAllocation.Status.READY) {
                return stale("startup-fluid-allocation");
            }
            var fluidDebits = fluidInputs.debits();
            var paidStart = plans.getFirst().preparePaidResources(ticket, preparedStarts, checkBudget);
            if (paidStart.status() == RecipeResourcePlanning.Status.PENDING) {
                return Result.CHECK_PENDING;
            }
            additionalResources = paidStart.prepared();
            if (additionalResources == null) {
                return stale("paid-resource-preparation");
            }
            resources.enlistAdditional(additionalResources);
            var replacements = resources.inputs.prepareItemDeductions(allocated, ticket);
            if (replacements == null) {
                return stale("item-deductions");
            }
            if (!RecipeItemPayments.apply(
                    ticket,
                    nativeRecipe.orElseThrow(),
                    plans.size(),
                    false,
                    plans.getFirst().inputChanceSeed(),
                    replacements,
                    allocated.inputAllocation())) {
                return stale("item-payment-witness");
            }
            if (uniquePlans.stream().anyMatch(plan -> !plan.factoryAdmissionCurrent(factory, threadId))) {
                return stale("factory-admission-after-payment-proof");
            }
            var inputCheck = RecipeItemPreparation.checkInputs(
                    nativeRecipe.orElseThrow(),
                    ticket,
                    ticket.callbackThread(threadId),
                    plans.size(),
                    runs.getFirst(),
                    allocated.inputAllocation());
            if (runs.stream().anyMatch(run -> !run.preparedItemCallbacksCurrent()) || !plans.getFirst().preparedOutputsCurrent(plans.size()) || uniquePlans.stream()
                    .anyMatch(plan -> !plan.factoryAdmissionCurrent(factory, threadId) || !plan.catalog().isCurrent()) || !startCosts.current()) {
                return stale("factory-admission-or-prepared-dependencies");
            }
            if (inputCheck != RecipeItemCallbackService.InputCheck.ALLOWED) {
                return switch (inputCheck) {
                    case REJECTED -> Result.CHECK_REJECTED;
                    case ERROR -> Result.CHECK_ERROR;
                    default -> stale(
                            "item-input-check-" + inputCheck + "-allocationMatches=" + allocated.inputAllocation()
                                    .matchesInstances(plans.size()) + "-runInstances=" + runs.getFirst().parallelInstances());
                };
            }
            if (!factory
                    .recipeThreadAllowed(threadId, runs.getFirst().recipeId(), nativeRecipe.orElseThrow().executionOptions())) {
                return stale("recipe-thread-eligibility");
            }
            resources.inputs.bindPatterns(ticket, runs, fluidDebits);
            additionalResources.addPatterns(patterns);
            if (!additionalResources.current()) {
                return stale("prepared-resources-before-acquire");
            }
            if (!energyTotalsFit(runs)) {
                return Result.LIMIT_REACHED;
            }
            if (!plans.getFirst().startOutputsCurrent(nativeRecipe.orElseThrow(), plans.size(), true)) {
                return stale("start-outputs-before-acquire");
            }
            if (!RecipeCommitGuard.validate(ticket) || !first.selectionCurrentForPayment()) {
                return stale("current-contents-before-acquire");
            }
            patterns.reserve();
            resources.inputs.reserve(ticket, fluidDebits);
            additionalResources.reserveHatches();
            startCosts.acquireInto(resources.upgradeLeases());
            patterns.apply();
            additionalResources.writeHatches();
            if (runs.stream().anyMatch(run -> !run.preparedItemCallbacksCurrent())) {
                return stale("item-callbacks-after-acquire");
            }
            if (!resources.inputs.pay(replacements, fluidDebits)) {
                return stale("fluid-debit");
            }
            factory.runState().installRuns(threadId, runs);
            committed = true;
            return Result.STARTED;
        } catch (UpgradeRecipeCheckHandlers.StaleException stale) {
            return stale("stale-exception");
        } catch (RecipeItemPayments.InconclusiveAllocationException inconclusive) {
            throw inconclusive;
        } catch (RuntimeException failure) {
            ModularMachine.LOGGER
                    .warn("Factory parallel start failed at {} for thread {}", factory.getBlockPos(), threadId, failure);
            return Result.FAILED;
        } finally {
            resources.resolve(committed);
            if (committed) {
                resources.publishCommitted();
            }
        }
    }

    private static Result stale(String stage) {
        ModularMachine.LOGGER.debug("Factory parallel start became stale during {}", stage);
        return Result.STALE;
    }

    /**
     * Recheck the actual frozen batch before acquiring any startup resource lease.
     */
    static boolean energyTotalsFit(List<FrozenRecipeRun> runs) {
        var inputs = new HashMap<String, Long>();
        var outputs = new HashMap<String, Long>();
        try {
            for (var run : runs) {
                if (run.energyPerTick() > 0) {
                    inputs.merge(run.selectors().energyInput(), run.energyPerTick(), Math::addExact);
                }
                if (run.energyOutputPerTick() > 0) {
                    outputs.merge(run.selectors().energyOutput(), run.energyOutputPerTick(), Math::addExact);
                }
            }
        } catch (ArithmeticException overflow) {
            return false;
        }

        return true;
    }

    private static boolean sameStartScope(List<RecipeStartPlan> uniquePlans, RecipeStartPlan first, RecipeExecutionTicket ticket) {
        for (var plan : uniquePlans) {
            if (plan == first) {
                continue; // The caller already obtained its checked ticket.
            }
            if (!plan.validateForStart() || plan.source().inputGroup() != ticket.inputGroup() || !RecipeStartPlan.samePatternScope(plan.source(), ticket) || plan.catalog() != first.catalog() || !plan.recipe().id().equals(first.recipe().id())) {
                return false;
            }
        }

        return true;
    }

    public record Admission(Result result, FactoryParallelBatch batch) {

        public Admission {
            if (result == Result.ADMITTED && batch == null || result != Result.ADMITTED && batch != null) {
                throw new IllegalArgumentException("Invalid factory parallel admission");
            }
        }
    }

    private FactoryParallelStarter() {}

    /**
     * Read-only admission from supplied capacities; commit owns the budgeted input
     * proof.
     */
    public static Admission admit(RecipeExecutionHost.Factory factory, String threadId, List<RecipeStartPlan> plans, int inputCapacity, int outputCapacity, int startBudget) {
        var uniquePlans = plans.stream().distinct().toList();
        var admission = planAdmission(factory, threadId, plans, uniquePlans, inputCapacity, outputCapacity, startBudget);
        if (admission.result() == Result.ADMITTED && uniquePlans.stream().anyMatch(plan -> !plan.validateForStart())) {
            return new Admission(Result.STALE, null);
        }
        return admission;
    }

    private static Admission planAdmission(RecipeExecutionHost.Factory factory, String threadId, List<RecipeStartPlan> plans, List<RecipeStartPlan> uniquePlans, int inputCapacity, int outputCapacity, int startBudget) {
        Objects.requireNonNull(factory, "factory");
        Objects.requireNonNull(plans, "plans");
        var thread = threadId == null ? null : factory.upgradeStartState(threadId);
        if (thread == null || plans.isEmpty()) {
            return new Admission(plans.isEmpty() ? Result.EMPTY : Result.STALE, null);
        }
        int threadLimit = factory.effectiveParallelLimit(threadId);
        if (plans.size() > threadLimit) {
            return new Admission(Result.LIMIT_REACHED, null);
        }
        var first = plans.get(0);
        if (first == null) {
            return new Admission(Result.STALE, null);
        }
        var definition = MachineRecipeService.definitionForStart(factory, first).orElse(null);
        if (definition == null) {
            return new Admission(Result.STALE, null);
        }
        if (plans.size() > 1 && !definition.parallelized()) {
            return new Admission(Result.LIMIT_REACHED, null);
        }
        int energyLimit = FrozenRecipeFactory.energyTickLimit(
                threadLimit,
                definition.energyPerTick(),
                definition.energyOutputPerTick(),
                thread.upgradeSnapshot());
        if (plans.size() > energyLimit) {
            return new Admission(Result.LIMIT_REACHED, null);
        }
        var recipeId = first.recipe().id();
        for (var plan : uniquePlans) {
            if (plan == null || !recipeId.equals(plan.recipe().id())) {
                return new Admission(Result.MIXED_RECIPES, null);
            }
            if (plan.source().owner() != factory || !plan.factoryPlanningCurrent()) {
                return new Admission(Result.STALE, null);
            }
            if (RecipeResourceRequirements.missing(plan.source(), definition).isPresent()) {
                return new Admission(Result.STALE, null);
            }
        }
        try {
            return new Admission(
                    Result.ADMITTED,
                    FactoryParallelBatch.plan(
                            Objects.requireNonNull(ResourceLocation.tryParse(recipeId)),
                            definition.parallelized() ? energyLimit : 1,
                            inputCapacity,
                            outputCapacity,
                            startBudget,
                            1));
        } catch (RuntimeException invalid) {
            return new Admission(Result.STALE, null);
        }
    }
}
