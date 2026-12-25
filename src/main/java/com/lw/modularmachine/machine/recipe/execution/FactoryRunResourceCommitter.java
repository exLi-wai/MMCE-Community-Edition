package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData.Phase;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity.StartCostLease;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceTransaction;
import com.lw.modularmachine.machine.upgrade.UpgradeLifecyclePublisher;
import com.lw.modularmachine.machine.upgrade.UpgradeStartCosts;
import com.lw.modularmachine.machine.upgrade.UpgradeTickCosts;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Atomic FE/t and fluid/t fee transaction for one factory run. */
public final class FactoryRunResourceCommitter {

    private FactoryRunResourceCommitter() {}

    public static FactoryRunResourceResult tick(FactoryControllerBlockEntity factory, String threadId, FrozenRecipeRun run) {
        if (!(factory.getLevel() instanceof ServerLevel level) || run.pendingOutput() || UpgradeLifecyclePublisher.isDispatching(factory)) {
            return FactoryRunResourceResult.STALE;
        }
        if (!factory.canCommitProduction() || !run.matchesBindings(factory.registration())) {
            return FactoryRunResourceResult.STALE;
        }
        if (run.lastProgressTick() == level.getGameTime()) {
            return FactoryRunResourceResult.STALE;
        }
        if (!PatternRunSources.available(factory, run)) {
            return FactoryRunResourceResult.STALE;
        }
        if (!CompletionOutputWork.prepare(factory, List.of(run))) {
            return FactoryRunResourceResult.RESOURCE_PLANNING;
        }
        var tickCosts = factory.upgradeRuntimeWork().prepare(threadId, List.of(run));
        if (tickCosts.status() == UpgradeTickCosts.Status.INSUFFICIENT) {
            return FactoryRunResourceResult.WAITING_UPGRADE;
        }
        if (tickCosts.status() == UpgradeTickCosts.Status.PENDING) {
            return FactoryRunResourceResult.UPGRADE_PENDING;
        }
        if (tickCosts.status() != UpgradeTickCosts.Status.READY) {
            return FactoryRunResourceResult.UPGRADE_ERROR;
        }
        var resources = RecipeTickResources.prepare(factory, run, List.of(run));
        if (resources.status() != RecipeTickResources.Status.READY) {
            var result = FactoryRunResourceResult.from(resources.status());
            if (resources.shortage() != null) {
                return applyResourceFailure(factory, threadId, run, level.getGameTime(), result, resources);
            }
            return result;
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
        resourceTransaction.phase().enlist(additionalResources);
        resourceTransaction.phase().enlist(patterns);
        boolean committed = false;
        try {
            if (energyTicket == null && !additionalResources.hasWork() && !tickCosts.hasRuntimeWork() && run.energyOutputPerTick() == 0) {
                return FactoryRunResourceResult.STALE;
            }
            additionalResources.addPatterns(patterns);
            if (!tickCosts.current() || energyTicket == null && !factory.revalidateStructure(factory.registration()) || !energyOutputs.current(energyTicket) || !additionalResources.current() || !tickCosts.versionsCurrent()) {
                return FactoryRunResourceResult.STALE;
            }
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
            var advanced = run.advanced(level.getGameTime());
            if (advanced == run) {
                return FactoryRunResourceResult.STALE;
            }
            if (advanced.progress() == advanced.duration()) {
                advanced = advanced.finished();
            }
            if (!factory.runState().replaceRunIfSame(threadId, run, advanced)) {
                return FactoryRunResourceResult.STALE;
            }
            committed = true;
            run = advanced;
            return FactoryRunResourceResult.ADVANCED;
        } catch (RuntimeException failure) {
            factory.runCoordinator().warnFailure(threadId, "resource commit", factory.getBlockPos(), failure);
            return FactoryRunResourceResult.STALE;
        } finally {
            resourceTransaction.resolve(committed);
            if (committed) {
                energyOutputs.publish();
                patterns.publish();
                additionalResources.publish();
                factory.upgradeRuntimeWork().clear(Phase.TICK, threadId);
                UpgradeStartCosts.publish(factory, tickCostLeases);
                if (RecipeLifecyclePublisher.hasListeners(RecipeLifecycleEvents.Type.TICK)) {
                    RecipeLifecyclePublisher.advanced(factory, threadId, List.of(beforeTick), List.of(run));
                }
                inputs.publish();
                factory.setChanged();
            }
        }
    }

    private static FactoryRunResourceResult applyResourceFailure(FactoryControllerBlockEntity factory, String threadId, FrozenRecipeRun run, long tick, FactoryRunResourceResult waiting, RecipeTickResources resources) {
        var resource = resources.shortage();
        var decision = RecipeLifecyclePublisher.decideResourceFailure(factory, Optional.of(threadId), run, resource);
        if (!factory.canCommitProduction() || factory.runSet(threadId).find(run.runId()).orElse(null) != run || !resources.stillUnavailable(factory, List.of(run))) {
            return FactoryRunResourceResult.STALE;
        }
        if (decision == RecipeLifecycleEvents.FailureDecision.DISCARD) {
            PatternInputTransaction patterns = null;
            boolean removed = false;
            try {
                patterns = PatternInputTransaction.release(factory, List.of(run));
                patterns.acquire();
                removed = factory.runState().removeRunIfSame(threadId, run);
            } catch (RuntimeException unavailable) {
                return FactoryRunResourceResult.STALE;
            } finally {
                if (patterns != null) {
                    patterns.resolve(removed);
                }
            }
            if (removed) {
                patterns.publish();
                factory.setChanged();
                RecipeLifecyclePublisher.resourceDiscarded(factory, threadId, List.of(run), resource);
            }
            return waiting;
        }
        var adjusted = RecipeLifecyclePublisher.applyFailureDecision(run, tick, decision);
        if (adjusted != run && factory.runState().replaceRunIfSame(threadId, run, adjusted)) {
            factory.setChanged();
            RecipeLifecyclePublisher.resourceFailed(factory, threadId, List.of(run), List.of(adjusted), resource);
        }
        return waiting;
    }
}
