package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData.Phase;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity.StartCostLease;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeTickCosts;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Atomic per-tick fee transaction for every run in a parallel set. */
public final class FactoryParallelResourceCommitter {

    private FactoryParallelResourceCommitter() {}

    public static FactoryRunResourceResult tick(FactoryControllerBlockEntity factory, String threadId, FactoryRunSet set) {
        if (!(factory.getLevel() instanceof ServerLevel level) || set.runs().isEmpty() || UpgradeLifecyclePublisher.isDispatching(factory)) {
            return FactoryRunResourceResult.STALE;
        }
        var activeRuns = set.runs().stream().filter(run -> !run.pendingOutput()).toList();
        if (activeRuns.isEmpty()) {
            return FactoryRunResourceResult.STALE;
        }
        if (activeRuns.stream().anyMatch(run -> run.lastProgressTick() == level.getGameTime())) {
            return FactoryRunResourceResult.STALE;
        }
        if (!factory.canCommitProduction() || activeRuns.stream().anyMatch(run -> !run.matchesBindings(factory.registration()))) {
            return FactoryRunResourceResult.STALE;
        }
        if (activeRuns.stream().anyMatch(run -> !PatternRunSources.available(factory, run))) {
            return FactoryRunResourceResult.STALE;
        }
        if (!CompletionOutputWork.prepare(factory, activeRuns)) {
            return FactoryRunResourceResult.RESOURCE_PLANNING;
        }
        long instances = 0;
        try {
            for (var run : activeRuns) {
                instances = Math.addExact(instances, run.parallelInstances());
            }
        } catch (ArithmeticException overflow) {
            return FactoryRunResourceResult.UPGRADE_ERROR;
        }
        var tickCosts = factory.upgradeRuntimeWork().prepare(threadId, activeRuns);
        if (tickCosts.status() == UpgradeTickCosts.Status.INSUFFICIENT) {
            return FactoryRunResourceResult.WAITING_UPGRADE;
        }
        if (tickCosts.status() == UpgradeTickCosts.Status.PENDING) {
            return FactoryRunResourceResult.UPGRADE_PENDING;
        }
        if (tickCosts.status() != UpgradeTickCosts.Status.READY) {
            return FactoryRunResourceResult.UPGRADE_ERROR;
        }
        var resources = RecipeTickResources.prepare(factory, set, activeRuns);
        if (resources.status() != RecipeTickResources.Status.READY) {
            var result = FactoryRunResourceResult.from(resources.status());
            if (resources.shortage() != null) {
                return applyFailure(factory, threadId, set, activeRuns, level.getGameTime(), result, resources);
            }
            return result;
        }
        var energyTicket = resources.inputTicket();
        var energyOutputs = resources.energy().outputs();
        var additionalResources = resources.additional();
        var patterns = new PatternInputTransaction();
        var tickCostLeases = new ArrayList<StartCostLease>();
        var resourceTransaction = new RecipeResourceTransaction();
        resourceTransaction.phase().enlist(energyOutputs);
        var inputs = new RecipeTickResources.EnergyInputs(resourceTransaction.phase());
        resourceTransaction.phase().track(tickCostLeases, StartCostLease::resolve);
        resourceTransaction.phase().enlist(additionalResources);
        resourceTransaction.phase().enlist(patterns);
        List<FrozenRecipeRun> advancedRuns = List.of();
        boolean committed = false;
        try {
            if (!tickCosts.current() || energyTicket == null && !factory.revalidateStructure(factory.registration()) || !energyOutputs.current(energyTicket) || !additionalResources.current() || !tickCosts.versionsCurrent()) {
                return FactoryRunResourceResult.STALE;
            }
            additionalResources.addPatterns(patterns);
            patterns.reserve();
            inputs.reserve(resources.energy().debits());
            energyOutputs.reserve();
            additionalResources.reserveHatches();
            tickCosts.acquireInto(tickCostLeases);
            patterns.apply();
            additionalResources.writeHatches();
            if (!inputs.pay(resources.energy().debits())) {
                return FactoryRunResourceResult.STALE;
            }
            energyOutputs.apply();
            var replacements = new HashMap<UUID, FrozenRecipeRun>();
            for (var run : activeRuns) {
                var next = run.advanced(level.getGameTime());
                if (next == run) {
                    return FactoryRunResourceResult.STALE;
                }
                if (next.progress() == next.duration()) {
                    next = next.finished();
                }
                replacements.put(run.runId(), next);
            }
            if (RecipeLifecyclePublisher.hasListeners(RecipeLifecycleEvents.Type.TICK)) {
                advancedRuns = activeRuns.stream().map(run -> replacements.get(run.runId())).toList();
            }
            var replacement = set.replaceAll(replacements);
            if (!factory.runState().replaceRunSetIfSame(threadId, set, replacement)) {
                return FactoryRunResourceResult.STALE;
            }
            committed = true;
        } catch (RuntimeException failure) {
            factory.runCoordinator().warnFailure(threadId, "parallel fee commit", factory.getBlockPos(), failure);
            return FactoryRunResourceResult.STALE;
        } finally {
            resourceTransaction.resolve(committed);
            if (committed) {
                energyOutputs.publish();
                patterns.publish();
                additionalResources.publish();
                factory.upgradeRuntimeWork().clear(Phase.TICK, threadId);
                UpgradeStartCosts.publish(factory, tickCostLeases);
                if (!advancedRuns.isEmpty()) {
                    RecipeLifecyclePublisher.advanced(factory, threadId, activeRuns, advancedRuns);
                }
                inputs.publish();
                factory.setChanged();
            }
        }
        return FactoryRunResourceResult.ADVANCED;
    }

