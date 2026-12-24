package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData.Phase;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity.StartCostLease;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.ControllerRunState;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.recipe.search.FluidOutputLayout;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeTickCosts.Status;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Server-owned multi-resource paid-run lifecycle; output and clearing the run
 * share one commit decision.
 */
public final class RecipeRunEngine {

    /**
     * Fallback for non-observable output inventories after a definitive space miss.
     */
    public static final int OUTPUT_RECHECK_TICKS = 5;

    private long lastAttempt = Long.MIN_VALUE;
    private RecipeRunStatus status = RecipeRunStatus.IDLE;
    private Work work;
    private UUID bindingRun;
    private StructureRoles binding;
    private boolean compatible;
    private String warned;

    private static final class Work {

        final FrozenRecipeRun run;
        final RecipeExecutionTicket ticket;
        final ItemOutputLayout layout;
        final FluidOutputLayout.Planning fluidPlan;
        final RecipeResourceExecutionRegistry.OutputPlanning resourcePlan;
        final ItemOutputLayout.Planning planner;

        Work(FrozenRecipeRun run, RecipeExecutionTicket ticket, ServerLevel level) {
            this.run = run;
            this.ticket = ticket;
            var claims = run.outputClaims(level.registryAccess());
            var candidate = claims.isEmpty() ? null : RecipeCandidate.outputOnly(run.recipeId() + "/" + run.runId(), claims);
            var keys = new HashSet<ItemResourceKey>();
            if (candidate != null) {
                for (var output : candidate.outputs()) {
                    keys.add(output.key());
                }
            }
            layout = new ItemOutputLayout(ticket, keys);
            fluidPlan = new FluidOutputLayout(ticket, level.registryAccess())
                    .planRequirements(run.fluidOutputRequirements(level.registryAccess()), run.selectors().fluidOutput());
            // Frozen extension entries and binding claims are captured when advance()
            // receives this ordinary controller's remaining output allowance.
            resourcePlan = RecipeResourceExecutionRegistry.prepareOutputs(ticket, List.of(run));
            planner = claims.isEmpty() ? null : layout.plan(candidate);
        }
    }

    private void clearWork() {
        var previous = work;
        work = null;
        if (previous != null) {
            previous.resourcePlan.close();
        }
    }

    public RecipeRunStatus status() {
        return status;
    }

    /**
     * Only a completed, blocked output plan may wait. Tick IO and pending work stay
     * active.
     */
    public boolean waitingForOutputSpace() {
        return status == RecipeRunStatus.OUTPUT_BLOCKED && work != null && work.run.pendingOutput();
    }

    public void restored() {
        invalidate();
        status = RecipeRunStatus.IDLE;
    }

    public void pauseForStructure() {
        invalidate();
        status = RecipeRunStatus.PAUSED;
    }

    public void started() {
        clearWork();
        binding = null;
        bindingRun = null;
        status = RecipeRunStatus.ADVANCED;
    }

    public void acknowledgeFinish() {
        if (status != RecipeRunStatus.FINISHED) {
            throw new IllegalStateException("No completed recipe to acknowledge");
        }
        clearWork();
        binding = null;
        bindingRun = null;
        status = RecipeRunStatus.IDLE;
    }

    /**
     * Keep lastAttempt: same-instance loads and topology changes cannot manufacture
     * a second tick.
     */
    public void invalidate() {
        clearWork();
        binding = null;
        bindingRun = null;
    }

    public RecipeRunStatus tick(MachineControllerBlockEntity controller, ServerLevel level) {
        if (!level.getServer().isSameThread()) {
            throw new IllegalStateException("Recipe run tick outside server thread");
        }
        if (RecipeLifecyclePublisher.isDispatching()) {
            return RecipeRunStatus.PAUSED;
        }
        long now = level.getGameTime();
        if (lastAttempt == now) {
            return status = RecipeRunStatus.WAITING_TICK;
        }
        lastAttempt = now;
        var run = controller.runningRecipe().orElse(null);
        if (run == null) {
            invalidate();
            return status = RecipeRunStatus.IDLE;
        }
        if (!qualified(controller, run) || !PatternRunSources.available(controller, run)) {
            clearWork();
            return status = controller.canCommitProduction() ? RecipeRunStatus.BINDING_CHANGED : RecipeRunStatus.PAUSED;
        }
        try {
            if (!run.pendingOutput()) {
                if (run.progress() < run.duration() && run.lastProgressTick() == now) {
                    return status = RecipeRunStatus.WAITING_TICK;
                }
                if (!CompletionOutputWork.prepare(controller, List.of(run))) {
                    return status = RecipeRunStatus.RESOURCE_PLANNING;
                }
                var preparation = controller.upgradeRuntimeWork().prepareRecipeTick("main", List.of(run));
                if (preparation != RecipeTickPreparation.Status.ALLOWED) {
                    return status = preparation == RecipeTickPreparation.Status.PENDING ? RecipeRunStatus.UPGRADE_DATA_PENDING : RecipeRunStatus.PAUSED;
                }
                if (!qualified(controller, run) || controller.runningRecipe().orElse(null) != run) {
                    return status = RecipeRunStatus.PAUSED;
                }
                var tickCosts = controller.upgradeRuntimeWork().prepare("main", List.of(run));
                if (tickCosts.status() == Status.INSUFFICIENT) {
                    return status = RecipeRunStatus.WAITING_UPGRADE_COST;
                }
                if (tickCosts.status() == Status.PENDING) {
                    return status = RecipeRunStatus.UPGRADE_DATA_PENDING;
                }
                if (tickCosts.status() != Status.READY) {
                    return status = RecipeRunStatus.UPGRADE_ERROR;
                }
                var resources = RecipeTickResources.prepare(controller, run, List.of(run));
                if (resources.status() != RecipeTickResources.Status.READY) {
                    var result = pausedStatus(resources.status());
                    if (resources.shortage() != null) {
                        return status = applyResourceFailure(controller, run, now, result, resources);
                    }
                    return status = result;
                }
                var beforeTick = run;
                var energyTicket = resources.inputTicket();
                var energyOutputs = resources.energy().outputs();
                var additionalResources = resources.additional();
                var patterns = new PatternInputTransaction();
                var tickCostLeases = new ArrayList<StartCostLease>();
                var resourceTransaction = new RecipeResourceTransaction();
                resourceTransaction.phase().enlist(energyOutputs);
                var inputs = new RecipeTickResources.EnergyInputs(resourceTransaction.phase());
                resourceTransaction.phase().track(tickCostLeases, StartCostLease::resolve);
                var ownerResources = resourceTransaction.phase();
                resourceTransaction.phase().enlist(additionalResources);
                resourceTransaction.phase().enlist(patterns);
                boolean commit = false;
                try {
                    additionalResources.addPatterns(patterns);
                    var owner = ownerResources
                            .enlist(controller.runState().acquireUpdate(run), ControllerRunState.RunUpdateLease::resolve);
                    var proof = controller.registration();
                    if (!tickCosts.current() || !controller.revalidateProduction(proof) || !qualified(controller, run) || !energyOutputs.current(energyTicket) || !additionalResources.current() || !tickCosts.versionsCurrent()) {
                        return status = RecipeRunStatus.PAUSED;
                    }
                    patterns.acquire();
                    tickCosts.acquireInto(tickCostLeases);
                    additionalResources.acquire();
                    if (!inputs.pay(resources.energy().debits(), RecipeTickResources.DebitOrder.RESERVE_ALL)) {
                        return status = RecipeRunStatus.STALE;
                    }
                    energyOutputs.acquire();
                    var advanced = run.advanced(now);
                    if (advanced.progress() == advanced.duration()) {
                        advanced = advanced.finished();
                    }
                    if (advanced == run) {
                        return status = RecipeRunStatus.WAITING_TICK;
                    }
                    owner.install(advanced);
                    commit = true;
                    run = advanced;
                } finally {
                    resourceTransaction.resolve(commit);
                }
                patterns.publish();
                energyOutputs.publish();
                additionalResources.publish();
                controller.upgradeRuntimeWork().clear(Phase.TICK, "main");
                UpgradeStartCosts.publish(controller, tickCostLeases);
                RecipeLifecyclePublisher.advanced(controller, beforeTick, run);
                inputs.publish();
                publishController(controller);
                if (controller.runningRecipe().orElse(null) != run) {
                    return status = RecipeRunStatus.STALE;
                }
                if (!run.pendingOutput()) {
                    return status = RecipeRunStatus.ADVANCED;
                }
            }
            return status = flush(controller, run, level);
        } catch (RuntimeException failure) {
            clearWork();
            String key = run.runId() + ":" + failure.getClass().getName() + ":" + failure.getMessage();
            if (!key.equals(warned)) {
                warned = key;
                ModularMachine.LOGGER.warn("Paid item run paused at {}: {}", controller.getBlockPos(), failure.getMessage());
            }
            return status = RecipeRunStatus.ERROR;
        }
    }