    private static FactoryRunResourceResult applyFailure(FactoryControllerBlockEntity factory, String threadId, FactoryRunSet set, List<FrozenRecipeRun> activeRuns, long tick, FactoryRunResourceResult result, RecipeTickResources resources) {
        var resource = resources.shortage();
        var replacements = new HashMap<UUID, FrozenRecipeRun>();
        var discarded = new HashSet<UUID>();
        boolean notify = RecipeLifecyclePublisher.hasListeners(RecipeLifecycleEvents.Type.RESOURCE_FAILURE);
        boolean notifyDiscard = RecipeLifecyclePublisher.hasListeners(RecipeLifecycleEvents.Type.DISCARDED);
        List<FrozenRecipeRun> before = notify ? new ArrayList<>() : List.of();
        List<FrozenRecipeRun> after = notify ? new ArrayList<>() : List.of();
        List<FrozenRecipeRun> discardedRuns = notifyDiscard ? new ArrayList<>() : List.of();
        for (var run : activeRuns) {
            var decision = RecipeLifecyclePublisher.decideResourceFailure(factory, Optional.of(threadId), run, resource);
            if (decision == RecipeLifecycleEvents.FailureDecision.DISCARD) {
                discarded.add(run.runId());
                if (notifyDiscard) {
                    discardedRuns.add(run);
                }
                continue;
            }
            var adjusted = RecipeLifecyclePublisher.applyFailureDecision(run, tick, decision);
            if (adjusted != run) {
                replacements.put(run.runId(), adjusted);
                if (notify) {
                    before.add(run);
                    after.add(adjusted);
                }
            }
        }
        if (factory.runSet(threadId) != set || !factory.canCommitProduction() || !resources.stillUnavailable(factory, activeRuns)) {
            return FactoryRunResourceResult.STALE;
        }
        if (replacements.isEmpty() && discarded.isEmpty()) {
            return result;
        }
        PatternInputTransaction patterns = null;
        boolean applied = false;
        try {
            patterns = PatternInputTransaction
                    .release(factory, activeRuns.stream().filter(run -> discarded.contains(run.runId())).toList());
            patterns.acquire();
            applied = factory.runState().applyRunFailureDecisionsIfSame(threadId, set, replacements, discarded);
        } catch (RuntimeException unavailable) {
            return FactoryRunResourceResult.STALE;
        } finally {
            if (patterns != null) {
                patterns.resolve(applied);
            }
        }
        if (applied) {
            patterns.publish();
            factory.setChanged();
            if (notify && !before.isEmpty()) {
                RecipeLifecyclePublisher.resourceFailed(factory, threadId, before, after, resource);
            }
            if (notifyDiscard && !discardedRuns.isEmpty()) {
                RecipeLifecyclePublisher.resourceDiscarded(factory, threadId, discardedRuns, resource);
            }
        }
        return result;
    }
}