    private static RecipeRunStatus pausedStatus(RecipeTickResources.Status status) {
        return switch (status) {
            case PENDING -> RecipeRunStatus.RESOURCE_PLANNING;
            case STALE, ENERGY_UNAVAILABLE -> RecipeRunStatus.PAUSED;
            case MISSING_FLUID_OUTPUT -> RecipeRunStatus.MISSING_FLUID_OUTPUT;
            case MISSING_CHEMICAL_OUTPUT -> RecipeRunStatus.MISSING_CHEMICAL_OUTPUT;
            case OUTPUT_BLOCKED -> RecipeRunStatus.OUTPUT_BLOCKED;
            case WAITING_ENERGY -> RecipeRunStatus.WAITING_ENERGY;
            case MISSING_ENERGY_INPUT -> RecipeRunStatus.MISSING_ENERGY_INPUT;
            case MISSING_ENERGY_OUTPUT -> RecipeRunStatus.MISSING_ENERGY_OUTPUT;
            case MISSING_FLUID_INPUT -> RecipeRunStatus.MISSING_FLUID_INPUT;
            case MISSING_CHEMICAL_INPUT -> RecipeRunStatus.MISSING_CHEMICAL_INPUT;
            case MISSING_RESOURCE_INPUT -> RecipeRunStatus.MISSING_RESOURCE_INPUT;
            case WAITING_FLUID -> RecipeRunStatus.WAITING_FLUID;
            case WAITING_CHEMICAL -> RecipeRunStatus.WAITING_CHEMICAL;
            case WAITING_RESOURCE -> RecipeRunStatus.WAITING_RESOURCE;
            case READY -> throw new IllegalArgumentException("Prepared tick needs a commit decision");
        };
    }

    private RecipeRunStatus applyResourceFailure(MachineControllerBlockEntity controller, FrozenRecipeRun run, long tick, RecipeRunStatus result, RecipeTickResources resources) {
        var resource = resources.shortage();
        var decision = RecipeLifecyclePublisher.decideResourceFailure(controller, Optional.empty(), run, resource);
        if (controller.runningRecipe().orElse(null) != run || !controller.canCommitProduction() || !resources.stillUnavailable(controller, List.of(run))) {
            return RecipeRunStatus.PAUSED;
        }
        if (decision == RecipeLifecycleEvents.FailureDecision.DISCARD) {
            PatternInputTransaction patternRelease;
            try {
                patternRelease = PatternInputTransaction.release(controller, List.of(run));
            } catch (RuntimeException unavailable) {
                return RecipeRunStatus.PAUSED;
            }
            var resourceTransaction = new RecipeResourceTransaction();
            var owner = resourceTransaction.phase()
                    .enlist(controller.runState().acquireUpdate(run), ControllerRunState.RunUpdateLease::resolve);
            resourceTransaction.phase().enlist(patternRelease);
            boolean commit = false;
            try {
                patternRelease.acquire();
                owner.installDiscard();
                commit = true;
            } finally {
                resourceTransaction.resolve(commit);
            }
            if (commit) {
                patternRelease.publish();
                RecipeLifecyclePublisher.resourceDiscarded(controller, run, resource);
                publishController(controller);
            }
            return result;
        }
        var adjusted = RecipeLifecyclePublisher.applyFailureDecision(run, tick, decision);
        if (adjusted == run) {
            return result;
        }
        var owner = controller.runState().acquireUpdate(run);
        boolean commit = false;
        try {
            owner.installFailure(adjusted);
            commit = true;
        } finally {
            owner.resolve(commit);
        }
        if (commit) {
            RecipeLifecyclePublisher.resourceFailed(controller, run, adjusted, resource);
            publishController(controller);
        }

        return result;
    }

    private boolean qualified(MachineControllerBlockEntity controller, FrozenRecipeRun run) {
        var current = controller.registration();
        if (current == null || !controller.canCommitProduction() || !controller.machineId().equals(run.machineId()) || controller.runningRecipe().orElse(null) != run || controller.registration() != current) {
            return false;
        }
        if (binding != current.roles() || !run.runId().equals(bindingRun)) {
            binding = current.roles();
            bindingRun = run.runId();
            compatible = run.matchesBindings(current);
        }
        return compatible;
    }

    private RecipeRunStatus blockedOutput(Work active) {
        if (!active.ticket.dependenciesCurrent()) {
            clearWork();
        }
        return RecipeRunStatus.OUTPUT_BLOCKED;
    }

    private RecipeRunStatus flush(MachineControllerBlockEntity controller, FrozenRecipeRun run, ServerLevel level) {
        if (!qualified(controller, run)) {
            clearWork();
            return RecipeRunStatus.PAUSED;
        }
        // A definitive miss must recapture live space on wake, even for an external
        // inventory without a reliable change stamp. The paid run owns the outputs.
        if (work == null || work.run != run || waitingForOutputSpace() || !work.ticket.dependenciesCurrent()) {
            clearWork();
            var captured = RecipeExecutionTicket.captureOutputs(controller);
            if (captured.isEmpty()) {
                return RecipeRunStatus.PAUSED;
            }
            work = new Work(run, captured.orElseThrow(), level);
        }
        var active = work;
        int budget = MachineConfig.RECIPE_OUTPUT_WORK.get();
        if (active.fluidPlan.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            var fluidResult = active.fluidPlan.advance(budget);
            budget -= fluidResult.workUsed();
        }
        if (active.fluidPlan.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            return RecipeRunStatus.OUTPUT_PLANNING;
        }
        if (active.fluidPlan.status() == RecipePlanner.Status.NO_MATCH) {
            return blockedOutput(active);
        }
        var fluidAdditions = active.fluidPlan.additions();
        if (active.resourcePlan.status() != RecipePlanner.Status.SELECTED) {
            var result = active.resourcePlan.advance(budget);
            budget -= result.workUsed();
        }
        if (active.resourcePlan.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
            return RecipeRunStatus.OUTPUT_PLANNING;
        }
        if (active.resourcePlan.status() == RecipePlanner.Status.NO_MATCH) {
            return blockedOutput(active);
        }
        var replacements = Map.<String, ItemOutputLayout.Replacement>of();
        if (active.planner != null) {
            var result = active.planner.advance(budget);
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                return RecipeRunStatus.OUTPUT_PLANNING;
            }
            if (result.status() == RecipePlanner.Status.NO_MATCH) {
                return blockedOutput(active);
            }
            // A selected plan may discard every optional output when no space remains.
            replacements = active.planner.prepare(active.ticket);
        }
        var runtime = controller.upgradeRuntimeWork().prepare(Phase.FINISHED, "main", List.of(run));
        switch (runtime.status()) {
            case PENDING -> {
                return RecipeRunStatus.UPGRADE_DATA_PENDING;
            }
            case INSUFFICIENT -> {
                return RecipeRunStatus.WAITING_UPGRADE_COST;
            }
            case ERROR, INVALID -> {
                return RecipeRunStatus.UPGRADE_ERROR;
            }
            case READY -> {}
        }
        if (!runtime.current()) {
            return RecipeRunStatus.STALE;
        }
        var checked = active.ticket.currentForCommit();
        if (checked.isEmpty() || !qualified(controller, run) || !runtime.versionsCurrent()) {
            clearWork();
            return RecipeRunStatus.STALE;
        }
        var upgradeLeases = new ArrayList<StartCostLease>();
        var resourceTransaction = new RecipeResourceTransaction();
        var writes = new RecipeOutputWrites(resourceTransaction, RecipeOutputWrites.Scope.ALL_ITEM_OUTPUTS);
        resourceTransaction.phase().track(upgradeLeases, StartCostLease::resolve);
        var ownerResources = resourceTransaction.phase();
        var additionalResourcePhase = resourceTransaction.phase();
        var patternPhase = resourceTransaction.phase();
        RecipeResourceExecutionRegistry.Prepared additionalResources = null;
        PatternInputTransaction patternRelease = null;
        boolean commit = false;
        try {
            additionalResources = additionalResourcePhase.enlist(active.resourcePlan.prepared(checked.orElseThrow()));
            if (!additionalResources.current()) {
                clearWork();
                return RecipeRunStatus.STALE;
            }
            try {
                patternRelease = patternPhase.enlist(PatternInputTransaction.release(controller, List.of(run)));
            } catch (RuntimeException unavailable) {
                return RecipeRunStatus.PAUSED;
            }
            var owner = ownerResources
                    .enlist(controller.runState().acquireUpdate(run), ControllerRunState.RunUpdateLease::resolve);
            patternRelease.acquire();
            runtime.acquireInto(upgradeLeases);
            additionalResources.acquire();
            if (!writes.apply(checked.orElseThrow(), replacements, fluidAdditions)) {
                return RecipeRunStatus.STALE;
            }
            owner.install(null);
            commit = true;
        } finally {
            resourceTransaction.resolve(commit);
            if (commit) {
                clearWork();
            }
        }
        controller.upgradeRuntimeWork().clear(Phase.FINISHED, "main");
        patternRelease.publish();
        additionalResources.publish();
        UpgradeStartCosts.publish(controller, upgradeLeases);
        publishController(controller);
        UpgradeLifecyclePublisher.recipeFinished(controller, "main", List.of(run));
        writes.publish();
        return RecipeRunStatus.FINISHED;
    }

    private static void publishController(MachineControllerBlockEntity controller) {
        try {
            controller.setChanged();
        } catch (RuntimeException notification) {
            ModularMachine.LOGGER.warn("Committed run notification failed", notification);
        }
    }
}
